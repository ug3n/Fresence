package app.fresence.ui.rooms

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.offset
import app.fresence.card.geometry.TileGap
import app.fresence.card.grid.LocalTileMountPage
import app.fresence.card.grid.TileMountPage
import app.fresence.card.grid.TileMounts
import app.fresence.card.tile.LocalTilesClosing
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleValue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val LaidOutWait = 1.seconds
private val TouchShareOfFrame = 5.milliseconds
private const val WARM_AFTER_STILL_MS = 40L

@Composable
internal fun Fold(open: Boolean, content: @Composable () -> Unit) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val latestOpen by rememberUpdatedState(open)
    val height = remember { Animatable(if (open) 1f else 0f) }
    val alpha = remember { Animatable(if (open) 1f else 0f) }
    val mounted by remember { derivedStateOf { latestOpen || height.value > 0f } }
    LaunchedEffect(open) {
        val target = if (open) 1f else 0f
        coroutineScope {
            launch { height.animateTo(target, Motion.page(Motion.RestFraction)) }
            launch { alpha.animateTo(target, effects) }
        }
    }
    if (!mounted) return
    Box(
        Modifier
            .graphicsLayer {
                this.alpha = alpha.value
                clip = height.value < 1f
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height * height.value.coerceIn(0f, 1f)).roundToInt()) { placeable.placeRelative(0, 0) }
            },
    ) { content() }
}

@Composable
internal fun sectionEnter(): EnterTransition {
    val motion = MaterialTheme.motionScheme
    return remember(motion) { expandVertically(Motion.panel(IntSize.VisibilityThreshold), expandFrom = Alignment.Top) + fadeIn(motion.defaultEffectsSpec()) }
}

@Composable
internal fun sectionExit(): ExitTransition {
    val motion = MaterialTheme.motionScheme
    return remember(motion) {
        shrinkVertically(Motion.panel(IntSize.VisibilityThreshold), shrinkTowards = Alignment.Top) + fadeOut(motion.defaultEffectsSpec())
    }
}

@Stable
internal class Section(val fraction: SettleValue) {
    val moving get() = fraction.running
    val opening get() = fraction.target == 1f
    val open get() = opening && !moving && fraction.value == 1f
    val shown get() = fraction.running || fraction.value > 0f
    var laid = 0f
    var full = 0

    fun growth(seconds: Float): Float {
        val stepped = (fraction.value - laid) * full
        return if (stepped != 0f) stepped else fraction.velocity * seconds * full
    }

    fun settle(open: Boolean) = fraction.settle(if (open) 1f else 0f)
}

@Composable
internal fun WarmSection(open: Boolean, state: Section, warm: Boolean, content: @Composable () -> Unit) {
    var composing by remember { mutableStateOf(false) }
    var measured by remember { mutableStateOf(false) }
    val ahead = remember { TileMounts(TouchShareOfFrame) }
    DisposableEffect(Unit) { onDispose { measured = false } }
    LaunchedEffect(open) {
        if (open && !state.shown && ahead.fill()) awaitDrawn()
        if (open && !state.shown && !measured) {
            // The frame that composes and measures the content runs long; a transition started in it would skip that time
            composing = true
            awaitUntil(LaidOutWait) { measured }
            composing = false
        }
        state.settle(open)
    }
    if (!warm && !open && !composing && !state.shown) return
    LaunchedEffect(ahead) { ahead.run() }
    Box(
        Modifier
            .clipVertically(TileGap / 2)
            .graphicsLayer { alpha = state.fraction.value.coerceIn(0f, 1f).let { it * it } }
            .onGloballyPositioned { measured = true }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val fraction = state.fraction.value.coerceIn(0f, 1f)
                state.laid = fraction
                state.full = placeable.height
                val height = (placeable.height * fraction).roundToInt()
                layout(placeable.width, height) { placeable.placeRelative(0, 0) }
            },
    ) {
        val closing = remember(state) { { state.moving && !state.opening } }
        val room = LocalTileMountPage.current
        val mountsWithTheRoom = remember { state.shown }
        val touchedOnly = remember { TileMountPage(ahead, { true }) { true }.takeIf { !open } }
        val page = if (mountsWithTheRoom) room else touchedOnly
        CompositionLocalProvider(LocalTilesClosing provides closing, LocalTileMountPage provides page, content = content)
    }
}

private fun Modifier.clipVertically(sideSlack: Dp) = drawWithContent {
    val slack = sideSlack.toPx()
    clipRect(left = -slack, right = size.width + slack) { this@drawWithContent.drawContent() }
}

internal fun Modifier.bottomSpace(space: () -> Dp) = layout { measurable, constraints ->
    val extra = space().roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = -extra))
    layout(placeable.width, constraints.constrainHeight(placeable.height + extra)) { placeable.placeRelative(0, 0) }
}

internal fun Modifier.clearOfNotes(footprint: () -> Dp) = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val content = measurable.maxIntrinsicWidth(constraints.maxHeight)
    val shift = ((width + content) / 2 - (width - footprint().roundToPx())).coerceAtLeast(0)
    val inner = (width - 2 * shift).coerceAtLeast(0)
    val placeable = measurable.measure(constraints.copy(minWidth = inner, maxWidth = inner))
    layout(width, placeable.height) { placeable.placeRelative(0, 0) }
}

internal fun Modifier.centredUnlessNotes(footprint: () -> Dp) = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = 0))
    val centred = (width - placeable.width) / 2
    val x = if (centred + placeable.width > width - footprint().roundToPx()) 0 else centred
    layout(width, placeable.height) { placeable.placeRelative(x, 0) }
}

internal fun Modifier.onTouch(onChange: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val ended = withTimeoutOrNull(WARM_AFTER_STILL_MS) {
            var gone = false
            while (!gone) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id }
                gone = change == null || !change.pressed || (change.isConsumed && change.positionChanged()) ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            }
            true
        }
        if (ended == true) return@awaitEachGesture
        onChange(true)
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
        } while (event.changes.any { it.pressed && !(it.isConsumed && it.positionChanged()) })
        onChange(false)
    }
}
