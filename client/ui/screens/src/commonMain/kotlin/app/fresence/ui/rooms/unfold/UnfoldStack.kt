package app.fresence.ui.rooms.unfold

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.unfold.CardMediaPanel
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.media.unfold.holdsCardMedia
import app.fresence.uikit.theme.cardSurface
import kotlin.math.roundToInt

@Stable
class Unfolding internal constructor(internal val shape: Shape, internal val footPadding: Dp) {
    internal val place = CardMediaPlace()
    internal var takesMedia by mutableStateOf(false)
    internal var list by mutableStateOf<ListLifting?>(null)
    internal val offered: CardMediaPlace? get() = place.takeIf { takesMedia }

    internal val raised: Boolean get() = place.viewer?.phase?.fullScreen == true
    internal val layer: Float get() = if (raised) 1f + (list?.raisedBelow(this) ?: 0) else 0f
    internal val open: Boolean get() = place.viewer?.phase?.showing == true
    internal val footShown: Float get() = (1f - FOOT_FADE_RATE * place.p).coerceIn(0f, 1f)
    internal val footGone: Boolean by derivedStateOf { footShown == 0f }

    private var extra by mutableIntStateOf(0)
    private var foot by mutableIntStateOf(0)
    private var footer: LayoutCoordinates? = null
    internal var stack: LayoutCoordinates? = null
        private set
    internal val top: Float? get() = stack?.takeIf { it.isAttached }?.positionInRoot()?.y
    internal var stands = 0
        private set

    internal fun stackPlaced(at: LayoutCoordinates) {
        stack = at
    }

    internal fun footPlaced(at: LayoutCoordinates) {
        footer = at
        stack?.takeIf { it.isAttached }?.let { foot = it.localPositionOf(at, Offset.Zero).y.roundToInt() }
    }

    internal fun footIn(closed: Int, bottomPadding: Int): Int = (if (footer?.isAttached == true) foot else closed - bottomPadding).also { stands = it }

    internal fun grow(closed: Int, opened: Int): Int {
        extra = ((opened - closed).coerceAtLeast(0) * place.p.coerceAtLeast(0f)).roundToInt()
        return closed + extra
    }

    internal fun closed(size: IntSize) = IntSize(size.width, closed(size.height))

    internal fun closed(height: Int): Int = height - extra
}

internal fun Modifier.raisedBy(unfolding: Unfolding): Modifier = layered { unfolding.layer }

@Composable
internal fun rememberUnfolding(takesMedia: Boolean, shape: Shape, footPadding: Dp, list: ListLifting? = null): Unfolding {
    val unfolding = remember(shape, footPadding) { Unfolding(shape, footPadding) }.also {
        it.takesMedia = takesMedia
        it.list = list
    }
    if (takesMedia && list != null) LiftsList(unfolding, list)
    return unfolding
}

@Composable
private fun LiftsList(unfolding: Unfolding, list: ListLifting) {
    DisposableEffect(list, unfolding) {
        list.add(unfolding)
        onDispose { list.remove(unfolding) }
    }
    val viewer = unfolding.place.viewer?.takeIf { it.phase.fullScreen } ?: return
    val window = list.viewport().size
    val density = LocalDensity.current
    LaunchedEffect(list, viewer, window) { list.count(unfolding, density) }
}

@Composable
internal inline fun UnfoldingSurface(
    unfolding: Unfolding,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.cardSurface,
    crossinline card: @Composable () -> Unit,
) {
    Surface(modifier, shape = unfolding.shape, color = color) { UnfoldStack(unfolding, card) }
}

@Composable
internal inline fun UnfoldStack(unfolding: Unfolding, card: @Composable () -> Unit) {
    Layout(
        {
            card()
            unfolding.offered?.let { CardMediaPanel(it) }
        },
        Modifier.onPlaced(unfolding::stackPlaced),
    ) { measurables, constraints ->
        val closed = measurables.first().measure(constraints)
        val panel = measurables.getOrNull(1)?.measure(Constraints.fixedWidth(closed.width))
        val foot = unfolding.footIn(closed.height, unfolding.footPadding.roundToPx())
        layout(closed.width, unfolding.grow(closed.height, foot + (panel?.height ?: 0))) {
            closed.place(0, 0)
            panel?.place(0, foot)
        }
    }
}

internal fun Modifier.unfolds(unfolding: Unfolding): Modifier = this
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, unfolding.closed(placeable.height)) { placeable.place(0, 0) }
    }
    .graphicsLayer {
        shape = unfolding.shape
        shadowElevation = UnfoldedElevation.toPx() * unfolding.place.p.coerceAtLeast(0f)
    }
    .holdsCardMedia(unfolding.place)

internal fun Modifier.footOf(unfolding: Unfolding): Modifier = this
    .onGloballyPositioned(unfolding::footPlaced)
    .graphicsLayer { alpha = unfolding.footShown }

private const val FOOT_FADE_RATE = 4f
private val UnfoldedElevation = 24.dp
