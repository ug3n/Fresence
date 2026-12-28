@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:lambda-param-in-effect")

package app.fresence.card.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ExperimentalComposeApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.monotonicFrameClock
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onVisibilityChanged
import app.fresence.uikit.rememberFed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.time.Duration

val LocalTileMotion = compositionLocalOf { true }

// A state rather than a value under LocalTileMotion: every grid re-provides LocalTileMotion, so flipping it would rerun the grids, not only the tiles that move.
val LocalTilesShown = staticCompositionLocalOf<State<Boolean>> { AlwaysShown }

private val AlwaysShown = object : State<Boolean> {
    override val value = true
}

@Composable
fun tileMotion(): Boolean {
    val allowed = LocalTileMotion.current
    val shown = LocalTilesShown.current
    return rememberFed(allowed, shown) { allowed && shown.value }
}

val LocalLivePaused = compositionLocalOf<() -> Boolean> { { false } }

val LocalTileValue = compositionLocalOf<() -> Float> { { 1f } }

val LocalEntering = staticCompositionLocalOf { false }

private const val MAX_STEP_MS = 100L
private const val STEP_AFTER_GAP_MS = 33L
private const val NANOS_PER_MS = 1_000_000L

@Stable
class LoopTime {
    internal val elapsed = mutableLongStateOf(0L)
    private var countedTo = Long.MIN_VALUE

    internal fun advance(since: Long, now: Long) {
        val from = maxOf(since, countedTo, now - MAX_STEP_MS)
        if (now <= from) return
        elapsed.longValue += now - from
        countedTo = now
    }
}

private class ShownTime(private val frames: MonotonicFrameClock) : MonotonicFrameClock {
    private var frame: Long? = null
    private var shown = 0L

    fun runsOn(other: MonotonicFrameClock): Boolean = frames === other

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = frames.withFrameNanos { now ->
        val step = (now - (frame ?: now)).coerceAtLeast(0L)
        shown += if (step > MAX_STEP_MS * NANOS_PER_MS) STEP_AFTER_GAP_MS * NANOS_PER_MS else step
        frame = now
        onFrame(shown)
    }
}

internal class ShownTimeKeeper {
    private var time: ShownTime? = null

    @OptIn(ExperimentalComposeApi::class)
    suspend fun <R> run(block: suspend CoroutineScope.() -> R): R {
        val frames = currentCoroutineContext().monotonicFrameClock
        val kept = frames as? ShownTime ?: time?.takeIf { it.runsOn(frames) } ?: ShownTime(frames).also { time = it }
        return withContext(kept, block)
    }
}

@Composable
@NonRestartableComposable
@Suppress("LambdaParameterInRestartableEffect")
internal fun ShownTimeEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) {
    val time = remember { ShownTimeKeeper() }
    LaunchedEffect(*keys) { time.run(block) }
}

@Stable
class LoopTimes {
    internal val sky = LoopTime()
    internal val scene = LoopTime()
}

val LocalLoopTimes = compositionLocalOf<LoopTimes?> { null }

internal const val ON_SCREEN_FRACTION = 0.5f

private const val MOTION_VISIBLE_FRACTION = 0.1f

internal class ScreenPresence(
    fraction: Float,
    dwell: Duration,
    private val shown: State<Boolean>,
    paused: () -> Boolean,
    seenAtStart: Boolean = false,
    clippedBelow: Float = fraction,
) {
    private var seen by mutableStateOf(seenAtStart)
    private var unclipped by mutableStateOf(true)

    private val onScreen by derivedStateOf { seen && unclipped && shown.value }

    val visible: Boolean get() = onScreen

    val tracker: Modifier = Modifier
        .onVisibilityChanged(minDurationMs = dwell.inWholeMilliseconds, minFractionVisible = fraction) { seen = it }
        .onPlacedAtRest(paused) { unclipped = it.visibleShare() >= clippedBelow }
}

private fun LayoutCoordinates.visibleShare(): Float {
    val area = size.width.toFloat() * size.height
    if (area == 0f) return 1f
    val bounds = boundsInRoot()
    return bounds.width * bounds.height / area
}

@Composable
internal fun rememberScreenPresence(
    fraction: Float = MOTION_VISIBLE_FRACTION,
    dwell: Duration = Duration.ZERO,
    seenAtStart: Boolean = false,
    clippedBelow: Float = fraction,
): ScreenPresence {
    val shown = LocalTilesShown.current
    val paused = LocalLivePaused.current
    return remember(fraction, dwell, shown, paused, clippedBelow) { ScreenPresence(fraction, dwell, shown, paused, seenAtStart, clippedBelow) }
}
