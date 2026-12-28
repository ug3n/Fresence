package app.fresence.uikit.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.round

enum class FlightStage { AtOrigin, Opening, OnScreen, Closing }

// p is read at rest only: read in flight, it wakes every composition that asks for the stage on each frame.
inline fun flightStage(running: Boolean, target: Float, p: () -> Float): FlightStage = when {
    running -> if (target >= 0.5f) FlightStage.Opening else FlightStage.Closing
    p() > 0f -> FlightStage.OnScreen
    else -> FlightStage.AtOrigin
}

fun interface FlightOrigin {
    fun rect(): Rect?
}

@Stable
class Flight(
    scope: CoroutineScope,
    private val opens: SpringSpec<Float>,
    private val closes: SpringSpec<Float> = opens,
    initial: Float = 0f,
    pulls: SpringSpec<Float> = opens,
) {
    private val progress = Settle(initial, scope, opens)

    val pull: SettleOffset = Settle(Offset.Zero, scope, pulls.restingWithin(Offset(PULL_REST_PX, PULL_REST_PX)))

    private val faded = Settle(0f, scope, pulls)

    /** The pull that fades what is around it: the finger's, but a close keeps the one it was let go at, or the screen behind darkens again. */
    val pulledAway: Float get() = max(pull.value.getDistance(), faded.value)

    val p: Float get() = progress.value
    private val closing: Boolean get() = progress.target < 0.5f

    val stage: FlightStage
        get() = flightStage(progress.running || closing && pull.running, progress.target) { progress.value }

    /** [composesFirst]: the first frame composes what the flight shows, so the time that frame took is not played. */
    fun open(composesFirst: Boolean = false) {
        if (stage == FlightStage.AtOrigin) faded.follow(0f) else faded.settle(0f)
        progress.settle(1f, spec = opens, composesFirst = composesFirst)
        if (pull.running || pull.value != Offset.Zero) pull.settle(Offset.Zero)
    }

    fun close(velocity: Float = progress.velocity, pullSpeed: Offset = pull.velocity) {
        faded.follow(pulledAway)
        progress.settle(0f, velocity, spec = closes)
        if (pull.running || pull.value != Offset.Zero) pull.settle(Offset.Zero, pullSpeed)
    }

    fun follow(p: Float) {
        faded.follow(0f)
        progress.follow(p)
    }

    // A settle comes to rest inside a frame callback; resumed there unconfined, atRest writes state the same frame composes.
    suspend fun landed(atRest: () -> Unit = {}): SettleEnd = withContext(Dispatchers.Unconfined) {
        val end = progress.await().let { if (it.arrived && closing) pull.await() else it }
        if (end.arrived) atRest()
        end
    }

    fun end(origin: FlightOrigin, screen: Rect, window: Rect = screen): FlightEnd {
        val live = origin.rect()
        return when {
            live == null -> FlightEnd(edgeOf(screen, window), seen = 0f)
            live.inSight(window) -> FlightEnd(live, seen = 1f)
            else -> FlightEnd(screen.scaledAroundCentre(IN_PLACE_SCALE), seen = 0f)
        }
    }

    fun place(origin: FlightOrigin, screen: Rect, window: Rect = screen): Rect {
        val end = end(origin, screen, window).rect
        return lerp(end, screen, p).translate(pull.value).inWholePixelsOf(if (closing) end else screen)
    }
}

class FlightEnd(val rect: Rect, val seen: Float)

private const val PULL_REST_PX = 0.5f

private fun Rect.inWholePixelsOf(rest: Rect) = Rect(
    Offset(rest.left + round(left - rest.left), rest.top + round(top - rest.top)),
    Size(rest.width + round(width - rest.width), rest.height + round(height - rest.height)),
)

fun coverScale(content: Size, box: Size): Float = max(box.width / content.width, box.height / content.height)

fun Rect.inSight(window: Rect): Boolean {
    if (window.isEmpty) return true
    val seen = intersect(window)
    return seen.width.coerceAtLeast(0f) * seen.height.coerceAtLeast(0f) >= width * height * IN_SIGHT_SHARE
}

fun Rect.scaledAroundCentre(scale: Float) = Rect(center - Offset(width * scale / 2, height * scale / 2), size * scale)

private const val IN_SIGHT_SHARE = 0.5f
private const val IN_PLACE_SCALE = 0.85f
private const val EDGE_SCALE = 0.3f

private fun edgeOf(screen: Rect, window: Rect): Rect {
    val size = screen.size * EDGE_SCALE
    return Rect(Offset(window.center.x - size.width / 2, window.bottom), size)
}
