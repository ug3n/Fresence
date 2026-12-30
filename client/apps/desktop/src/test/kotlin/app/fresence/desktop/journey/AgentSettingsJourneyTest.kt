package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

private val AppSettings = hasText("App") and hasClickAction()
private val Agents = hasText("Agents") and hasClickAction()
private val Copy = hasText("Copy") and hasClickAction()
private val Disconnect = hasText("Disconnect") and hasClickAction()
private const val UNAUTHORIZED = 401

class AgentSettingsJourneyTest {
    @Test
    fun anAgentConnectsWithTheCopiedSettingsAndIsDisconnected() = journey("an agent from its own window", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.opensTheAgentsSettings()
        ann.sees("Helper")
        ann.copiesTheAgentSettings()
        val agent = ann.agentWithTheCopiedSettings()
        agent.introducesItself("Cursor")
        ann.sees("Cursor")
        ann.sees("Connected to Fresence")
        ann.disconnectsTheAgent()
        ann.sees("Any agent with MCP")
        assertEquals(UNAUTHORIZED, agent.statusOfAPing())
    }
}

private fun Device.opensTheAgentsSettings() {
    opensSettings()
    step("opens the agents settings") {
        press(AppSettings)
        press(Agents)
    }
}

private fun Device.copiesTheAgentSettings() = step("copies the settings for another agent") {
    press(Copy)
    await("copied settings") { copied.isNotEmpty() }
}

private fun Device.agentWithTheCopiedSettings(): UsersAgent {
    val server = Json.parseToJsonElement(copied).jsonObject.getValue("mcpServers").jsonObject.getValue("fresence").jsonObject
    val key = server.getValue("headers").jsonObject.getValue("Authorization").jsonPrimitive.content.removePrefix("Bearer ")
    return UsersAgent(this, key, server.getValue("url").jsonPrimitive.content)
}

private fun Device.disconnectsTheAgent() = step("disconnects the agent") { press(Disconnect) }
