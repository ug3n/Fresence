package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.parseScene
import app.fresence.card.scene.rememberSceneMeasure
import app.fresence.card.scene.sceneSpan
import app.fresence.desktop.SceneClock
import app.fresence.desktop.mainUnsynced
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.time.Duration

internal const val STUDIO_NOW = 1_766_400_000_000L

private const val JS_MEMORY = 16L * 1024 * 1024
private const val JS_TIMEOUT_MS = 250L

internal class TileProgram(code: String, measure: (String, String) -> Float) {
    private val engine = QuickJs.create(Dispatchers.Unconfined).apply {
        memoryLimit = JS_MEMORY
        evaluationTimeoutMillis = JS_TIMEOUT_MS
        function("__measure") { args -> measure(args[0].toString(), args[1].toString()).toDouble() }
    }

    init {
        for (face in listOf("hero", "text", "mono", "icon")) measure("0", face)
        runBlocking {
            engine.evaluate<Any?>(mainUnsynced("design/agent-tiles-studio/lib.js").readText())
            engine.evaluate<Any?>(code)
        }
    }

    fun json(expression: String): String = runBlocking { engine.evaluate<String>("JSON.stringify($expression)") }

    fun scene(
        cols: Int,
        rows: Int,
        data: JsonObject = JsonObject(emptyMap()),
        knobs: JsonObject = JsonObject(emptyMap()),
        now: Long = STUDIO_NOW,
        back: Boolean = false,
    ): Scene = parseScene(raw(cols, rows, data, knobs, now, back))

    fun raw(
        cols: Int,
        rows: Int,
        data: JsonObject = JsonObject(emptyMap()),
        knobs: JsonObject = JsonObject(emptyMap()),
        now: Long = STUDIO_NOW,
        back: Boolean = false,
    ): String {
        val input = buildJsonObject {
            put("cols", JsonPrimitive(cols))
            put("rows", JsonPrimitive(rows))
            put("data", data)
            put("knobs", knobs)
            put("now", JsonPrimitive(now))
            put("back", JsonPrimitive(back))
        }
        return runBlocking { engine.evaluate<String>("__render(${JsonPrimitive(input.toString())})") }
    }

    fun states(): Map<String, JsonObject> = kotlinx.serialization.json.Json.decodeFromString(json("__def.states || {}"))
}

internal fun studioTiles(folder: String = "tiles"): List<File> = mainUnsynced("design/agent-tiles-studio/$folder").listFiles { file ->
    file.extension == "js"
}.orEmpty().sortedBy { it.name }

internal enum class StudioTheme(val dark: Boolean, val seed: Color?) {
    GREEN_DARK(true, Color(0xFF4C8C5A)),
    VIOLET_LIGHT(false, Color(0xFF7A5BD0)),
    BLUE_DARK(true, Color(0xFF3F6FD8)),
    PLAIN_LIGHT(false, null),
    ;

    val scheme: ColorScheme get() = seed?.let { dynamicColorScheme(seedColor = it, isDark = dark, isAmoled = false) } ?: fallbackColorScheme(dark)
}

@Composable
internal fun StudioSurface(theme: StudioTheme, content: @Composable () -> Unit) {
    MaterialExpressiveTheme(colorScheme = remember(theme) { theme.scheme }, typography = fresenceTypography(), content = content)
}

@Composable
internal fun StudioTile(scene: Scene, cols: Int, rows: Int, now: () -> Long = { STUDIO_NOW }, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalAnimationLimit provides null) {
        SceneTile(
            scene = scene,
            modifier = modifier.size(sceneSpan(cols).dp, sceneSpan(rows).dp).clip(RoundedCornerShape(22.dp)),
            pause = Duration.ZERO,
            wallMs = now,
        )
    }
}

class AgentTileSheets {
    @Test
    fun sheets() = sheets(studioTiles(), "agent-studio")

    @Test
    fun cold() = sheets(studioTiles("cold/tiles"), "agent-cold")

    private fun sheets(files: List<File>, folder: String) {
        for ((index, file) in files.withIndex()) {
            val theme = StudioTheme.entries[index % 3]
            val states = TileProgram(file.readText()) { text, _ -> text.length * 0.55f }.states()
            val all = listOf(JsonObject(emptyMap())) + states.values
            ImageComposeScene(width = 2 * (24 + all.size * 336), height = 2 * 436, density = Density(2f)) {
                StudioSurface(theme) {
                    val measure = rememberSceneMeasure()
                    val program = remember { TileProgram(file.readText(), measure) }
                    Row(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.cardSurface).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        for (data in all) StudioSizes(program, data)
                    }
                }
            }.use { scene ->
                saveMockup("$folder/${file.nameWithoutExtension}", scene.settle(frames = 150))
            }
        }
    }

    @Composable
    private fun StudioSizes(program: TileProgram, data: JsonObject) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioTile(program.scene(4, 2, data), 4, 2)
            StudioTile(program.scene(4, 1, data), 4, 1)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioTile(program.scene(2, 2, data), 2, 2)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioTile(program.scene(2, 1, data), 2, 1)
                    StudioTile(program.scene(1, 1, data), 1, 1)
                }
            }
        }
    }
}

class AgentTileExport {
    @Test
    fun scenes() {
        val dir = mainUnsynced("design/agent-tiles-studio/scenes").apply { mkdirs() }
        ImageComposeScene(width = 100, height = 100) {
            val measure = rememberSceneMeasure()
            remember {
                for (file in studioTiles()) {
                    val program = TileProgram(file.readText(), measure)
                    val states = listOf(JsonObject(emptyMap())) + program.states().values
                    for ((cols, rows) in listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)) {
                        states.forEachIndexed { i, data ->
                            File(dir, "${file.nameWithoutExtension}-${cols}x$rows-$i.json").writeText(program.raw(cols, rows, data))
                        }
                    }
                }
            }
        }.use { it.settle() }
    }
}

class AgentTileLive {
    @Test
    fun live() = clip(studioTiles(), "agent-studio/live")

    @Test
    fun cold() = clip(studioTiles("cold/tiles"), "agent-cold/live")

    private fun clip(files: List<File>, name: String) {
        val rows = (files.size + 2) / 3
        val clock = SceneClock()
        var ms by mutableIntStateOf(0)
        var beat by mutableIntStateOf(0)
        var theme by mutableStateOf(StudioTheme.GREEN_DARK)
        ImageComposeScene(width = 2 * (3 * 328 + 24), height = 2 * (rows * 188 + 16), density = Density(2f), coroutineContext = clock) {
            StudioSurface(theme) {
                val measure = rememberSceneMeasure()
                val programs = remember { files.map { TileProgram(it.readText(), measure) to it } }
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.cardSurface).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    for (row in programs.chunked(3)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            for ((program, _) in row) {
                                val states = remember(program) { listOf(JsonObject(emptyMap())) + program.states().values }
                                val scene = remember(program, beat) { program.scene(4, 2, states[beat % states.size]) }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StudioTile(scene, 4, 2, now = { STUDIO_NOW + ms })
                                    Text(
                                        remember(program) {
                                            program.json("__def.name").trim('"')
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }.use { scene ->
            saveVideo(name, scene, durationMs = 13_000, clock = clock) { at ->
                ms = at
                beat = at / 3000
                theme = if (at < 10_000) StudioTheme.GREEN_DARK else StudioTheme.VIOLET_LIGHT
            }
        }
    }
}
