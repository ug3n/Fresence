package app.fresence.desktop.tileagent

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import org.jetbrains.skia.Image as SkiaImage

private const val COLUMN = 780
private const val GAP = 16
private const val HEAD = 110
private val LIMIT_WORDS = Regex("usage limit|rate limit|rate_limit|session limit|quota|429", RegexOption.IGNORE_CASE)
private val pretty = Json { prettyPrint = true }

@Serializable
internal class BenchRequest(val id: String, val kind: String, val words: String, val tags: List<String>, val base: String? = null, val makeup: String? = null)

@Serializable
internal data class BenchResult(
    val id: String,
    val agent: String,
    val accepted: Boolean,
    val first: Map<String, Int>,
    val last: Map<String, Int>,
    val puts: Int,
    val layouts: Map<String, String> = emptyMap(),
    val cardPuts: Int,
    val cardRefusals: Int,
    val seconds: Long,
    val model: String,
    val effort: String,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val ended: String,
    val look: BenchLook? = null,
)

/** `fixSeconds` is from the end of the look to the end of the run, so it holds what the agent does after its last put too. */
@Serializable
internal data class BenchLook(val end: String, val bothers: String?, val lookSeconds: Double, val fixSeconds: Double)

internal fun benchRequests(): List<BenchRequest> {
    val text = checkNotNull(BenchRequest::class.java.getResource("/tile-bench/requests.json")).readText()
    return Json.decodeFromString(text)
}

internal fun File.writeResult(result: BenchResult) = resolve("result.json").writeText(pretty.encodeToString(result))

internal class AgentPut(val arguments: JsonObject)

internal class AgentLog(
    val puts: List<AgentPut>,
    val cardPuts: Int,
    val cardRefusals: Int,
    val model: String?,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val limit: String?,
)

private fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)

private fun JsonElement?.text(key: String): String? = (at(key) as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.number(key: String): Long = (at(key) as? JsonPrimitive)?.longOrNull ?: 0

internal fun JsonObject.word(key: String): String? = text(key)

/** Reads both the `codex exec --json` and the Claude Code `stream-json` events. */
internal fun agentLog(lines: List<String>): AgentLog {
    val puts = mutableListOf<AgentPut>()
    val cardCalls = mutableSetOf<String>()
    var cardPuts = 0
    var cardRefusals = 0
    var model: String? = null
    var input: Long? = null
    var output: Long? = null
    var limit: String? = null
    for (line in lines) {
        val event = if (line.startsWith("{")) Json.parseToJsonElement(line) as JsonObject else null
        if (event == null) continue
        val type = event.text("type")
        val failed = type == "error" || type == "turn.failed" || type == "result" && event.text("is_error") == "true"
        if (failed && LIMIT_WORDS.containsMatchIn(line)) limit = line.take(300)
        if (type == "system") model = event.text("model") ?: model
        val item = event.at("item")
        if (type == "item.completed" && item.text("type") == "mcp_tool_call") {
            val arguments = item.at("arguments") as? JsonObject ?: continue
            when (item.text("tool")) {
                "tile_put" -> puts += AgentPut(arguments)
                "card_put" -> {
                    cardPuts++
                    if ("Not stored" in item.at("result").toString()) cardRefusals++
                }
            }
        }
        for (block in event.at("message").at("content") as? JsonArray ?: JsonArray(emptyList())) {
            if (block.text("type") == "tool_use") {
                val arguments = block.at("input") as? JsonObject ?: continue
                when (block.text("name")) {
                    "mcp__fresence__tile_put" -> puts += AgentPut(arguments)
                    "mcp__fresence__card_put" -> {
                        cardPuts++
                        block.text("id")?.let(cardCalls::add)
                    }
                }
            }
            if (block.text("type") == "tool_result" && block.text("tool_use_id") in cardCalls) {
                if ("Not stored" in block.at("content").toString()) cardRefusals++
            }
        }
        val usage = event.at("usage")
        if (usage != null && (type == "turn.completed" || type == "result")) {
            input = usage.number("input_tokens") + usage.number("cache_read_input_tokens") + usage.number("cache_creation_input_tokens")
            output = usage.number("output_tokens")
        }
    }
    return AgentLog(puts, cardPuts, cardRefusals, model, input, output, limit)
}

private fun results(label: File): List<BenchResult> = label.walkTopDown()
    .filter { it.name == "result.json" }
    .map { Json.decodeFromString<BenchResult>(it.readText()) }
    .sortedWith(compareBy({ it.agent }, { it.id }))
    .toList()

internal fun summary(label: File) {
    val all = results(label)
    if (all.isEmpty()) return
    fun Map<String, Int>.kinds() = entries.joinToString(", ") { "${it.key} ${it.value}" }.ifEmpty { "-" }
    fun Map<String, String>.named() = entries.joinToString(", ") { "${it.key} ${it.value}" }.ifEmpty { "-" }
    fun sum(maps: List<Map<String, Int>>) = maps.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
    val text = buildString {
        append("| agent | model | runs | accepted | faults first | faults last | puts | median s | tokens in | tokens out |\n")
        append("|---|---|---|---|---|---|---|---|---|---|\n")
        for ((agent, runs) in all.groupBy { it.agent }) {
            val models = runs.map { "${it.model} ${it.effort}" }.distinct().joinToString()
            val median = runs.map { it.seconds }.sorted()[runs.size / 2]
            append("| $agent | $models | ${runs.size} | ${runs.count { it.accepted }} | ${sum(runs.map { it.first }).kinds()} | ")
            append("${sum(runs.map { it.last }).kinds()} | ${runs.sumOf { it.puts }} | $median | ")
            append("${runs.sumOf { it.inputTokens ?: 0 }} | ${runs.sumOf { it.outputTokens ?: 0 }} |\n")
        }
        append("\n| request | agent | accepted | faults first | faults last | layout | puts | card puts refused | s | ended |\n")
        append("|---|---|---|---|---|---|---|---|---|---|\n")
        for (run in all) {
            append("| ${run.id} | ${run.agent} | ${run.accepted} | ${run.first.kinds()} | ${run.last.kinds()} | ${run.layouts.named()} | ${run.puts} | ")
            append("${run.cardRefusals}/${run.cardPuts} | ${run.seconds} | ${run.ended.replace('\n', ' ').replace('|', '/').take(120)} |\n")
        }
    }
    label.resolve("summary.md").writeText(text)
}

private class Shot(val title: String, val picture: File)

private fun shots(out: File, label: String, id: String): List<Shot> {
    fun of(name: String) = out.resolve(name).listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        .mapNotNull { agent -> agent.resolve("$id/result.json").takeIf { it.exists() }?.let { agent to it } }
    val earlier = out.listFiles().orEmpty()
        .filter { it.isDirectory && it.name != label }
        .filter { of(it.name).isNotEmpty() }
        .maxByOrNull { directory -> of(directory.name).maxOf { it.second.lastModified() } }
    return of(label).flatMap { (agent, _) ->
        listOfNotNull(label, earlier?.name).mapNotNull { name ->
            val directory = out.resolve("$name/${agent.name}/$id")
            if (!directory.resolve("result.json").exists()) return@mapNotNull null
            val run = Json.decodeFromString<BenchResult>(directory.resolve("result.json").readText())
            val verdict = if (run.accepted) "accepted" else "not accepted"
            Shot("${agent.name}, $name: $verdict, ${run.puts} puts, ${run.seconds} s", directory.resolve("picture.png"))
        }
    }
}

internal suspend fun sheet(out: File, label: String, request: BenchRequest) {
    val shots = shots(out, label, request.id)
    if (shots.isEmpty()) return
    val images = shots.map { shot -> shot.picture.takeIf { it.exists() }?.let { SkiaImage.makeFromEncoded(it.readBytes()) } }
    val tall = images.maxOf { image -> image?.let { COLUMN * it.height / it.width } ?: COLUMN / 2 }
    val wide = shots.size * (COLUMN + GAP) + GAP
    val png = withContext(paintingThread) {
        ImageComposeScene(wide, tall + HEAD + GAP, Density(1f)) {
            Column(Modifier.fillMaxSize().background(Color(0xFF777777)).padding(horizontal = GAP.dp)) {
                Text("${request.id}: ${request.words}", Modifier.height(70.dp).padding(top = 8.dp), Color.White, fontSize = 17.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) {
                    shots.zip(images).forEach { (shot, image) ->
                        Column(Modifier.width(COLUMN.dp)) {
                            Text(shot.title, Modifier.height(40.dp), Color.White, fontSize = 15.sp)
                            if (image == null) {
                                Text("no picture", color = Color.White, fontSize = 20.sp)
                            } else {
                                Image(image.toComposeImageBitmap(), null, Modifier.width(COLUMN.dp), contentScale = ContentScale.FillWidth)
                            }
                        }
                    }
                }
            }
        }.use { checkNotNull(it.render().encodeToData(EncodedImageFormat.PNG)).bytes }
    }
    out.resolve("$label/sheets").apply { mkdirs() }.resolve("${request.id}.sheet.png").writeBytes(png)
}
