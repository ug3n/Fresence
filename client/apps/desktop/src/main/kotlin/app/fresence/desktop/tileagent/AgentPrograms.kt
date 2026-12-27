package app.fresence.desktop.tileagent

import app.fresence.desktop.os.HostOs
import app.fresence.model.scene.TileAgentModels
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isExecutable
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries

/** The variable of the child that holds the secret of its run; the settings of an agent name it and never carry the secret. */
internal const val SECRET_ENV = "FRESENCE_TILE_TOKEN"

private const val OPENCODE_SETTINGS = """{"mcp":{"fresence":{"type":"remote","url":"%s",""" +
    """"headers":{"Authorization":"Bearer {env:$SECRET_ENV}"},"oauth":false}},"permission":{"*":"deny","fresence_*":"allow"}}"""

/** How an agent runs once with our tools and nothing else; `provenOn` is where that was seen to hold. The prompt comes on stdin. */
internal class AgentLaunch(
    val provenOn: Set<HostOs>,
    /** A null model or effort is left to the program. */
    val arguments: (url: String, model: String?, effort: String?) -> List<String>,
    /** `settings` is an empty directory of the run. */
    val environment: (url: String, settings: Path) -> Map<String, String> = { _, _ -> emptyMap() },
)

/** An agent with no `launch` is started by the user in a terminal. */
internal class AgentProgram(
    val id: String,
    val name: String,
    val launch: AgentLaunch? = null,
    /** The models it offers with the ones a run takes when the user picked nothing. */
    val models: (program: Path) -> TileAgentModels = { TileAgentModels() },
)

internal class FoundAgent(val program: AgentProgram, val file: Path)

private fun flags(name: String, values: List<String>) = values.flatMap { listOf(name, it) }

/** The file name of each program is its id. */
internal val agentPrograms = listOf(
    AgentProgram(
        "opencode",
        "OpenCode",
        AgentLaunch(
            provenOn = setOf(HostOs.LINUX),
            arguments = { _, _, _ -> listOf("run", "--standalone", "--archived") },
            environment = { url, settings ->
                mapOf("OPENCODE_CONFIG_CONTENT" to OPENCODE_SETTINGS.format(url), "XDG_CONFIG_HOME" to settings.toString())
            },
        ),
    ),
    AgentProgram(
        "codex",
        "Codex",
        AgentLaunch(
            provenOn = setOf(HostOs.LINUX),
            arguments = { url, model, effort ->
                val off = listOf("shell_tool", "view_image", "hooks", "plugins", "apps", "multi_agent", "goals", "image_generation")
                val settings = listOfNotNull(effort?.let { "model_reasoning_effort=\"$it\"" }) + listOf(
                    "approval_policy=\"never\"",
                    "web_search=\"disabled\"",
                    "default_permissions=\"tile\"",
                    "permissions.tile.filesystem={\":minimal\"=\"read\"}",
                    "mcp_servers.fresence.url=\"$url\"",
                    "mcp_servers.fresence.bearer_token_env_var=\"$SECRET_ENV\"",
                    "mcp_servers.fresence.default_tools_approval_mode=\"approve\"",
                )
                listOf("exec", "--ephemeral", "--ignore-user-config", "--ignore-rules", "--skip-git-repo-check", "--color", "never") +
                    flags("--model", listOfNotNull(model)) + flags("--disable", off) + flags("-c", settings) + "-"
            },
        ),
        models = ::codexModels,
    ),
    AgentProgram("claude", "Claude Code", models = { claudeModels }),
)

/** Finds the agents by their files, in `PATH` and where their installers put them. */
internal class AgentSearch(
    private val programs: List<AgentProgram> = agentPrograms,
    private val os: HostOs = HostOs.current,
    private val home: Path = Path.of(System.getProperty("user.home")),
    private val environment: Map<String, String> = System.getenv(),
) {
    fun find(): List<FoundAgent> {
        val places = places()
        return programs.mapNotNull { program -> places.firstNotNullOfOrNull { fileIn(it, program.id) }?.let { FoundAgent(program, it) } }
    }

    fun starts(agent: FoundAgent): Boolean = agent.program.launch?.provenOn?.contains(os) == true

    private fun fileIn(directory: Path, name: String): Path? {
        val names = if (os == HostOs.WINDOWS) listOf("$name.exe", "$name.cmd") else listOf(name)
        return names.map(directory::resolve).firstOrNull { it.isRegularFile() && it.isExecutable() }
    }

    private fun places(): List<Path> {
        val separator = if (os == HostOs.WINDOWS) ';' else ':'
        val path = environment.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value.orEmpty()
        val listed = path.split(separator).filter { it.isNotBlank() }.mapNotNull(::pathOrNull)
        val installed = if (os == HostOs.WINDOWS) {
            listOfNotNull(environment["APPDATA"]?.let(::pathOrNull)?.resolve("npm"))
        } else {
            listOf("/usr/local/bin", "/opt/homebrew/bin").map(Path::of) + nodeVersions()
        }
        val own = listOf(".local/bin", ".opencode/bin", ".npm-global/bin", ".bun/bin", ".volta/bin", ".local/share/pnpm").map(home::resolve)
        return (listed + own + installed).filter { it.isAbsolute }.distinct()
    }

    private fun nodeVersions(): List<Path> {
        val versions = home.resolve(".nvm/versions/node")
        if (!versions.isDirectory()) return emptyList()
        return try {
            versions.listDirectoryEntries().sortedByDescending { Files.getLastModifiedTime(it) }.map { it.resolve("bin") }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private fun pathOrNull(text: String): Path? = try {
        Path.of(text)
    } catch (_: InvalidPathException) {
        null
    }
}
