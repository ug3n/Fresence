package app.fresence.ui.settings

import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileRun
import app.fresence.ui.factory.AGENTS
import app.fresence.ui.factory.AgentTask
import app.fresence.ui.factory.AskAgents
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.programOf
import app.fresence.ui.viewmodel.UiViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** An agent found on this computer. `loaded` is false while what it offers is still being read. */
data class FoundRow(val agent: TileAgentProgram, val loaded: Boolean, val model: String?, val effort: String?, val signedOut: Boolean)

/** The one row of the agent that draws from its own window. */
sealed interface OutsideAgent {
    data class Offered(val copied: Boolean = false) : OutsideAgent

    data class Here(val name: String) : OutsideAgent

    data class PortTaken(val port: Int) : OutsideAgent
}

data class AgentsUiState(
    val found: List<FoundRow> = emptyList(),
    val outside: OutsideAgent = OutsideAgent.Offered(),
    /** False until the computer has been searched for agents. */
    val looked: Boolean = false,
)

class AgentsState(private val host: TileAgentHost?) : UiViewModel() {
    private val copied = MutableStateFlow(false)
    private val looked = MutableStateFlow(false)
    private val asked = AskAgents(host, work)

    /** Null where this device cannot serve an agent. */
    val uiState: StateFlow<AgentsUiState?> = if (host == null) {
        MutableStateFlow(null)
    } else {
        combine(asked.drawers, host.state, host.run, copied, looked, ::project)
            .stateIn(work, SharingStarted.Eagerly, project(asked.drawers.value, host.state.value, host.run.value, copied.value, looked.value))
    }

    init {
        val asking = asked.load()
        work.launch {
            asking.join()
            looked.value = true
        }
        work.launch { host?.state?.collect { if ((it as? TileAgentState.Serving)?.client != null) copied.value = false } }
    }

    /** `put` gets the settings with the private key in them: it goes to the clipboard and nowhere else. */
    fun copy(put: (String) -> Unit) {
        val host = host ?: return
        work.launch {
            host.connect()
            val serving = host.state.value as? TileAgentState.Serving ?: return@launch
            put(AGENTS.last().setup(AgentTask(serving.url, serving.token, "")))
            copied.value = true
        }
    }

    fun retry() {
        work.launch { host?.connect() }
    }

    fun disconnect() {
        copied.value = false
        work.launch { host?.revoke() }
    }

    private fun project(drawers: Drawers, state: TileAgentState, run: TileRun?, copied: Boolean, looked: Boolean): AgentsUiState {
        val failed = (run as? TileRun.Failed)?.takeIf { it.signedOut }
        val found = drawers.found.map { agent ->
            val offered = drawers.models[agent.id]
            val model = offered?.models?.firstOrNull { it.id == offered.model }?.name
            FoundRow(agent, offered != null, model, offered?.effort, signedOut = failed?.agent == agent.name)
        }
        val outside = when (state) {
            is TileAgentState.PortTaken -> OutsideAgent.PortTaken(state.port)
            is TileAgentState.Serving -> state.client?.let { OutsideAgent.Here(programOf(it).name ?: it) } ?: OutsideAgent.Offered(copied)
            TileAgentState.Off -> OutsideAgent.Offered(copied)
        }
        return AgentsUiState(found, outside, looked)
    }
}
