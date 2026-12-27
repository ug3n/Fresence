package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import app.fresence.card.motion.LocalEntering
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.ShownTimeKeeper
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun <T> Exchange(
    value: T,
    key: (T) -> Any?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopStart,
    slow: Boolean = false,
    container: Color = Color.Unspecified,
    arrived: () -> Boolean = AlwaysArrived,
    content: @Composable (T) -> Unit,
) {
    val slots = LocalRuleSlots.current
    val motion = rememberTileMoves(arrived)
    val offered = Held(value, slots, key(value))
    val state = remember { ExchangeState(offered) }
    val latest = rememberUpdatedState(offered)
    val scope = rememberCoroutineScope()
    val around = LocalArrivals.current
    val inside = remember(around) { Arrivals(around) }
    val runAround = rememberUpdatedState(around)
    val runSlow = rememberUpdatedState(slow)
    ShownTimeEffect(state) { state.run({ latest.value }, motion::moves, { runSlow.value }, { runAround.value }) }
    val drawn = if ((state.moving == true || motion.composedMoves()) && state.drawn.key != offered.key) state.kept else offered
    SideEffect { state.keep(offered) }
    Box(
        modifier.layout { measurable, constraints -> state.resize.measure(this, measurable, constraints, alignment, state.moving ?: motion.moves(), scope) }
            .drawBehind { if (container.isSpecified) drawRect(container, alpha = 1f - state.alpha.value * state.reveal(around)) }
            .graphicsLayer { alpha = state.alpha.value * state.reveal(around) },
        contentAlignment = alignment,
        propagateMinConstraints = true,
    ) {
        key(drawn.key) { CompositionLocalProvider(LocalArrivals provides inside, LocalRuleSlots provides drawn.slots) { content(drawn.value) } }
    }
}

@Stable
internal class Arrivals(private val around: Arrivals?) {
    private val movers = mutableStateListOf<() -> Float>()

    fun progress(): Float = minOf(movers.minOfOrNull { it() } ?: 1f, around?.progress() ?: 1f)

    @Composable
    @NonRestartableComposable
    fun Mover(progress: () -> Float) {
        val latest = rememberUpdatedState(progress)
        DisposableEffect(this) {
            val mover = { latest.value() }
            movers.add(mover)
            onDispose { movers.remove(mover) }
        }
    }
}

internal val LocalArrivals = staticCompositionLocalOf<Arrivals?> { null }

@Composable
@NonRestartableComposable
private fun ArrivalOf(progress: () -> Float) {
    LocalArrivals.current?.Mover(progress)
}

@Composable
@NonRestartableComposable
private fun Arriving(current: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalArrivals provides LocalArrivals.current.takeIf { current }, content)
}

@Composable
fun <T> Strip(value: T, key: (T) -> Any?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) =
    StripOf(rememberStrip(value, key), value, key, modifier, content)

@Composable
internal fun <T> rememberStrip(value: T, key: (T) -> Any?): StripState<T> {
    val motion = rememberTileMoves()
    val strip = remember { StripState(value, key(value)) }
    val latest = rememberUpdatedState(value)
    val keyOf = rememberUpdatedState(key)
    ShownTimeEffect(strip) { strip.run({ latest.value }, { keyOf.value(it) }, motion::moves) }
    return strip
}

@Composable
@NonRestartableComposable
internal fun <T> StripOf(strip: StripState<T>, value: T, key: (T) -> Any?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val motion = rememberTileMoves()
    val latest = rememberUpdatedState(value)
    ArrivalOf { strip.progress() }
    val cells = if (strip.busy() ||
        motion.composedMoves()
    ) {
        strip.cells.toList()
    } else {
        listOf(StripCell(strip.offset.targetValue.roundToInt(), key(value), value))
    }
    Layout(
        content = {
            cells.forEach { cell ->
                val fresh = cell.key == key(latest.value)
                if (fresh) SideEffect { cell.value = latest.value }
                key(cell.key) {
                    Box(propagateMinConstraints = true) {
                        Arriving(cells.size == 1 || cell === strip.target) { content(if (fresh) latest.value else cell.value) }
                    }
                }
            }
        },
        modifier = modifier.clipToBounds(),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        val width = constraints.constrainWidth(placeables.maxOfOrNull { it.width } ?: 0)
        val height = constraints.constrainHeight(placeables.maxOfOrNull { it.height } ?: 0)
        layout(width, height) {
            val at = if (cells.size == 1) cells.single().n.toFloat() else strip.offset.value
            placeables.forEachIndexed { i, placeable ->
                val x = ((cells[i].n - at) * width).roundToInt()
                if (abs(x) < width) placeable.place(x, 0)
            }
        }
    }
}

@Composable
fun <T> heldValue(value: T, key: (T) -> Any? = { it }): T {
    val motion = rememberTileMoves()
    val latest = rememberUpdatedState(value)
    val keyOf = rememberUpdatedState(key)
    var shown by remember { mutableStateOf(value) }
    var holding by remember { mutableStateOf(false) }
    ShownTimeEffect(Unit) { held({ latest.value }, { keyOf.value(it) }, motion::moves) { holding = it }.collect { shown = it.value } }
    return if (!(holding || motion.composedMoves()) || key(shown) == key(value)) value else shown
}

enum class LayerLook { Fade, Unveil }

@Stable
class LayerScope internal constructor(val presence: () -> Float)

@Composable
fun <T> Layers(
    value: T,
    key: (T) -> Any?,
    modifier: Modifier = Modifier,
    look: LayerLook = LayerLook.Fade,
    covers: (T) -> Boolean = { true },
    content: @Composable LayerScope.(T) -> Unit,
) {
    val motion = rememberTileMoves()
    val layers = remember { LayersState(value, key(value)) }
    val latest = rememberUpdatedState(value)
    val keyOf = rememberUpdatedState(key)
    val coversOf = rememberUpdatedState(covers)
    val lookOf = rememberUpdatedState(look)
    ShownTimeEffect(layers) { layers.run({ latest.value }, { keyOf.value(it) }, { coversOf.value(it) }, { lookOf.value }, motion::moves) }
    ArrivalOf { layers.progress() }
    val shown = if (layers.busy() || motion.composedMoves()) layers.layers.toList() else listOf(FadeLayer(key(value), value, 1f))
    Box(modifier, propagateMinConstraints = true) {
        shown.forEach { layer ->
            val fresh = layer.key == key(latest.value)
            if (fresh) SideEffect { layer.value = latest.value }
            key(layer.key) {
                Box(Modifier.revealed(look, layer), propagateMinConstraints = true) {
                    Arriving(shown.size == 1 || layer.key == layers.target) {
                        val scope = remember { LayerScope { if (layer.key == layers.target) 1f else (1f - layers.progress() / LEAVE_BY).coerceIn(0f, 1f) } }
                        CompositionLocalProvider(LocalEntering provides layer.entering) { scope.content(if (fresh) latest.value else layer.value) }
                    }
                }
            }
        }
    }
}

private class DissolveFace<T>(var value: T, arrived: Float) {
    val arrived = Animatable(arrived)
    var next by mutableStateOf<DissolveFace<T>?>(null)
    val share get() = next?.let { 1f - it.arrived.value } ?: arrived.value
}

@Composable
@NonRestartableComposable
internal fun <T> Dissolve(value: T, look: (T) -> Any, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val motion = rememberTileMoves()
    val latest by rememberUpdatedState(value)
    val lookOf by rememberUpdatedState(look)
    val faces = remember { mutableStateListOf(DissolveFace(value, arrived = 1f)) }
    ShownTimeEffect(Unit) {
        snapshotFlow { latest }.collect { next ->
            if (next == faces.last().value || lookOf(next) == lookOf(faces.last().value)) return@collect
            val face = DissolveFace(next, arrived = 0f)
            faces.last().next = face
            faces.add(face)
            if (motion.moves()) face.arrived.animateTo(1f, Motion.tileFaceIn) else face.arrived.snapTo(1f)
            faces.removeRange(0, faces.lastIndex)
        }
    }
    val together = Modifier.graphicsLayer { if (faces.size > 1) compositingStrategy = CompositingStrategy.Offscreen }
    Box(modifier.then(together)) {
        faces.forEach { face ->
            val fresh = face.value == value || look(face.value) == look(value)
            if (fresh) SideEffect { face.value = value }
            key(face) {
                Box(Modifier.fillMaxSize().addedAt { face.share }) { content(if (fresh) value else face.value) }
            }
        }
    }
}

private fun Modifier.addedAt(share: () -> Float): Modifier = drawWithContent {
    val at = share()
    if (at >= 1f) {
        drawContent()
        return@drawWithContent
    }
    drawIntoCanvas { canvas ->
        val paint = Paint().apply {
            alpha = at
            blendMode = BlendMode.Plus
        }
        canvas.saveLayer(size.toRect(), paint)
        drawContent()
        canvas.restore()
    }
}

@Stable
internal class TileMoves(var allowed: Boolean, var shown: State<Boolean>, var arrived: () -> Boolean) {
    fun moves(): Boolean = allowed && shown.value && arrived()

    fun composedMoves(): Boolean = Snapshot.withoutReadObservation { moves() }
}

private val AlwaysArrived = { true }

@Composable
internal fun rememberTileMoves(arrived: () -> Boolean = AlwaysArrived): TileMoves {
    val allowed = LocalTileMotion.current
    val shown = LocalTilesShown.current
    return remember { TileMoves(allowed, shown, arrived) }.also {
        it.allowed = allowed
        it.shown = shown
        it.arrived = arrived
    }
}

private class Held<T>(val value: T, val slots: RuleSlots?, val key: Any?)

private class ExchangeState<T>(first: Held<T>) {
    var drawn by mutableStateOf(first)
        private set
    var kept = first
        private set
    val alpha = Animatable(1f)
    val resize = Resize()
    private var target by mutableStateOf(Change(first, false))
    private var holding by mutableStateOf(false)
    private var exchanging by mutableStateOf(false)
    val moving: Boolean? get() = if (holding || exchanging || (target.moves && target.value.key != drawn.key)) true else null
    private var entering by mutableStateOf(false)
    private var revealedOfDrawn = 0f

    fun reveal(around: Arrivals?): Float {
        if (!entering || around == null) return 1f
        revealedOfDrawn = maxOf(revealedOfDrawn, ((around.progress() - REVEAL_FROM) / (REVEAL_TO - REVEAL_FROM)).coerceIn(0f, 1f))
        return revealedOfDrawn
    }

    suspend fun run(latest: () -> Held<T>, moves: () -> Boolean, slow: () -> Boolean, around: () -> Arrivals?): Unit = coroutineScope {
        launch { held(latest, { it.key }, moves) { holding = it }.collect { target = it } }
        fun next() = latest().takeIf { it.key == target.value.key } ?: target.value
        fun changed() = target.value.key != drawn.key
        while (true) {
            snapshotFlow { changed() }.first { it }
            if (!target.moves) {
                swap(next())
                entering = false
                exchanging = false
                alpha.snapTo(1f)
                continue
            }
            exchanging = true
            val back = until({ !changed() }) { alpha.animateTo(0f, Motion.exchangeOut(alpha.value, slow())) }
            if (!back) {
                do {
                    snapshotFlow { next().slots?.settled != false }.first { it }
                    if (changed()) swap(next())
                    entering = true
                    snapshotFlow { resize.done() || changed() }.first { it }
                } while (changed())
            }
            val interrupted = until({ changed() }) {
                alpha.animateTo(1f, Motion.exchangeIn(slow()))
                snapshotFlow { (around()?.progress() ?: 1f) >= REVEAL_TO }.first { it }
            }
            if (!interrupted) {
                entering = false
                exchanging = false
            }
        }
    }

    fun keep(offered: Held<T>) {
        if (offered.key == drawn.key) kept = offered
    }

    private fun swap(next: Held<T>) {
        resize.expected++
        drawn = next
        kept = next
        revealedOfDrawn = 0f
    }
}

private class Resize {
    private var size: Animatable<IntSize, AnimationVector2D>? = null
    private val time = ShownTimeKeeper()
    private var target = IntSize.Zero
    private var seen = 0
    private var runs = 0
    var expected = 0
    private var measured by mutableIntStateOf(0)
    private var resizing by mutableStateOf(false)

    fun done(): Boolean = measured == expected && !resizing

    fun measure(
        scope: MeasureScope,
        measurable: Measurable,
        constraints: Constraints,
        alignment: Alignment,
        animate: Boolean,
        launcher: CoroutineScope,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        val own = IntSize(placeable.width, placeable.height)
        val animatable = size ?: Animatable(own, IntSize.VectorConverter, IntSize.VisibilityThreshold).also {
            size = it
            target = own
        }
        if (own != target) {
            // A size change from inside the content without a swap of its own follows at once: a nested Exchange already glides it, and gliding again lags behind that glide.
            val glide = animate && (seen != expected || resizing)
            target = own
            val run = ++runs
            resizing = glide
            launcher.launch {
                try {
                    if (glide) time.run { animatable.animateTo(own, Motion.tileResize) } else animatable.snapTo(own)
                } finally {
                    if (run == runs) resizing = false
                }
            }
        }
        if (seen != expected) {
            seen = expected
            measured = expected
        }
        val shown = if (animate && resizing) animatable.value else own
        val width = constraints.constrainWidth(shown.width)
        val height = constraints.constrainHeight(shown.height)
        val at = alignment.align(own, IntSize(width, height), scope.layoutDirection)
        return scope.layout(width, height) { placeable.place(at) }
    }
}

internal class StripCell<T>(val n: Int, val key: Any?, var value: T)

@Stable
internal class StripState<T>(first: T, firstKey: Any?) {
    val cells = mutableStateListOf(StripCell(0, firstKey, first))
    val offset = Animatable(0f)
    var target by mutableStateOf(cells.single())
        private set
    private var holding by mutableStateOf(false)

    fun busy(): Boolean = holding || offset.isRunning

    fun progress(): Float = (1f - abs(offset.value - target.n)).coerceIn(0f, 1f)

    suspend fun run(latest: () -> T, key: (T) -> Any?, moves: () -> Boolean) {
        held(latest, key, moves) { holding = it }.collectLatest { change ->
            val value = change.value
            val next = key(value)
            if (!change.moves) {
                val cell = StripCell(cells.last().n + 1, next, value)
                offset.snapTo(cell.n.toFloat())
                cells.clear()
                cells.add(cell)
                target = cell
                return@collectLatest
            }
            val at = offset.value
            cells.removeAll { abs(it.n - at) >= 1f }
            val cell = cells.lastOrNull { it.key == next } ?: StripCell(cells.last().n + 1, next, value).also { cells.add(it) }
            target = cell
            offset.animateTo(cell.n.toFloat(), Motion.tileStrip)
            cells.retainAll { it === cell }
        }
    }
}

private class FadeLayer<T>(val key: Any?, var value: T, shown: Float, val entering: Boolean = false) {
    val shown = Animatable(shown)
    val left = Animatable(1f)
}

private class LayersState<T>(first: T, firstKey: Any?) {
    val layers = mutableStateListOf(FadeLayer(firstKey, first, 1f))
    var target by mutableStateOf(firstKey)
        private set
    private var holding by mutableStateOf(false)

    fun busy(): Boolean = holding || layers.size > 1

    fun progress(): Float {
        val at = layers.indexOfLast { it.key == target }
        if (at < 0) return 0f
        return minOf(layers[at].shown.value, 1f - (layers.drop(at + 1).maxOfOrNull { it.shown.value } ?: 0f))
    }

    suspend fun run(latest: () -> T, key: (T) -> Any?, covers: (T) -> Boolean, look: () -> LayerLook, moves: () -> Boolean) {
        held(latest, key, moves) { holding = it }.collectLatest { change ->
            val value = change.value
            val next = key(value)
            if (next == target) return@collectLatest
            target = next
            if (!change.moves) {
                layers.clear()
                layers.add(FadeLayer(next, value, 1f))
                return@collectLatest
            }
            val spec = if (look() == LayerLook.Unveil) Motion.vinylSwap() else Motion.tileFaceIn
            val back = layers.firstOrNull { it.key == next }
            val layer = when {
                back != null -> back
                covers(value) -> FadeLayer(next, value, 0f, entering = true).also { layers.add(it) }
                else -> FadeLayer(next, value, 1f, entering = true).also { layers.add(0, it) }
            }
            val over = layers.drop(layers.indexOf(layer) + 1)
            coroutineScope {
                launch { layer.shown.animateTo(1f, spec) }
                launch { layer.left.animateTo(1f, spec) }
                over.forEach { launch { it.shown.animateTo(0f, spec) } }
            }
            coroutineScope { layers.take(layers.indexOf(layer)).forEach { launch { it.left.animateTo(0f, spec) } } }
            layers.retainAll { it === layer }
        }
    }
}

private fun Modifier.revealed(look: LayerLook, layer: FadeLayer<*>): Modifier = graphicsLayer {
    val at = layer.shown.value
    alpha = layer.left.value
    when (look) {
        LayerLook.Fade -> alpha *= at
        LayerLook.Unveil -> {
            clip = at < 1f
            shape = UnveilCircle(at)
        }
    }
}

private const val LEAVE_BY = 0.3f
private const val REVEAL_FROM = 0.5f
private const val REVEAL_TO = 0.9f
private const val UNVEIL_X = 0.9f
private const val UNVEIL_Y = 0.85f

private class UnveilCircle(private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val center = Offset(size.width * UNVEIL_X, size.height * UNVEIL_Y)
        return Outline.Generic(Path().apply { addOval(Rect(center, hypot(size.width, size.height) * progress)) })
    }
}

private class Change<T>(val value: T, val moves: Boolean)

private fun <T> held(latest: () -> T, key: (T) -> Any?, moves: () -> Boolean, holding: (Boolean) -> Unit): Flow<Change<T>> {
    var shown = key(Snapshot.withoutReadObservation(latest))
    return snapshotFlow { key(latest()) }.transformLatest { next ->
        val moving = next != shown && moves()
        holding(moving)
        if (moving) awaitFrame(withFrameMillis { it } + Motion.ChangeHoldMs)
        val value = latest()
        if (key(value) == next && next != shown) {
            shown = next
            emit(Change(value, moving))
        }
        holding(false)
    }
}

private suspend fun until(stop: () -> Boolean, block: suspend () -> Unit): Boolean = stoppedBy({ snapshotFlow(stop).first { it } }, block)

private suspend fun stoppedBy(stop: suspend () -> Unit, block: suspend () -> Unit): Boolean = coroutineScope {
    val work = async { block() }
    val stopped = async { stop() }
    select {
        work.onAwait { false }
        stopped.onAwait { true }
    }.also {
        work.cancel()
        stopped.cancel()
    }
}
