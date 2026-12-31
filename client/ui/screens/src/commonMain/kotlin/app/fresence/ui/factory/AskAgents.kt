package app.fresence.ui.factory

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import app.fresence.model.scene.AgentCatalog
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_out_of_time
import app.fresence.ui.resources.factory_signed_out
import app.fresence.ui.resources.ic_agent_claude
import app.fresence.ui.resources.ic_agent_codex
import app.fresence.ui.resources.ic_agent_opencode
import app.fresence.uikit.Symbol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The agents of this computer the app can start by a tap. */
data class Drawers(
    val found: List<TileAgentProgram> = emptyList(),
    /** What each of [found] offers, by its id; empty until a page asks. */
    val models: Map<String, TileAgentModels> = emptyMap(),
    /** False until the computer has been searched for agents. */
    val looked: Boolean = false,
) {
    /** Who a card is asked from, so that nobody is asked who draws it. */
    val chosen: TileAgentProgram? get() = found.firstOrNull { it.picked } ?: found.firstOrNull { it.starts } ?: found.firstOrNull()
}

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

@Composable
internal fun AgentIcon(agent: TileAgentProgram, size: Dp, tint: Color = LocalContentColor.current) {
    val modifier = Modifier.size(size)
    when (agent.id) {
        "claude" -> Image(painterResource(Res.drawable.ic_agent_claude), agent.name, modifier)
        "codex" -> Icon(painterResource(Res.drawable.ic_agent_codex), agent.name, modifier, tint)
        "opencode" -> Icon(painterResource(Res.drawable.ic_agent_opencode), agent.name, modifier, tint)
        "agy" -> Symbol("rocket_launch", size = size, tint = tint, contentDescription = agent.name)
        else -> Symbol("terminal", size = size, tint = tint, contentDescription = agent.name)
    }
}

@Composable
internal fun gaveUpReason(agent: String, signedOut: Boolean, outOfTime: Boolean): String? = when {
    signedOut -> stringResource(Res.string.factory_signed_out, agent)
    outOfTime -> stringResource(Res.string.factory_out_of_time)
    else -> null
}
