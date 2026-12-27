package app.fresence.ui.factory

/** Where the tiles are served and what the agent is told to do there. */
internal class AgentTask(
    val url: String,
    val token: String,
    val request: String,
    /** Null leaves it to the program's line. */
    val model: String? = null,
    val effort: String? = null,
) {
    /** For a program that cuts a call off after a short while. */
    fun url(waitSeconds: Int) = "$url?wait=$waitSeconds"
}

/** How one agent program is connected and started; a new program is one more entry in [AGENTS]. */
class AgentProgram internal constructor(
    /** Null is any program that is not in the table. */
    val name: String?,
    private val client: String,
    internal val setup: (AgentTask) -> String,
) {
    internal fun isClient(client: String) = client.startsWith(this.client, ignoreCase = true)
}

// `claude mcp add` refuses a name it already has, hence the removal. Lines and not `&&`: Windows PowerShell 5 does not know it.
private val CLAUDE_CODE = AgentProgram("Claude Code", "claude") {
    """
    claude mcp remove --scope user fresence
    claude mcp add --transport http --scope user fresence ${it.url} --header "Authorization: Bearer ${it.token}"
    claude --model ${it.model ?: "sonnet"} --effort ${it.effort ?: "high"} "${it.request}"
    """.trimIndent()
}

private val CODEX = AgentProgram("Codex", "codex") {
    listOfNotNull(
        "codex -c \"mcp_servers.fresence.url=${it.url}\"",
        it.model?.let { model -> "-m $model" },
        "-c \"mcp_servers.fresence.http_headers.Authorization=Bearer ${it.token}\"",
        "-c \"mcp_servers.fresence.tool_timeout_sec=900\"",
        "-c model_reasoning_effort=${it.effort ?: "high"}",
        "\"${it.request}\"",
    ).joinToString(" ")
}

private val OPENCODE = AgentProgram("OpenCode", "opencode") {
    """
    opencode mcp add fresence --global --url "${it.url(waitSeconds = 25)}" --header "Authorization=Bearer ${it.token}"
    opencode --prompt "${it.request}"
    """.trimIndent()
}

private val GEMINI_CLI = AgentProgram("Gemini CLI", "gemini") {
    """
    gemini mcp add --scope user --transport http --timeout 900000 --header "Authorization: Bearer ${it.token}" fresence ${it.url}
    gemini -i "${it.request}"
    """.trimIndent()
}

private val OTHER = AgentProgram(null, "") {
    """
    {
      "mcpServers": {
        "fresence": {
          "type": "http",
          "url": "${it.url(waitSeconds = 50)}",
          "headers": { "Authorization": "Bearer ${it.token}" }
        }
      }
    }
    """.trimIndent()
}

/** The last one takes every client the others do not know. */
internal val AGENTS = listOf(CLAUDE_CODE, CODEX, OPENCODE, GEMINI_CLI, OTHER)

fun programOf(client: String?): AgentProgram = if (client == null) AGENTS.first() else AGENTS.first { it.isClient(client) }
