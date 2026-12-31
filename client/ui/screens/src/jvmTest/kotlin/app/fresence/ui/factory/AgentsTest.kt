package app.fresence.ui.factory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentsTest {
    @Test
    fun connectingAgainReplacesTheOldConnectionAndStartsTheAgent() {
        val lines = programOf("claude-code").setup(AgentTask("http://127.0.0.1:1/mcp", "secret", "wait for wishes")).lines()
        assertEquals("claude mcp remove --scope user fresence", lines[0])
        assertEquals("claude mcp add --transport http --scope user fresence http://127.0.0.1:1/mcp --header \"Authorization: Bearer secret\"", lines[1])
        assertEquals("claude --model sonnet --effort high \"wait for wishes\"", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun everyAgentGetsTheAddressAndTheTokenAndOnlyTheUnknownOneNoCommand() {
        val task = AgentTask("http://127.0.0.1:1/mcp", "secret", "wait for wishes")
        for (program in AGENTS) {
            val setup = program.setup(task)
            assertTrue(task.url in setup && "Bearer secret" in setup, setup)
            assertEquals(program.name != null, setup.endsWith("\"wait for wishes\""), setup)
        }
        assertNull(programOf("some-other-agent").name)
    }
}
