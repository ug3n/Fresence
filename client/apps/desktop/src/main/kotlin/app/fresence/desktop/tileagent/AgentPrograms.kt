package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.HostOs
import app.fresence.model.scene.TileAgentModels
import fresence.local.v1.Config
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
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

/** A put waits for the user's answer about a shell line, longer than Codex lets a call last by default. */
private const val CODEX_CALL_SECONDS = 600

/** OpenCode cuts a call off after a short while; the connection page gives it the same wait. */
private const val OPENCODE_WAIT_SECONDS = 25

private const val CLAUDE_SERVERS = """{"mcpServers":{"fresence":{"type":"http","url":"%s",""" +
    """"headers":{"Authorization":"Bearer ${'$'}{$SECRET_ENV}"}}}}"""

/** `program` is the file that is started and `settings` a directory of this run alone. */
internal class RunPlace(val program: Path, val settings: Path, val log: Logger)

/** How an agent runs once with our tools and nothing else; `provenOn` is where that was seen to hold. The prompt comes on stdin. */
internal class AgentLaunch(
    val provenOn: Set<HostOs>,
    /** A null model or effort is left to the program. */
    val arguments: (url: String, model: String?, effort: String?) -> List<String>,
    val environment: (url: String, run: RunPlace) -> Map<String, String> = { _, _ -> emptyMap() },
    /** By their paths in the working directory of the run, for the user's eyes only; `tools` are the names the server gives a run. */
    val files: (url: String, secret: String, tools: List<String>) -> Map<String, String> = { _, _, _ -> emptyMap() },
    /** What goes on stdin for a prompt. */
    val input: (prompt: String) -> String = { it },
    /** False for a version of the program that cannot run this way. */
    val usable: (program: Path) -> Boolean = { true },
    /** What the user reads of one line it printed, null for none of it; without this, all of them as they are. */
    val said: ((line: String) -> String?)? = null,
)

/** `folder` is all the agent may write, `readOnly` the parts of it that it may not; besides them it reads `module`. */
internal class FolderAccess(val program: Path, val folder: Path, val module: Path, val readOnly: List<Path>)

/** How an agent runs once on the files of one folder, with no network for its commands; `provenOn` is where that was seen to hold. */
internal class FolderLaunch(
    val provenOn: Set<HostOs>,
    /** A null model or effort is left to the program. */
    val arguments: (access: FolderAccess, model: String?, effort: String?) -> List<String>,
    val environment: (run: RunPlace) -> Map<String, String> = { emptyMap() },
)

/** How an agent answers once about one picture, with no other file, tool or setting; `provenOn` is where that was seen to hold. The prompt comes on stdin. */
internal class LookLaunch(
    val provenOn: Set<HostOs>,
    /** What it calls itself over MCP. */
    val client: String,
    val arguments: (program: Path, picture: Path) -> List<String>,
    val environment: (run: RunPlace) -> Map<String, String> = { emptyMap() },
)

/** An agent with no `launch` for a job is started by the user in a terminal. */
internal class AgentProgram(
    val id: String,
    val name: String,
    val launch: AgentLaunch? = null,
    val folderLaunch: FolderLaunch? = null,
    val look: LookLaunch? = null,
    /** What it prints when nobody is signed in to it. */
    val signedOut: String? = null,
    /** The models it offers with the ones a run takes when the user picked nothing. */
    val models: (program: Path) -> TileAgentModels = { TileAgentModels() },
)

internal class FoundAgent(val program: AgentProgram, val file: Path) {
    /** The models it offers with the ones the user picked; a pick that left the catalog falls back to the default. */
    fun models(config: Config): TileAgentModels {
        val offered = program.models(file)
        val model = config.tile_agent_models[program.id]?.takeIf { id -> offered.models.any { it.id == id } } ?: offered.model
        val efforts = offered.models.firstOrNull { it.id == model }?.efforts
        val effort = config.tile_agent_efforts[program.id]?.takeIf { efforts == null || it in efforts } ?: offered.effort
        return offered.copy(model = model, effort = effort)
    }
}

internal fun Config.picking(agent: String, model: String?, effort: String?): Config = copy(
    tile_agent_program = agent,
    tile_agent_models = if (model == null) tile_agent_models else tile_agent_models + (agent to model),
    tile_agent_efforts = if (effort == null) tile_agent_efforts else tile_agent_efforts + (agent to effort),
)

private fun flags(name: String, values: List<String>) = values.flatMap { listOf(name, it) }

private val codexExtras =
    listOf("view_image", "hooks", "plugins", "apps", "multi_agent", "goals", "image_generation", "skill_mcp_dependency_install")
private val codexSettings = listOf(
    "approval_policy=\"never\"",
    "web_search=\"disabled\"",
    "skills.include_instructions=false",
    "skills.bundled.enabled=false",
    "agents.enabled=false",
    "project_root_markers=[]",
)

private const val CODEX_NO_PROJECT_DOC = "project_doc_max_bytes=0"

private fun codexRun(model: String?, effort: String?, off: List<String>, settings: List<String>, pictures: List<String> = emptyList()): List<String> =
    listOf("exec", "--ephemeral", "--ignore-user-config", "--ignore-rules", "--skip-git-repo-check", "--color", "never") +
        flags("--model", listOfNotNull(model)) + flags("--image", pictures) + flags("--disable", off) +
        flags("-c", listOfNotNull(effort?.let { "model_reasoning_effort=\"$it\"" }) + codexSettings + settings) + "-"

/** Its sandbox starts the program again for every command, so the program itself has to be readable; one from npm runs a file of a package beside it. */
private fun codexFiles(program: Path): Path {
    val file = program.toRealPath()
    return generateSequence(file.parent) { it.parent }.lastOrNull { it.fileName?.toString() == "node_modules" } ?: file.parent
}

private fun codexAccess(access: FolderAccess): String {
    val paths = listOf(access.module to "read", access.folder to "write", codexFiles(access.program) to "read") + access.readOnly.map { it to "read" }
    val rules = listOf(":minimal" to "read") + paths.map { (path, right) -> path.toString() to right }
    return rules.joinToString(",", "{", "}") { (path, right) -> "${JsonPrimitive(path)}=\"$right\"" }
}

internal fun codexProgram(environment: Map<String, String> = System.getenv(), userHome: Path = Path.of(System.getProperty("user.home"))) = AgentProgram(
    "codex",
    "Codex",
    AgentLaunch(
        provenOn = setOf(HostOs.LINUX),
        arguments = { url, model, effort ->
            val settings = listOf(
                CODEX_NO_PROJECT_DOC,
                "default_permissions=\"tile\"",
                "permissions.tile.filesystem={\":minimal\"=\"read\"}",
                "mcp_servers.fresence.url=\"$url\"",
                "mcp_servers.fresence.bearer_token_env_var=\"$SECRET_ENV\"",
                "mcp_servers.fresence.default_tools_approval_mode=\"approve\"",
                "mcp_servers.fresence.tool_timeout_sec=$CODEX_CALL_SECONDS",
            )
            codexRun(model, effort, listOf("shell_tool") + codexExtras, settings)
        },
        environment = { _, run -> codexHome(run, environment, userHome) },
    ),
    FolderLaunch(
        provenOn = setOf(HostOs.LINUX),
        arguments = { access, model, effort ->
            val settings = listOf(
                "default_permissions=\"folder\"",
                "permissions.folder.filesystem=${codexAccess(access)}",
                "shell_environment_policy.set.HOME=${JsonPrimitive(environment["HOME"] ?: userHome.toString())}",
            )
            codexRun(model, effort, codexExtras, settings)
        },
        environment = { run -> codexHome(run, environment, userHome) },
    ),
    LookLaunch(
        provenOn = setOf(HostOs.LINUX),
        client = "codex-mcp-client",
        arguments = { program, picture ->
            val settings = listOf(CODEX_NO_PROJECT_DOC, "default_permissions=\"look\"", "permissions.look.filesystem={\":minimal\"=\"read\"}")
            codexRun(codexModels(program).model, "low", listOf("shell_tool") + codexExtras, settings, listOf(picture.toString()))
        },
        environment = { run -> codexHome(run, environment, userHome) },
    ),
    signedOut = "Not logged in",
    models = ::codexModels,
)

private fun claudeRun(model: String?, effort: String?): List<String> =
    listOf("-p", "--restricted", "--no-session-persistence", "--disable-slash-commands", "--setting-sources", "") +
        flags("--model", listOfNotNull(model)) + flags("--effort", listOfNotNull(effort)) + "--strict-mcp-config"

/** `Edit` rules hold for every tool that writes; a path after `/` is from the root. */
private fun claudeRules(access: FolderAccess): String = buildJsonObject {
    putJsonObject("permissions") {
        putJsonArray("allow") { add("Edit(/${access.folder}/**)") }
        putJsonArray("deny") {
            access.readOnly.plusElement(access.module).forEach {
                add("Edit(/$it)")
                add("Edit(/$it/**)")
            }
        }
    }
}.toString()

/** `--restricted` keeps the file tools inside the two directories, links followed, and no tool here runs a command or reaches the network. */
private fun claudeFolderArguments(access: FolderAccess, model: String?, effort: String?): List<String> =
    claudeRun(model, effort) + listOf("--tools", "Read,Glob,Grep,Edit,Write", "--add-dir", access.module.toString()) +
        listOf("--permission-mode", "dontAsk", "--settings", claudeRules(access))

/** The file name of each program is its id. Until the user picks one, the first of them on the computer draws. */
internal val agentPrograms = listOf(
    AgentProgram(
        "claude",
        "Claude Code",
        AgentLaunch(
            provenOn = setOf(HostOs.LINUX),
            arguments = { url, model, effort ->
                claudeRun(model, effort) + listOf("--mcp-config", CLAUDE_SERVERS.format(url), "--tools", "") +
                    listOf("--permission-mode", "dontAsk", "--allowedTools", "mcp__fresence")
            },
        ),
        folderLaunch = FolderLaunch(provenOn = setOf(HostOs.LINUX), arguments = ::claudeFolderArguments),
        look = LookLaunch(
            provenOn = setOf(HostOs.LINUX),
            client = "claude-code",
            arguments = { _, picture ->
                listOf("-p", "--model", "sonnet", "--effort", "medium", "--setting-sources", "", "--strict-mcp-config", "--no-session-persistence") +
                    listOf("--disable-slash-commands", "--tools", "Read", "--allowedTools", "Read(./${picture.fileName})", "--permission-mode", "dontAsk")
            },
        ),
        signedOut = "Not logged in",
        models = { claudeModels },
    ),
    codexProgram(),
    AgentProgram(
        "opencode",
        "OpenCode",
        AgentLaunch(
            provenOn = setOf(HostOs.LINUX),
            arguments = { _, _, _ -> listOf("run", "--standalone", "--archived") },
            environment = { url, run ->
                mapOf(
                    "OPENCODE_CONFIG_CONTENT" to OPENCODE_SETTINGS.format("$url?wait=$OPENCODE_WAIT_SECONDS"),
                    "XDG_CONFIG_HOME" to run.settings.toString(),
                    "OPENCODE_DISABLE_PROJECT_CONFIG" to "1",
                    "OPENCODE_DISABLE_CLAUDE_CODE" to "1",
                )
            },
        ),
    ),
    antigravity,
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

    /** It may run the program to ask what it can do. */
    fun starts(agent: FoundAgent): Boolean {
        val launch = agent.program.launch ?: return false
        return os in launch.provenOn && launch.usable(agent.file)
    }

    fun looks(agent: FoundAgent): Boolean = agent.program.look?.provenOn?.contains(os) == true

    fun startsInFolder(agent: FoundAgent): Boolean = agent.program.folderLaunch?.provenOn?.contains(os) == true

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
