package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.ui.factory.AgentIcon
import app.fresence.ui.factory.Drawers
import app.fresence.ui.factory.modelsOfChosen
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_card_effort
import app.fresence.ui.resources.factory_card_model
import app.fresence.ui.resources.factory_card_more_models
import app.fresence.ui.resources.factory_card_own_pick
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal const val ASK_MENU_TAG = "ask-menu"

private val MenuGap = 8.dp
private val MenuCorner = RoundedCornerShape(28.dp)
private val AgentHeight = 92.dp
private val SegmentHeight = 40.dp
private const val MODELS_IN_ROW = 3
private const val SHORT_NAME = 6
private const val MENU_FROM = 0.92f
private const val MENU_SETTLED = 0.001f

internal typealias PickAgent = (agent: TileAgentProgram, model: String?, effort: String?) -> Unit

@Composable
internal fun AskChip(drawers: Drawers, open: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val agent = drawers.chosen ?: return
    val offered = drawers.modelsOfChosen()
    val colors = MaterialTheme.colorScheme
    val ink = if (open) colors.onSecondaryContainer else colors.onSurfaceVariant
    val model = offered.models.firstOrNull { it.id == offered.model }?.name ?: agent.name
    Row(
        modifier.height(40.dp).clip(CircleShape).background(if (open) colors.secondaryContainer else Color.Transparent)
            .selectable(open, role = Role.DropdownList, onClick = onOpen).padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        AgentIcon(agent, 18.dp, ink)
        Text(
            listOfNotNull(model, offered.effort).joinToString(),
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Symbol(if (open) "keyboard_arrow_up" else "keyboard_arrow_down", size = 18.dp, tint = ink)
    }
}

private class AboveAnchor(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(anchorBounds.left, (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(0))
}

/** Stands over the field it is composed in and is as wide as it. */
@Composable
internal fun AskMenu(open: Boolean, drawers: Drawers, width: Dp, onPick: PickAgent, onClose: () -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = open
    if (!shown.currentState && !shown.targetState) return
    val gap = with(LocalDensity.current) { MenuGap.roundToPx() }
    Popup(remember(gap) { AboveAnchor(gap) }, onClose, PopupProperties(focusable = true, clippingEnabled = false)) {
        val focus = rememberFocusOnShow()
        AnimatedVisibility(
            shown,
            Modifier.onKeyEvent {
                (it.key == Key.Escape).also { escape -> if (escape && it.type == KeyEventType.KeyUp) onClose() }
            }.focusRequester(focus).focusable(),
            enter = fadeIn(Motion.swapInOverlap) + scaleIn(Motion.panel(MENU_SETTLED), MENU_FROM, TransformOrigin(0f, 1f)),
            exit = fadeOut(Motion.swapOut),
        ) {
            Column(
                Modifier.width(width).testTag(ASK_MENU_TAG).shadow(16.dp, MenuCorner).background(MaterialTheme.colorScheme.surfaceBright, MenuCorner)
                    .animateContentSize(Motion.panel(IntSize(1, 1)), Alignment.BottomStart).padding(10.dp),
                Arrangement.spacedBy(10.dp),
            ) {
                val chosen = drawers.chosen ?: return@Column
                Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(6.dp)) {
                    for (agent in drawers.found.filter { it.starts }) AgentCell(agent, agent.id == chosen.id) { onPick(agent, null, null) }
                }
                Settings(chosen, drawers.modelsOfChosen(), onPick)
            }
        }
    }
}

@Composable
private fun RowScope.AgentCell(agent: TileAgentProgram, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant
    val corner = animateDpAsState(if (on) 28.dp else 18.dp, Motion.panel(Dp.VisibilityThreshold))
    Column(
        Modifier.weight(1f).height(AgentHeight).rounded {
            RoundedCornerShape(corner.value)
        }.background(if (on) colors.primaryContainer else colors.surfaceContainer)
            .selectable(on, role = Role.RadioButton, onClick = onClick),
        Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        AgentIcon(agent, 32.dp, ink)
        Text(agent.name, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Settings(agent: TileAgentProgram, offered: TileAgentModels, onPick: PickAgent) {
    if (offered.models.isEmpty()) {
        Text(
            stringResource(Res.string.factory_card_own_pick, agent.name),
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    var all by remember(agent.id) { mutableStateOf(false) }
    val models = offered.models.filter { all || !it.more || it.id == offered.model }
    val efforts = offered.models.firstOrNull { it.id == offered.model }?.efforts.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.named(stringResource(Res.string.factory_card_model)), Arrangement.spacedBy(3.dp)) {
            val rows = models.chunked(MODELS_IN_ROW)
            val folded = models.size < offered.models.size
            for (row in rows) {
                val more = folded && row === rows.last()
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) {
                    row.forEachIndexed { at, model ->
                        Segment(model.name, model.id == offered.model, at == 0, at == row.lastIndex && !more) { onPick(agent, model.id, null) }
                    }
                    if (more) MoreModels { all = true }
                }
            }
        }
        if (efforts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().named(stringResource(Res.string.factory_card_effort)), Arrangement.spacedBy(3.dp)) {
                efforts.forEachIndexed { at, effort ->
                    Segment(effort, effort == offered.effort, at == 0, at == efforts.lastIndex) { onPick(agent, null, effort) }
                }
            }
        }
    }
}

@Composable
private fun MoreModels(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val named = stringResource(Res.string.factory_card_more_models)
    Tooltip(named) {
        Box(
            Modifier.size(SegmentHeight).clip(RoundedCornerShape(8.dp, 20.dp, 20.dp, 8.dp)).background(colors.surfaceContainer)
                .pressable(onClick = onClick),
            Alignment.Center,
        ) { Symbol("more_horiz", size = 20.dp, tint = colors.onSurface, contentDescription = named) }
    }
}

private fun Modifier.rounded(corners: () -> Shape) = graphicsLayer {
    shape = corners()
    clip = true
}

private fun Modifier.named(name: String) = selectableGroup().semantics { contentDescription = name }

@Composable
private fun RowScope.Segment(text: String, on: Boolean, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val left = animateDpAsState(if (on || first) 20.dp else 8.dp, Motion.panel(Dp.VisibilityThreshold))
    val right = animateDpAsState(if (on || last) 20.dp else 8.dp, Motion.panel(Dp.VisibilityThreshold))
    Box(
        Modifier.weight(text.length.coerceAtLeast(SHORT_NAME).toFloat()).height(SegmentHeight).rounded {
            RoundedCornerShape(left.value, right.value, right.value, left.value)
        }
            .background(if (on) colors.primary else colors.surfaceContainer).selectable(on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (on) colors.onPrimary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
