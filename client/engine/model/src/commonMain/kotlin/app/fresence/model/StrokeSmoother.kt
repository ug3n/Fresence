package app.fresence.model

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val TOUCH_LAG_MS = 10f
const val MOUSE_LAG_MS = 15f

private const val TAIL_LAGS = 4f
private const val MIN_TAIL = 24f
private const val EVEN_SPAN = 12f
private const val EVEN_REACH = 3f
private const val EVEN_LEAST = 1f

class StrokeSmoother(private val lagMs: Float) {
    private val xs = mutableListOf<Float>()
    private val ys = mutableListOf<Float>()
    private var rawX = 0f
    private var rawY = 0f
    private var rawAt = 0L

    val line: List<GridPoint>
        get() {
            val points = ArrayList<GridPoint>(xs.size)
            for (i in xs.indices) {
                val point = GridPoint(xs[i].roundToInt().coerceIn(StrokeGrid), ys[i].roundToInt().coerceIn(StrokeGrid))
                if (point != points.lastOrNull()) points += point
            }
            return points
        }

    fun add(x: Float, y: Float, atMs: Long) {
        val follow = 1 - exp(-(atMs - rawAt).coerceAtLeast(0) / lagMs)
        rawX = x
        rawY = y
        rawAt = atMs
        if (xs.isEmpty()) append(x, y) else append(xs.last() + (x - xs.last()) * follow, ys.last() + (y - ys.last()) * follow)
    }

    fun finish(): List<GridPoint> {
        if (xs.isEmpty()) return line
        catchUp()
        evenOut()
        return line
    }

    // The lag left at pen-up is spread over the tail, so the line reaches the pointer without a corner.
    private fun catchUp() {
        val dx = rawX - xs.last()
        val dy = rawY - ys.last()
        val tail = min(along().last(), max(TAIL_LAGS * hypot(dx, dy), MIN_TAIL))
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
    }

    private fun evenOut() {
        val along = along()
        val fromX = xs.toList()
        val fromY = ys.toList()
        for (i in 1 until xs.lastIndex) {
            val span = min(EVEN_SPAN, min(along[i], along.last() - along[i]) / 2)
            if (span < EVEN_LEAST) continue
            var x = 0f
            var y = 0f
            var total = 0f
            for (j in within(along, i, span * EVEN_REACH)) {
                val away = (along[j] - along[i]) / span
                val length = along[min(j + 1, along.lastIndex)] - along[max(j - 1, 0)]
                val weight = length * exp(-away * away / 2)
                x += fromX[j] * weight
                y += fromY[j] * weight
                total += weight
            }
            xs[i] = x / total
            ys[i] = y / total
        }
    }

    private fun within(along: FloatArray, i: Int, reach: Float): IntRange {
        var first = i
        var last = i
        while (first > 0 && along[i] - along[first - 1] <= reach) first--
        while (last < along.lastIndex && along[last + 1] - along[i] <= reach) last++
        return first..last
    }

    private fun along(): FloatArray {
        val along = FloatArray(xs.size)
        for (i in 1..xs.lastIndex) along[i] = along[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        return along
    }

    private fun append(x: Float, y: Float) {
        xs += x
        ys += y
    }
}
