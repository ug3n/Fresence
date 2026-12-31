package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.desktop.killTree
import app.fresence.desktop.os.HostOs
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.minutes

private const val ASK_SECONDS = 10L
private const val DEFAULT_MODEL = "gemini-helium"
private const val DEFAULT_EFFORT = "medium"
private val EFFORTS = listOf("low", DEFAULT_EFFORT, "high", "xhigh")

private const val AGENT_FILE = ".agents/agents/tile.md"
private const val SERVERS_FILE = ".agents/mcp_config.json"

/** Where `agy` keeps the sign-in when the computer has no keyring for it. */
private const val SIGN_IN_FILE = ".gemini/antigravity-cli/antigravity-oauth-token"

/** `agy` runs the hooks and servers of the `.agents` of every folder up to the repository root, so the run folder is one. */
private const val ROOT_FILE = ".git/HEAD"

/** A custom agent that leaves out the default components has no tool but those of the servers. */
private val TILE_AGENT = """
    ---
    name: tile
    description: Draws the tiles of the user's card.
    excludeDefaultComponents: true
    tools: []
    mainAgent: true
    subagent: false
    ---
    Do what the message asks with the tools you have and nothing else.
""".trimIndent() + "\n"

private const val SETTINGS = """{"permissions":{"allow":["mcp(fresence/*)"],""" +
    """"deny":["command(*)","read_file(*)","write_file(*)","read_url(*)","execute_url(*)"]}}"""

/** The app ends a run itself, so the program's own limit is past the longest one. */
private val PRINT_TIMEOUT = "${(CARD_RUNS_FOR + 1.minutes).inWholeSeconds}s"

private fun antigravityArguments(model: String?, effort: String?): List<String> =
    listOf("--no-server") + listOfNotNull(model).flatMap { listOf("--model", "$it-${effort ?: DEFAULT_EFFORT}") } +
        listOf("--agent", "tile", "--disable-slash-commands", "--settings", SETTINGS) +
        listOf("--input-format", "stream-json", "--output-format", "stream-json", "--print-timeout", PRINT_TIMEOUT)

/** `agy` takes its global settings, servers and hooks from its home, so it gets one with nothing but the sign-in of the account. */
private fun antigravityEnvironment(home: Path, userHome: Path, log: Logger? = null): Map<String, String> {
    val signIn = userHome.resolve(SIGN_IN_FILE).toAbsolutePath()
    try {
        if (signIn.isRegularFile()) home.resolve(SIGN_IN_FILE).createParentDirectories().createSymbolicLinkPointingTo(signIn)
    } catch (_: IOException) {
        log?.warn("agy_sign_in_not_linked")
    } catch (_: UnsupportedOperationException) {
        log?.warn("agy_sign_in_not_linked")
    }
    return mapOf("HOME" to home.toString(), "AGY_CLI_DISABLE_AUTO_UPDATE" to "1")
}

/** A tool that is not named eager cannot be used with these arguments, and `*` names none. */
private fun servers(url: String, secret: String, tools: List<String>): String = buildJsonObject {
    putJsonObject("mcpServers") {
        putJsonObject("fresence") {
            put("serverUrl", url)
            putJsonObject("headers") { put("Authorization", "Bearer $secret") }
            putJsonObject("tools") { tools.forEach { tool -> putJsonObject(tool) { put("eager", true) } } }
        }
    }
}.toString()

private fun userEvent(prompt: String): String = buildJsonObject {
    put("event", "user")
    putJsonObject("message") { put("content", prompt) }
}.toString() + "\n"

private fun antigravitySaid(line: String): String? {
    if (!line.startsWith("{")) return line
    val event = try {
        Json.parseToJsonElement(line) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
    val result = event?.get("result") as? JsonObject ?: return null
    return listOf("error", "response").firstNotNullOfOrNull { result.string(it)?.takeIf(String::isNotBlank) }
}

/** What it prints when asked about itself; it loads what its home holds even then, so it gets one of its own. */
@OptIn(ExperimentalPathApi::class)
private fun ask(program: Path, userHome: Path, vararg arguments: String): String? = try {
    val home = createTempDirectory("fresence-agent")
    try {
        val printed = home.resolve("printed")
        val builder = ProcessBuilder(listOf(program.toString()) + arguments)
            .directory(home.toFile())
            .redirectErrorStream(true)
            .redirectOutput(printed.toFile())
        builder.environment().putAll(antigravityEnvironment(home, userHome))
        val process = builder.start()
        process.outputStream.close()
        if (process.waitFor(ASK_SECONDS, TimeUnit.SECONDS)) {
            printed.readText().takeIf { process.exitValue() == 0 }
        } else {
            killTree(process)
            null
        }
    } finally {
        home.deleteRecursively()
    }
} catch (_: IOException) {
    null
}

private val flagsKnown = ConcurrentHashMap<Pair<Path, FileTime>, Boolean>()

/** Whether its help lists every flag of a run; an update changes the time of its file. */
private fun knowsTheFlags(program: Path, userHome: Path): Boolean = try {
    val file = program to Files.getLastModifiedTime(program)
    flagsKnown[file] ?: ask(program, userHome, "--help")?.let { help ->
        val listed = help.lineSequence().map { it.trim().substringBefore(' ') }.toSet()
        val used = antigravityArguments(DEFAULT_MODEL, DEFAULT_EFFORT).filter { it.startsWith("--") }
        listed.containsAll(used).also { flagsKnown[file] = it }
    } == true
} catch (_: IOException) {
    false
}

/** Its ids end in the effort, so the ids that differ only there are one model. */
private fun antigravityModels(program: Path, userHome: Path): TileAgentModels {
    val listed = ask(program, userHome, "--no-server", "models") ?: return TileAgentModels()
    val models = listed.lineSequence().mapNotNull { line ->
        val (id, name) = line.split('\t').takeIf { it.size == 2 } ?: return@mapNotNull null
        val effort = EFFORTS.firstOrNull { id.endsWith("-$it") } ?: return@mapNotNull null
        Triple(id.removeSuffix("-$effort"), name.substringBeforeLast(" (").trim(), effort)
    }.groupBy { it.first }.map { (id, levels) ->
        TileAgentModel(id, levels.first().second, EFFORTS.filter { effort -> levels.any { it.third == effort } })
    }
    return TileAgentModels(models, DEFAULT_MODEL.takeIf { id -> models.any { it.id == id } }, DEFAULT_EFFORT)
}

internal fun antigravityProgram(userHome: Path = Path.of(System.getProperty("user.home"))) = AgentProgram(
    "agy",
    "Antigravity CLI",
    AgentLaunch(
        provenOn = setOf(HostOs.LINUX),
        arguments = { _, model, effort -> antigravityArguments(model, effort) },
        environment = { _, run -> antigravityEnvironment(run.settings, userHome, run.log) },
        files = { url, secret, tools ->
            mapOf(SERVERS_FILE to servers(url, secret, tools), AGENT_FILE to TILE_AGENT, ROOT_FILE to "ref: refs/heads/main\n")
        },
        input = ::userEvent,
        usable = { knowsTheFlags(it, userHome) },
        said = ::antigravitySaid,
    ),
    signedOut = "authentication required",
    models = { antigravityModels(it, userHome) },
)
