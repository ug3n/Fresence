package app.fresence.ui.factory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.TileAgentProgram
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_another_agent
import app.fresence.ui.resources.factory_any_chat
import app.fresence.ui.resources.factory_any_chat_note
import app.fresence.ui.resources.factory_by_hand_note
import app.fresence.ui.resources.factory_cancel
import app.fresence.ui.resources.factory_draw
import app.fresence.ui.resources.factory_draw_once
import app.fresence.ui.resources.factory_draw_with
import app.fresence.ui.resources.factory_pick_another
import app.fresence.ui.resources.factory_said
import app.fresence.ui.resources.factory_said_nothing
import app.fresence.ui.resources.factory_understood
import app.fresence.ui.resources.factory_who_draws
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.theme.MonoFamily
import org.jetbrains.compose.resources.stringResource

private val SAID_HEIGHT = 280.dp
private val STEP_WIDTH = 440.dp

/** The button names the agent it starts and its second half picks another; before the first choice it is `onUnpick`. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DrawSteps(
    drawers: Drawers,
    events: FactoryEvents,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onUnpick: () -> Unit = events.onChoice,
) {
    val picked = drawers.picked
    val tall = SplitButtonDefaults.MediumContainerHeight
    if (picked == null) {
        Button(onUnpick, modifier.heightIn(min = tall), enabled = enabled) { DrawLabel(stringResource(Res.string.factory_draw)) }
    } else {
        AgentSplitButton({ events.onDraw(picked) }, events.onChoice, modifier.widthIn(max = STEP_WIDTH), enabled) {
            DrawLabel(stringResource(Res.string.factory_draw_with, picked.name))
        }
    }
}

/** The first half starts the picked agent, the second one picks another. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgentSplitButton(
    onStart: () -> Unit,
    onAnother: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable RowScope.() -> Unit,
) {
    val tall = SplitButtonDefaults.MediumContainerHeight
    Row(modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(SplitButtonDefaults.Spacing)) {
        SplitButtonDefaults.LeadingButton(
            onStart,
            Modifier.weight(1f, fill = false).heightIn(min = tall),
            enabled,
            SplitButtonDefaults.leadingButtonShapesFor(tall),
            content = label,
        )
        SplitButtonDefaults.TrailingButton(
            onAnother,
            Modifier.fillMaxHeight().heightIn(min = tall),
            enabled,
            SplitButtonDefaults.trailingButtonShapesFor(tall),
        ) {
            val another = stringResource(Res.string.factory_pick_another)
            Tooltip(another) { Symbol("keyboard_arrow_down", contentDescription = another) }
        }
    }
}

@Composable
private fun RowScope.DrawLabel(text: String) {
    Symbol("draw", Modifier.padding(end = 8.dp), size = 20.dp)
    Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
}

@Composable
internal fun SaidButton(events: FactoryEvents) = TextButton(events.onSaid) { Text(stringResource(Res.string.factory_said)) }

@Composable
internal fun WhoDrawsSheet(found: List<TileAgentProgram>, events: FactoryEvents) {
    val (starting, byHand) = found.partition { it.starts }
    FresenceSheet(events.onCloseChoice, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp), spacing = 8.dp) {
        Text(stringResource(Res.string.factory_who_draws), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.headlineSmall)
        for (agent in starting) AgentRow("computer", agent.name, stringResource(Res.string.factory_draw_once)) { events.onDraw(agent) }
        events.onDrawByChat?.let { AgentRow("chat", stringResource(Res.string.factory_any_chat), stringResource(Res.string.factory_any_chat_note), it) }
        for (agent in byHand) AgentRow("terminal", agent.name, stringResource(Res.string.factory_by_hand_note)) { events.onByHand(agent) }
        AgentRow("terminal", stringResource(Res.string.factory_another_agent), stringResource(Res.string.factory_by_hand_note)) { events.onByHand(null) }
        TextButton(events.onCloseChoice, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.factory_cancel)) }
    }
}

@Composable
internal fun AgentRow(icon: String, name: String, note: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHighest) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Symbol(icon, size = 24.dp, tint = colors.primary)
            Column {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun SaidSheet(words: String, onClose: () -> Unit) {
    FresenceSheet(onClose, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)) {
        Text(stringResource(Res.string.factory_said), style = MaterialTheme.typography.headlineSmall)
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerHighest) {
            Text(
                words.trim().ifEmpty { stringResource(Res.string.factory_said_nothing) },
                Modifier.heightIn(max = SAID_HEIGHT).verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = MonoFamily,
            )
        }
        TextButton(onClose, Modifier.fillMaxWidth()) { Text(stringResource(Res.string.factory_understood)) }
    }
}
