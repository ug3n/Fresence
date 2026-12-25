package app.fresence.ui.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.ui.BuiltinPack
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.packs_all
import app.fresence.ui.resources.packs_current
import app.fresence.ui.resources.packs_quick_cancel
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.PagerDots
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.position
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

const val PACK_OVERVIEW_MIN = 5

private val MiniCardWidth = 320.dp
private val MiniCellMin = 150.dp
private val OverviewPeek = 96.dp
private const val OverviewHeight = 0.85f

@Composable
internal fun PackOverview(pages: List<BuiltinPack>, shown: Int, sources: List<String>, onPick: (Int) -> Unit, onDismiss: () -> Unit) =
    FresenceSheet(onDismiss, padding = PaddingValues(0.dp), spacing = 0.dp) {
        Text(stringResource(Res.string.packs_all), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
        val grid = rememberLazyGridState()
        val peek = with(LocalDensity.current) { OverviewPeek.roundToPx() }
        LaunchedEffect(Unit) { grid.scrollToItem(shown, -peek) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(MiniCellMin),
            state = grid,
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().fillMaxHeight(OverviewHeight),
        ) {
            itemsIndexed(pages) { i, page -> MiniPack(page, sources, i == shown) { onPick(i) } }
        }
    }

@Composable
private fun MiniPack(page: BuiltinPack, sources: List<String>, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val preview = page.preview(sources)
    val frame = RoundedCornerShape(16.dp)
    val pressArea = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
    Column(Modifier.clip(pressArea).selectable(selected, role = Role.Button, onClick = onClick), Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(page.name),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.primary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth().clearAndSetSemantics {}.clip(frame).background(colors.surfaceContainerHigh)
                .then(if (selected) Modifier.border(2.dp, colors.primary, frame) else Modifier)
                .padding(8.dp),
        ) {
            Column(Modifier.shrunk(MiniCardWidth, maxWidth / MiniCardWidth), Arrangement.spacedBy(12.dp)) {
                CardGrid(preview.card.row, GridKind.ROW, null, null, live = false, warmUp = false)
                CardGrid(preview.card.detail, GridKind.DETAIL, null, null, live = false, warmUp = false)
            }
        }
    }
}

private fun Modifier.shrunk(natural: Dp, scale: Float) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixedWidth(natural.roundToPx()))
    layout((placeable.width * scale).roundToInt(), (placeable.height * scale).roundToInt()) {
        placeable.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

internal class QuickPacks(val titles: List<String>, val current: Int, val onHover: (Int) -> Unit, val onEnd: (Int) -> Unit)

private data class QuickHold(val index: Int, val cancelling: Boolean)

private class QuickSession(val packs: QuickPacks, val coordinates: LayoutCoordinates, val origin: Offset, val scale: QuickScale, var shown: QuickHold) {
    fun moveTo(position: Offset, reach: Float, slack: Float, haptics: Haptics): QuickHold? {
        val at = coordinates.takeIf { it.isAttached }?.localToRoot(position) ?: return null
        val cancelling = abs(at.y - origin.y) > reach
        val index = if (cancelling) packs.current else scale.pageAt(at.x, shown.index, slack)
        if (index != shown.index) {
            haptics.play(Haptic.SCRUB_STEP)
            packs.onHover(index)
        }
        if (index == shown.index && cancelling == shown.cancelling) return null
        shown = QuickHold(index, cancelling)
        return shown
    }
}

private class QuickPlaced {
    var coordinates: LayoutCoordinates? = null
}

// The window's width is the list: the finger's start stands for the current pack, and each side splits evenly
// between the packs on that side, so the first and the last are both one slide away.
private class QuickScale(private val origin: Float, width: Float, private val start: Int, private val count: Int) {
    private val earlierStep = (origin / (start + HALF_SLOT)).coerceAtLeast(1f)
    private val laterStep = ((width - origin) / (count - 1 - start + HALF_SLOT)).coerceAtLeast(1f)

    fun pageAt(x: Float, current: Int, slack: Float): Int {
        val page = pageOf(x)
        if (page == current) return current
        return if (pageOf(x + if (page > current) -slack else slack) == current) current else page
    }

    private fun pageOf(x: Float): Int {
        val position = if (x >= origin) start + (x - origin) / laterStep else start - (origin - x) / earlierStep
        return position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))
    }

    private companion object {
        const val HALF_SLOT = 0.5f
    }
}

private val QuickPanelWidth = 328.dp
private val QuickPanelHeight = 72.dp
private val QuickMargin = 8.dp
private val QuickPadding = 24.dp
private val QuickNameGap = 10.dp
private val QuickReach = 72.dp
private val QuickSlack = 8.dp
private const val QuickBodyFrom = 0.35f
private val QuickNameSlide = Motion.quickSlide

@Stable
internal class QuickRest(val fill: () -> Color, private val lifted: () -> Boolean) {
    var height by mutableIntStateOf(0)
        private set
    val surface = Modifier.onSizeChanged { height = it.height }

    fun ownFill(): Color = if (lifted()) Color.Transparent else fill()
}

@Composable
internal fun QuickPackHold(
    quick: QuickPacks?,
    fill: () -> Color,
    modifier: Modifier = Modifier,
    growsUp: Boolean = false,
    content: @Composable (QuickRest) -> Unit,
) {
    var hold by remember { mutableStateOf<QuickHold?>(null) }
    var last by remember { mutableStateOf<QuickHold?>(null) }
    val open by animateFloatAsState(if (hold != null) 1f else 0f, Motion.panel(Motion.RestFraction))
    val haptics = rememberHaptics()
    val latest by rememberUpdatedState(quick)
    val placed = remember { QuickPlaced() }
    var session by remember { mutableStateOf<QuickSession?>(null) }
    val reach = with(LocalDensity.current) { QuickReach.toPx() }
    val slack = with(LocalDensity.current) { QuickSlack.toPx() }
    val holding = if (quick == null) {
        Modifier
    } else {
        Modifier.onGloballyPositioned { placed.coordinates = it }.gestureOwner(
            key = Unit,
            requireUnconsumed = false,
            claims = true,
            liftOnHold = { true },
            handlers = GestureHandlers(
                onDragStart = { touch ->
                    val packs = latest
                    val coordinates = placed.coordinates?.takeIf { it.isAttached }
                    if (packs != null && coordinates != null) {
                        haptics.play(Haptic.HOLD_DONE)
                        val origin = coordinates.localToRoot(touch.down)
                        val scale = QuickScale(origin.x, coordinates.findRootCoordinates().size.width.toFloat(), packs.current, packs.titles.size)
                        val started = QuickSession(packs, coordinates, origin, scale, QuickHold(packs.current, cancelling = false))
                        session = started
                        hold = started.shown
                        last = started.shown
                    }
                },
                onDrag = { touch ->
                    session?.moveTo(touch.position, reach, slack, haptics)?.let {
                        hold = it
                        last = it
                    }
                },
                onEnd = { effect, _ ->
                    session?.let { ended ->
                        hold = null
                        session = null
                        ended.packs.onEnd(if (effect == GestureEffect.Released) ended.shown.index else ended.packs.current)
                    }
                },
            ),
        )
    }
    val raised = remember {
        derivedStateOf { last?.takeIf { (hold != null || open > 0f) && it.index < (latest?.titles?.size ?: 0) } }
    }
    val currentFill by rememberUpdatedState(fill)
    val rest = remember { QuickRest({ currentFill() }) { raised.value != null } }
    Box(modifier.then(holding), contentAlignment = Alignment.Center) {
        val shown = raised.value
        if (quick != null && shown != null) QuickPanel(quick, shown, placed, rest, growsUp) { open }
        Box(Modifier.graphicsLayer { alpha = (1f - open * 3f).coerceIn(0f, 1f) }) { content(rest) }
    }
}

@Composable
private fun BoxScope.QuickPanel(packs: QuickPacks, hold: QuickHold, anchor: QuickPlaced, rest: QuickRest, growsUp: Boolean, open: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val position by animateFloatAsState(hold.index.toFloat(), Motion.panel(Motion.RestFraction))
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val width = minOf(QuickPanelWidth, window - QuickMargin * 2)
    Surface(
        Modifier.matchParentSize().clearAndSetSemantics {}.layout { measurable, constraints ->
            val restHeight = minOf(constraints.maxHeight, rest.height)
            val w = lerp(constraints.maxWidth.toFloat(), width.toPx(), open()).roundToInt().coerceAtLeast(constraints.maxWidth)
            val h = lerp(restHeight.toFloat(), QuickPanelHeight.toPx(), open()).roundToInt().coerceAtLeast(restHeight)
            val panel = measurable.measure(Constraints.fixed(w, h))
            val centred = (constraints.maxWidth - w) / 2
            val box = anchor.coordinates?.takeIf { it.isAttached }
            val x = if (box == null) {
                centred
            } else {
                val left = box.positionInRoot().x.roundToInt()
                val margin = QuickMargin.roundToPx()
                (left + centred).coerceIn(margin, (box.findRootCoordinates().size.width - w - margin).coerceAtLeast(margin)) - left
            }
            val below = if (growsUp) ((constraints.maxHeight - restHeight) / 2f).roundToInt() + restHeight else (constraints.maxHeight + h) / 2
            layout(constraints.maxWidth, constraints.maxHeight) { panel.place(x, below - h) }
        }.drawBehind {
            val fill = lerp(rest.fill(), colors.surfaceContainerHighest, open().coerceIn(0f, 1f))
            drawRoundRect(fill, cornerRadius = CornerRadius(size.minDimension / 2))
        },
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = colors.onSurface,
    ) {
        Column(
            Modifier.graphicsLayer { alpha = ((open() - QuickBodyFrom) / (1f - QuickBodyFrom)).coerceIn(0f, 1f) }.padding(horizontal = QuickPadding),
            verticalArrangement = Arrangement.spacedBy(QuickNameGap, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            QuickName(hold, packs.titles)
            PagerDots(packs.titles.size, { position }, Modifier.fitWidth(), colorAt = { if (it == packs.current) colors.onSurface else colors.outlineVariant })
        }
    }
}

@Composable
private fun QuickName(hold: QuickHold, titles: List<String>) {
    val colors = MaterialTheme.colorScheme
    val cancel = stringResource(Res.string.packs_quick_cancel)
    AnimatedContent(
        hold,
        Modifier.fillMaxWidth().clipToBounds(),
        transitionSpec = {
            if (targetState.index == initialState.index) {
                fadeIn() togetherWith fadeOut()
            } else {
                val direction = if (targetState.index > initialState.index) 1 else -1
                (slideInHorizontally(QuickNameSlide) { direction * it / 2 } + fadeIn()) togetherWith
                    (slideOutHorizontally(QuickNameSlide) { -direction * it / 2 } + fadeOut())
            }
        },
        contentAlignment = Alignment.Center,
    ) { shown ->
        Text(
            if (shown.cancelling) cancel else titles[shown.index],
            Modifier.fillMaxWidth(),
            color = if (shown.cancelling) colors.error else colors.onSurface,
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.fitWidth() = layout { measurable, constraints ->
    val natural = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val fit = minOf(1f, constraints.maxWidth.toFloat() / natural.width)
    layout(minOf(natural.width, constraints.maxWidth), natural.height) {
        natural.placeWithLayer(0, 0) {
            scaleX = fit
            scaleY = fit
            transformOrigin = TransformOrigin(0f, 0.5f)
        }
    }
}

@Composable
internal fun rememberQuickPacks(sets: List<EditorSet>, onHover: (EditorSet?) -> Unit, onEnd: (EditorSet?) -> Unit): QuickPacks? {
    val items = remember(sets) { sets.partition { it.name != null }.let { (own, builtin) -> own.reversed() + null + builtin } }
    val current = stringResource(Res.string.packs_current)
    val titles = items.map { it?.title() ?: current }
    return if (items.size < 2) null else QuickPacks(titles, items.indexOf(null), onHover = { onHover(items[it]) }, onEnd = { onEnd(items[it]) })
}
