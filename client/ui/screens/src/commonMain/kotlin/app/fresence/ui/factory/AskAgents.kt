package app.fresence.ui.factory

import app.fresence.model.scene.AgentCatalog
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Who can draw what the field asks for. */
class AskAgents(private val host: AgentCatalog?, private val work: CoroutineScope) {
    private val known = MutableStateFlow(Drawers())
    val drawers: StateFlow<Drawers> = known

    fun load(): Job = work.launch { find() }

    fun pick(agent: TileAgentProgram, model: String?, effort: String?) {
        work.launch {
            host?.pick(agent.id, model, effort)
            find()
        }
    }

    private suspend fun find() {
        val found = host?.agents().orEmpty()
        known.update { it.copy(found = found, looked = true) }
        for (agent in found) host?.models(agent.id)?.let { models -> known.update { it.copy(models = it.models + (agent.id to models)) } }
    }
}

internal fun Drawers.starter(): TileAgentProgram? = chosen?.takeIf { it.starts }

internal fun Drawers.modelsOfChosen(): TileAgentModels = chosen?.let { models[it.id] } ?: TileAgentModels()
