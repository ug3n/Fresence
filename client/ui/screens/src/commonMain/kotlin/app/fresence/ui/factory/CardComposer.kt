package app.fresence.ui.factory

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_card_effort
import app.fresence.ui.resources.factory_card_mix
import app.fresence.ui.resources.factory_card_model
import app.fresence.ui.resources.factory_card_more_models
import app.fresence.ui.resources.factory_card_other_way
import app.fresence.ui.resources.factory_card_own
import app.fresence.ui.resources.factory_card_own_pick
import app.fresence.ui.resources.factory_card_theme_hint
import app.fresence.ui.resources.factory_card_with_ready
import app.fresence.ui.resources.factory_draw_with
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.ic_agent_claude
import app.fresence.ui.resources.ic_agent_codex
import app.fresence.ui.resources.ic_agent_opencode
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.sendOnEnter
import app.fresence.uikit.theme.sheetSurface
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PICKER_WIDTH = 448.dp
private val EFFORT_WIDTH = 112.dp
private val LINE_HEIGHT = 40.dp

/** The theme of a card with who draws it: one field, the chip that picks and the arrow. */
@Composable
internal fun CardComposer(page: FactoryPage.CardAsk, text: String, events: FactoryEvents) {
    val colors = MaterialTheme.colorScheme
    val agent = page.drawers?.chosen
    val send: () -> Unit = {
        when {
            page.needsAgent || agent == null -> events.onAsk()
            agent.starts -> events.onDraw(agent)
            else -> events.onDrawByHand(agent)
        }
    }
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), colors.surfaceContainerHigh) {
        Column(Modifier.padding(8.dp)) {
            val hint = stringResource(Res.string.factory_card_theme_hint)
            BasicTextField(
                value = text,
                onValueChange = events.onText,
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 16.dp)
                    .focusRequester(rememberFocusOnShow()).sendOnEnter { if (text.isNotBlank()) send() },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) send() }),
                maxLines = 3,
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { field ->
                    if (text.isEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Picker(page.drawers, page.makeup, events) }
                if (!page.needsAgent) {
                    val named = if (agent?.starts == true) stringResource(Res.string.factory_draw_with, agent.name) else stringResource(Res.string.factory_send)
                    Tooltip(named, Modifier.padding(start = 8.dp)) {
                        FilledIconButton(send, Modifier.size(40.dp), enabled = text.isNotBlank()) {
                            Symbol("arrow_upward", contentDescription = named)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Picker(drawers: Drawers?, makeup: CardMakeup, events: FactoryEvents) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    val agent = drawers?.chosen
    val offered = agent?.let { drawers.models[it.id] } ?: TileAgentModels()
    LaunchedEffect(drawers?.found) { if (drawers != null) events.onModels() }
    Row(
        Modifier.height(LINE_HEIGHT).clip(CircleShape)
            .background(if (open) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
            .selectable(open, role = Role.DropdownList) { open = true }
            .padding(start = 12.dp, end = 8.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        if (agent != null) AgentIcon(agent, 18.dp)
        Text(
            chipLabel(agent, offered, makeup),
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Symbol("keyboard_arrow_down", size = 18.dp, tint = colors.onSurfaceVariant)
    }
    DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp), containerColor = colors.sheetSurface) {
        Column(Modifier.width(PICKER_WIDTH)) {
            if (drawers != null && agent != null) {
                Row(Modifier.height(IntrinsicSize.Min).padding(horizontal = 8.dp)) {
                    Rail(drawers.found, agent, events)
                    Models(agent, offered, events, Modifier.weight(1f))
                    if (offered.models.isNotEmpty()) Efforts(agent, offered, events)
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = colors.outlineVariant)
            }
            MakeupSwitch(makeup, events.onMakeup)
            if (drawers != null) {
                TextButton(
                    onClick = {
                        open = false
                        events.onDrawByHand(null)
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(stringResource(Res.string.factory_card_other_way)) }
            }
        }
    }
}

@Composable
private fun chipLabel(agent: TileAgentProgram?, offered: TileAgentModels, makeup: CardMakeup): String {
    if (agent == null) {
        return stringResource(if (makeup == CardMakeup.MIX) Res.string.factory_card_mix else Res.string.factory_card_own)
    }
    val model = offered.models.firstOrNull { it.id == offered.model }?.name ?: agent.name
    return listOfNotNull(model, offered.effort).joinToString()
}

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
private fun Rail(found: List<TileAgentProgram>, chosen: TileAgentProgram, events: FactoryEvents) = Column(Modifier.width(48.dp)) {
    for (agent in found) {
        val on = agent.id == chosen.id
        Box(
            Modifier.width(48.dp).height(LINE_HEIGHT).clip(RoundedCornerShape(12.dp))
                .selectable(on, role = Role.Tab) { events.onPick(agent, null, null) },
            Alignment.Center,
        ) {
            AgentIcon(agent, 24.dp)
            if (on) {
                Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

@Composable
private fun Models(agent: TileAgentProgram, offered: TileAgentModels, events: FactoryEvents, modifier: Modifier = Modifier) {
    var all by remember(agent.id) { mutableStateOf(false) }
    Column(modifier.padding(start = 4.dp, end = 8.dp)) {
        if (offered.models.isEmpty()) {
            Box(Modifier.fillMaxHeight().padding(start = 12.dp), Alignment.CenterStart) {
                Text(
                    stringResource(Res.string.factory_card_own_pick, agent.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Heading(stringResource(Res.string.factory_card_model))
            for (model in offered.models.filter { all || !it.more || it.id == offered.model }) {
                val on = model.id == offered.model
                val fill = if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.sheetSurface
                Line(Modifier.background(fill).selectable(on) { events.onPick(agent, model.id, null) }) {
                    Text(model.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!all && offered.models.any { it.more && it.id != offered.model }) {
                Line(Modifier.selectable(false) { all = true }) {
                    Text(
                        stringResource(Res.string.factory_card_more_models),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Symbol("chevron_right", size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Efforts(agent: TileAgentProgram, offered: TileAgentModels, events: FactoryEvents) = Column(Modifier.width(EFFORT_WIDTH)) {
    val colors = MaterialTheme.colorScheme
    Heading(stringResource(Res.string.factory_card_effort))
    for (effort in offered.models.firstOrNull { it.id == offered.model }?.efforts.orEmpty()) {
        val on = effort == offered.effort
        Line(Modifier.selectable(on) { events.onPick(agent, null, effort) }) {
            Text(effort, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (on) colors.primary else colors.onSurface)
            if (on) Symbol("check", size = 18.dp, tint = colors.primary)
        }
    }
}

@Composable
private fun MakeupSwitch(makeup: CardMakeup, onMakeup: (CardMakeup) -> Unit) {
    val mix = makeup == CardMakeup.MIX
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(mix, role = Role.Switch) { onMakeup(if (it) CardMakeup.MIX else CardMakeup.OWN) }
            .padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.factory_card_with_ready), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(mix, null)
    }
}

@Composable
private fun Line(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().height(LINE_HEIGHT).clip(RoundedCornerShape(12.dp)).then(modifier).padding(horizontal = 12.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterVertically,
    content,
)

@Composable
private fun Heading(text: String) = Box(Modifier.height(32.dp).padding(start = 12.dp), Alignment.CenterStart) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}
