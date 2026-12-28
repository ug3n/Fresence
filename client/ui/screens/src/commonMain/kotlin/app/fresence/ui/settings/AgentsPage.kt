package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconDisc
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.colors
import app.fresence.ui.factory.AgentIcon
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.agents_another
import app.fresence.ui.resources.agents_any
import app.fresence.ui.resources.agents_connected
import app.fresence.ui.resources.agents_copied_hint
import app.fresence.ui.resources.agents_editor
import app.fresence.ui.resources.agents_outside
import app.fresence.ui.resources.agents_signed_out
import app.fresence.ui.resources.agents_title
import app.fresence.ui.resources.factory_card_own_pick
import app.fresence.ui.resources.factory_disconnect
import app.fresence.ui.resources.factory_port_note
import app.fresence.ui.resources.factory_port_title
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.TextButton
import app.fresence.uikit.rememberCopy
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

class AgentsEvents(val copy: ((String) -> Unit) -> Unit = {}, val retry: () -> Unit = {}, val disconnect: () -> Unit = {})

private fun AgentsState.events() = AgentsEvents(::copy, ::retry, ::disconnect)

@Composable
fun AgentsPage(state: AgentsState, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    ui?.let { AgentsContent(it, remember(state) { state.events() }, onBack, modifier) }
}

@Composable
fun AgentsContent(ui: AgentsUiState, events: AgentsEvents, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.agents_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding), gap = 0.dp) {
            Column {
                Disclosed(ui.found.takeIf { it.isNotEmpty() }) { FoundAgents(it, Modifier.padding(bottom = 16.dp)) }
                OutsideRow(ui.outside, events)
            }
        }
    }
}

@Composable
private fun FoundAgents(found: List<FoundRow>, modifier: Modifier = Modifier) {
    Box(modifier) {
        SettingsGroup(stringResource(Res.string.agents_editor)) {
            found.forEachIndexed { index, row -> FoundAgent(row, groupPosition(index, found.size)) }
        }
    }
}

@Composable
private fun FoundAgent(row: FoundRow, position: GroupPosition) {
    val offers = listOfNotNull(row.model, row.effort).joinToString()
    SettingsItem(
        position,
        leading = {
            val (container, content) = IconTone.PRIMARY.colors()
            Surface(shape = CircleShape, color = container, contentColor = content) {
                Box(Modifier.padding(10.dp)) { AgentIcon(row.agent, 20.dp) }
            }
        },
        title = row.agent.name,
        summary = when {
            !row.loaded -> " "
            row.signedOut -> stringResource(Res.string.agents_signed_out)
            offers.isEmpty() -> stringResource(Res.string.factory_card_own_pick, row.agent.name)
            else -> offers
        },
    )
}

@Composable
private fun OutsideRow(outside: OutsideAgent, events: AgentsEvents) {
    SettingsGroup(stringResource(Res.string.agents_outside)) {
        AnimatedContent(outside, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.TopCenter, label = "outside_agent") { shown ->
            when (shown) {
                is OutsideAgent.Offered -> OfferedAgent(shown.copied, events)
                is OutsideAgent.Here -> ConnectedAgent(shown.name, events)
                is OutsideAgent.PortTaken -> SettingsItem(
                    GroupPosition.SINGLE,
                    "smart_toy",
                    IconTone.ERROR,
                    stringResource(Res.string.factory_port_title, shown.port),
                    stringResource(Res.string.factory_port_note),
                    failed = true,
                    retry = events.retry,
                )
            }
        }
    }
}

@Composable
private fun OfferedAgent(copied: Boolean, events: AgentsEvents) {
    val copy = rememberCopy()
    SettingsItem(
        GroupPosition.SINGLE,
        "smart_toy",
        IconTone.SECONDARY,
        stringResource(Res.string.agents_another),
        stringResource(if (copied) Res.string.agents_copied_hint else Res.string.agents_any),
        trailing = {
            TextButton(onClick = { events.copy { copy(it, true) } }) {
                Text(stringResource(if (copied) KitRes.string.action_copied else KitRes.string.action_copy))
            }
        },
    )
}

@Composable
private fun ConnectedAgent(name: String, events: AgentsEvents) {
    SettingsItem(
        GroupPosition.SINGLE,
        leading = { IconDisc("check", IconTone.PRIMARY.colors()) },
        title = name,
        summary = stringResource(Res.string.agents_connected),
        trailing = { TextButton(onClick = events.disconnect) { Text(stringResource(Res.string.factory_disconnect)) } },
    )
}
