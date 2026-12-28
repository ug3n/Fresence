package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.fresence.model.scene.TileAgentModel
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
import app.fresence.uikit.closesOnTapOutside
import app.fresence.uikit.handCursor
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val ASK_MENU_TAG = "ask-menu"

private val MenuGap = 8.dp
private val MenuCorner = RoundedCornerShape(28.dp)
private val AgentHeight = 48.dp
private val EffortHeight = 40.dp
private val MenuPadding = 10.dp
private val PartGap = 8.dp
private const val MENU_FROM = 0.92f
private const val EDGE_AT_REST = 0.5f
private const val HALF_TURN = 180f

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

/** The height of the menu in px, the one value that its top edge, the reveal of the rare models and the turn of the arrow are read from. */
@Stable
private class MenuEdge {
    private var goal by mutableFloatStateOf(0f)
    private var move: Animatable<Float, AnimationVector1D>? = null

    val height: Float get() = move?.value ?: 0f
    val rests: Boolean get() = height == goal

    fun follow(height: Float) {
        if (move == null) move = Animatable(height)
        goal = height
    }

    suspend fun run() = snapshotFlow { goal }.collectLatest { move?.animateTo(it, Motion.panel(EDGE_AT_REST)) }
}

/** Stands over the field it is composed in and is as wide as it. The popup keeps the whole room over the field, so its window is still while the menu grows. */
@Composable
internal fun AskMenu(open: Boolean, drawers: Drawers, width: Dp, onPick: PickAgent, onClose: () -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = open
    val gap = with(LocalDensity.current) { MenuGap.roundToPx() }
    var room by remember { mutableIntStateOf(0) }
    Spacer(Modifier.onGloballyPositioned { room = (it.positionInWindow().y.roundToInt() - gap).coerceAtLeast(0) })
    if (!shown.currentState && !shown.targetState) return
    Popup(remember(gap) { AboveAnchor(gap) }, onClose, PopupProperties(focusable = open, clippingEnabled = false)) {
        val focus = rememberFocusOnShow(open)
        val edge = remember { MenuEdge() }
        LaunchedEffect(edge) { edge.run() }
        val over = with(LocalDensity.current) { room.toDp() }
        Box(
            Modifier.size(width, over).closesOnTapOutside(edge, { it.y >= room - edge.height }, onClose),
            Alignment.BottomStart,
        ) {
            AnimatedVisibility(
                shown,
                Modifier.onKeyEvent {
                    (it.key == Key.Escape).also { escape -> if (escape && it.type == KeyEventType.KeyUp) onClose() }
                }.focusRequester(focus).focusable(),
                enter = fadeIn(Motion.swapInOverlap) + scaleIn(Motion.panel(Motion.RestFraction), MENU_FROM, TransformOrigin(0f, 1f)),
                exit = fadeOut(Motion.swapOut) + scaleOut(Motion.swapOut, 1f, TransformOrigin(0f, 1f)),
            ) {
                Box(
                    Modifier.testTag(ASK_MENU_TAG).shadow(16.dp, MenuCorner).background(MaterialTheme.colorScheme.surfaceBright, MenuCorner)
                        .clip(MenuCorner).standsBelow(edge).padding(MenuPadding),
                ) { Choice(drawers, edge, room, onPick) }
            }
        }
    }
}

private fun Modifier.standsBelow(edge: MenuEdge) = layout { measurable, constraints ->
    val whole = measurable.measure(constraints.copy(minWidth = constraints.maxWidth, minHeight = constraints.maxHeight))
    val height = edge.height.roundToInt()
    layout(whole.width, height) { whole.place(0, height - whole.height) }
}

@Composable
private fun BoxScope.Choice(drawers: Drawers, edge: MenuEdge, room: Int, onPick: PickAgent) {
    val chosen = drawers.chosen ?: return
    val offered = drawers.modelsOfChosen()
    KeyedContent(
        chosen to offered,
        contentKey = { it.first.id },
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
        label = "ask-menu-models",
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomStart,
    ) { (agent, models) ->
        val below = AgentHeight + PartGap + if (models.models.any { it.efforts.isNotEmpty() }) EffortHeight + PartGap else 0.dp
        Box(Modifier.fillMaxSize().padding(bottom = below), Alignment.BottomStart) {
            Models(agent, models, MenuRoom(edge, room, below + MenuPadding * 2) { transition.targetState == EnterExitState.Visible }, onPick)
        }
    }
    AnimatedContent(
        offered.models.firstOrNull { it.id == offered.model }?.efforts.orEmpty(),
        Modifier.align(Alignment.BottomStart).padding(bottom = AgentHeight + PartGap).fillMaxWidth().height(EffortHeight),
        transitionSpec = { fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut) using null },
        label = "ask-menu-efforts",
    ) { efforts ->
        if (efforts.isEmpty()) Spacer(Modifier.fillMaxSize()) else Efforts(efforts, offered.effort) { onPick(chosen, null, it) }
    }
    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().selectableGroup(), Arrangement.spacedBy(6.dp)) {
        for (agent in drawers.found.filter { it.starts }) {
            Tooltip(agent.name, Modifier.weight(1f)) { AgentCell(agent, agent.id == chosen.id) { onPick(agent, null, null) } }
        }
    }
}

@Composable
private fun AgentCell(agent: TileAgentProgram, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val chosen = animateFloatAsState(if (on) 1f else 0f, Motion.panel(Motion.RestFraction))
    Box(
        Modifier.fillMaxWidth().height(AgentHeight).graphicsLayer {
            shape = RoundedCornerShape(lerp(18.dp, AgentHeight / 2, chosen.value))
            clip = true
        }.drawBehind { drawRect(lerp(colors.surfaceContainer, colors.primaryContainer, chosen.value)) }
            .handCursor().selectable(on, role = Role.RadioButton, onClick = onClick),
        Alignment.Center,
    ) {
        AgentIcon(agent, 22.dp, colors.onSurfaceVariant)
        Box(Modifier.graphicsLayer { alpha = chosen.value }.clearAndSetSemantics {}) { AgentIcon(agent, 22.dp, colors.onPrimaryContainer) }
    }
}

@Composable
private fun Efforts(efforts: List<String>, chosen: String?, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val at = efforts.indexOf(chosen)
    val last = remember { mutableIntStateOf(at.coerceAtLeast(0)) }
    if (at >= 0) last.intValue = at
    val place = animateFloatAsState(last.intValue.toFloat(), Motion.panel(Motion.RestFraction))
    val filled = animateFloatAsState(if (at >= 0) 1f else 0f, if (at >= 0) Motion.swapInOverlap else Motion.swapOut)
    Row(
        Modifier.fillMaxSize().background(colors.surfaceContainer, CircleShape).padding(3.dp).drawBehind {
            val cell = size.width / efforts.size
            drawRoundRect(colors.primary, Offset(cell * place.value, 0f), Size(cell, size.height), CornerRadius(size.height / 2), alpha = filled.value)
        }.named(stringResource(Res.string.factory_card_effort)),
    ) {
        efforts.forEachIndexed { index, effort ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(CircleShape).handCursor()
                    .selectable(index == at, role = Role.RadioButton) { onPick(effort) },
                Alignment.Center,
            ) {
                BasicText(
                    effort,
                    style = MaterialTheme.typography.labelLarge,
                    color = {
                        val covered = (1f - abs(place.value - index)).coerceIn(0f, 1f) * filled.value
                        lerp(colors.onSurfaceVariant, colors.onPrimary, covered)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private class MenuRoom(val edge: MenuEdge, private val limit: Int, val rest: Dp, private val chosen: () -> Boolean) {
    /** Sends the edge to where the list needs it and says how far the rare models are out at the edge of now. */
    fun unfolded(rare: RareModels, folded: Int, whole: Int): Float {
        val low = folded.coerceAtMost(limit).toFloat()
        val high = whole.coerceAtMost(limit).toFloat()
        rare.foldedEdge = low
        if (chosen()) edge.follow(if (rare.all) high else low)
        return when {
            whole == folded -> 0f
            low == high -> if (rare.all) 1f else 0f
            else -> ((edge.height - low) / (high - low)).coerceIn(0f, 1f)
        }
    }
}

/** Which rare models are listed and where the fold is going. */
@Stable
private class RareModels(first: String?) {
    var all by mutableStateOf(false)
        private set
    private var kept by mutableStateOf(setOfNotNull(first))
    var foldedEdge = Float.MAX_VALUE
    var out by mutableFloatStateOf(0f)

    fun lists(model: TileAgentModel, chosen: String?) = !model.more || model.id == chosen || model.id in kept

    fun turn(chosen: String?, atRest: Boolean) {
        if (all) kept = if (atRest) setOfNotNull(chosen) else kept + setOfNotNull(chosen)
        all = !all
    }
}

private class FoldingList(private val arrow: Placeable?, private val lines: List<Placeable>, private val stays: List<Boolean>) {
    private val head = arrow?.height ?: 0
    val whole = head + lines.sumOf { it.height }
    val folded = head + lines.filterIndexed { index, _ -> stays[index] }.sumOf { it.height }

    fun placeIn(scope: Placeable.PlacementScope, unfolded: Float) = with(scope) {
        arrow?.place(0, 0)
        var inFold = lerp(folded, whole, unfolded)
        var inWhole = inFold
        for (index in lines.indices.reversed()) {
            val line = lines[index]
            inWhole -= line.height
            if (stays[index]) {
                inFold -= line.height
                line.place(0, lerp(inFold, inWhole, unfolded))
            } else {
                val bare = (inWhole + line.height - head).toFloat() / line.height
                line.placeWithLayer(0, inWhole) { alpha = (bare * 2f - 1f).coerceIn(0f, 1f) }
            }
        }
    }
}

@Composable
private fun Models(agent: TileAgentProgram, offered: TileAgentModels, room: MenuRoom, onPick: PickAgent) {
    val models = remember(offered.models) { offered.models.sortedBy { !it.more } }
    val rare = remember(offered.models) { RareModels(offered.model) }
    val unfolds by remember(rare, room.edge) { derivedStateOf { rare.all || room.edge.height > rare.foldedEdge } }
    val shown = models.filter { unfolds || rare.lists(it, offered.model) }
    val stays = shown.map { rare.lists(it, offered.model) }.ifEmpty { listOf(true) }
    Layout(
        contents = listOf(
            { if (models.any { it.more }) MoreModels({ rare.out }) { rare.turn(offered.model, room.edge.rests) } },
            {
                for (model in shown) key(model.id) { ModelRow(model.name, model.id == offered.model) { onPick(agent, model.id, null) } }
                if (models.isEmpty()) OwnPick(agent.name)
            },
        ),
        Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true).fillMaxWidth()
            .then(if (models.isEmpty()) Modifier else Modifier.named(stringResource(Res.string.factory_card_model))),
    ) { (arrows, rows), constraints ->
        val list = FoldingList(arrows.firstOrNull()?.measure(constraints), rows.map { it.measure(constraints) }, stays)
        val rest = room.rest.roundToPx()
        val unfolded = room.unfolded(rare, list.folded + rest, list.whole + rest)
        rare.out = unfolded
        layout(constraints.maxWidth, lerp(list.folded, list.whole, unfolded)) { list.placeIn(this, unfolded) }
    }
}

@Composable
private fun ModelRow(name: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val chosen = animateFloatAsState(if (on) 1f else 0f, if (on) Motion.swapInOverlap else Motion.swapOut)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp)).drawBehind { drawRect(colors.surfaceContainer, alpha = chosen.value) }
            .handCursor().selectable(on, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        BasicText(
            name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = { lerp(colors.onSurfaceVariant, colors.onSurface, chosen.value) },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Symbol("check", Modifier.graphicsLayer { alpha = chosen.value }, size = 20.dp, tint = colors.primary)
    }
}

@Composable
private fun OwnPick(agent: String) = Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 8.dp), Alignment.CenterStart) {
    Text(
        stringResource(Res.string.factory_card_own_pick, agent),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MoreModels(out: () -> Float, onClick: () -> Unit) {
    val named = stringResource(Res.string.factory_card_more_models)
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        Tooltip(named) {
            Box(Modifier.size(64.dp, 28.dp).clip(CircleShape).pressable(onClick = onClick), Alignment.Center) {
                Symbol(
                    "keyboard_arrow_up",
                    Modifier.graphicsLayer { rotationZ = HALF_TURN * out() },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = named,
                )
            }
        }
    }
}

private fun Modifier.named(name: String) = selectableGroup().semantics { contentDescription = name }
