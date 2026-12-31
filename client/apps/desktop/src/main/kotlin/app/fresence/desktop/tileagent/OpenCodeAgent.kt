package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.HostOs
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

private const val OPENCODE_SETTINGS = """{"mcp":{"fresence":{"type":"remote","url":"%s",""" +
    """"headers":{"Authorization":"Bearer {env:$SECRET_ENV}"},"oauth":false}},"permission":{"*":"deny","fresence_*":"allow"}}"""

/** OpenCode cuts a call off after a short while; the connection page gives it the same wait. */
private const val OPENCODE_WAIT_SECONDS = 25

/** In the order OpenCode reads them, a later one over an earlier one. */
private val CONFIG_FILES = listOf("config.json", "opencode.json", "opencode.jsonc")

/** What says which models the account has and takes; anything else of its config could give the run a tool or an instruction. */
private val MODEL_KEYS = setOf("provider", "providers", "model", "small_model", "enabled_providers", "disabled_providers")

/** A `{file:}` of a config is relative to its folder, which the text given to a run does not have. */
private val RELATIVE_FILE = Regex("""\{file:(?![/~{])""")

@OptIn(ExperimentalSerializationApi::class)
private val configFormat = Json {
    allowComments = true
    allowTrailingComma = true
}

private fun merged(under: JsonElement?, over: JsonElement): JsonElement =
    if (under is JsonObject && over is JsonObject) JsonObject(under + over.mapValues { (key, value) -> merged(under[key], value) }) else over

private fun accountModels(config: Path, log: Logger): JsonObject =
    CONFIG_FILES.map(config::resolve).filter { it.isRegularFile() }.fold(JsonObject(emptyMap())) { read, file ->
        val keys = try {
            val text = file.readText().replace(RELATIVE_FILE) { "${it.value}$config/" }
            (configFormat.parseToJsonElement(text) as? JsonObject).orEmpty()
        } catch (_: IOException) {
            log.warn("opencode_config_not_read")
            emptyMap()
        } catch (_: SerializationException) {
            log.warn("opencode_config_not_read")
            emptyMap()
        }
        JsonObject(read + keys.filterKeys { it in MODEL_KEYS }.mapValues { (key, value) -> merged(read[key], value) })
    }

internal fun openCodeProgram(environment: Map<String, String> = System.getenv(), userHome: Path = Path.of(System.getProperty("user.home"))) = AgentProgram(
    "opencode",
    "OpenCode",
    AgentLaunch(
        provenOn = setOf(HostOs.LINUX),
        arguments = { _, _, _ -> listOf("run", "--standalone", "--archived") },
        environment = { url, run ->
            val config = environment["XDG_CONFIG_HOME"]?.takeIf { it.isNotEmpty() }?.let(Path::of) ?: userHome.resolve(".config")
            val ours = Json.parseToJsonElement(OPENCODE_SETTINGS.format("$url?wait=$OPENCODE_WAIT_SECONDS")) as JsonObject
            mapOf(
                "OPENCODE_CONFIG_CONTENT" to JsonObject(accountModels(config.resolve("opencode"), run.log) + ours).toString(),
                "XDG_CONFIG_HOME" to run.settings.toString(),
                "OPENCODE_DISABLE_PROJECT_CONFIG" to "1",
                "OPENCODE_DISABLE_CLAUDE_CODE" to "1",
            )
        },
    ),
)
