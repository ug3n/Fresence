package app.fresence.model

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val TOUCH_SMOOTHING = 0.5f
const val MOUSE_SMOOTHING = 0.65f

private const val MIN_FOLLOW = 0.15f
private const val FOLLOW_RANGE = 0.85f
private const val TAIL_LAGS = 4f
private const val MIN_TAIL = 24f

class StrokeSmoother(smoothing: Float) {
    private val follow = MIN_FOLLOW + (1 - smoothing.coerceIn(0f, 1f)) * FOLLOW_RANGE
    private val xs = mutableListOf<Float>()
    private val ys = mutableListOf<Float>()
    private var rawX = 0f
    private var rawY = 0f

    val line: List<GridPoint>
        get() {
            val points = ArrayList<GridPoint>(xs.size)
            for (i in xs.indices) {
                val point = GridPoint(xs[i].roundToInt().coerceIn(StrokeGrid), ys[i].roundToInt().coerceIn(StrokeGrid))
                if (point != points.lastOrNull()) points += point
            }
            return points
        }

    fun add(x: Float, y: Float): List<GridPoint> {
        rawX = x
        rawY = y
        if (xs.isEmpty()) {
            append(x, y)
        } else {
            append(xs.last() + (x - xs.last()) * follow, ys.last() + (y - ys.last()) * follow)
        }
        return line
    }

    // The lag left at pen-up is spread over the tail, so the line reaches the pointer without a corner.
    fun finish(): List<GridPoint> {
        if (xs.isEmpty()) return line
        val dx = rawX - xs.last()
        val dy = rawY - ys.last()
        val tail = min(length(), max(TAIL_LAGS * hypot(dx, dy), MIN_TAIL))
        var behind = 0f
        var i = xs.lastIndex
        while (i > 0 && behind < tail) {
            val step = hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            val near = 1 - behind / tail
            val weight = near * near * (3 - 2 * near)
            xs[i] += dx * weight
            ys[i] += dy * weight
            behind += step
            i--
        }
        if (xs.size == 1) append(rawX, rawY)
        xs[xs.lastIndex] = rawX
        ys[ys.lastIndex] = rawY
        return line
    }

    private fun length(): Float {
        var total = 0f
        for (i in 1..xs.lastIndex) total += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        return total
    }

    private fun append(x: Float, y: Float) {
        xs += x
        ys += y
    }
}
