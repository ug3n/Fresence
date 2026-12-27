package app.fresence.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val MIN_SHAPE = 60.0
private const val MIN_SIDE = 40.0
private const val SAMPLES = 96
private const val HOLD_TREMBLE = 24.0

private const val LINE_MAX_DEVIATION = 0.05
private const val LINE_MEAN_DEVIATION = 0.025
private const val LINE_SLACK = 10.0

private const val CLOSING_GAP = 0.22
private const val OVERSHOOT_FROM = 0.7
private const val MIN_TURN = 5 * PI / 3
private const val MAX_TURN = 7 * PI / 3
private const val MAX_BACKTURN = PI / 3
private const val MAX_WANDER = 1.25
private const val MEAN_MISFIT = 0.05
private const val MAX_MISFIT = 0.2

private const val ANGLES = 90
private const val AXIS_SNAP_DEGREES = 7
private const val RULED_STEP = PI / 4
private const val CIRCLE_RATIO = 0.85
private const val ELLIPSE_STEP = 16.0
private const val ELLIPSE_MIN_POINTS = 24
private const val ELLIPSE_MAX_POINTS = 48
private const val CORNER_REACH = 10.0
private const val CORNER_INSET = 3.0

private data class Vec(val x: Double, val y: Double) {
    operator fun plus(other: Vec) = Vec(x + other.x, y + other.y)
    operator fun minus(other: Vec) = Vec(x - other.x, y - other.y)
    operator fun times(k: Double) = Vec(x * k, y * k)
    val length: Double get() = hypot(x, y)
    fun turned(angle: Double) = Vec(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle))
}

private class Box(val center: Vec, val halfWidth: Double, val halfHeight: Double) {
    val scale: Double get() = sqrt(halfWidth * halfHeight)
}

private class Fit(val angle: Double, val box: Box, val round: Boolean, val mean: Double, val worst: Double) {
    val misfit: Double get() = mean / box.scale
    val accepted: Boolean
        get() = min(box.halfWidth, box.halfHeight) * 2 >= MIN_SIDE && misfit <= MEAN_MISFIT && worst <= MAX_MISFIT * box.scale
}

fun snapShape(points: List<GridPoint>): List<GridPoint>? {
    val path = points.map { Vec(it.x.toDouble(), it.y.toDouble()) }
    if (path.size < 2 || extent(path) < MIN_SHAPE) return null
    val samples = resample(withoutHold(path))
    return lineOf(samples) ?: closedShapeOf(samples)
}

fun ruledLine(from: GridPoint, to: GridPoint): List<GridPoint> {
    val start = Vec(from.x.toDouble(), from.y.toDouble())
    val chord = Vec(to.x.toDouble(), to.y.toDouble()) - start
    if (chord.length == 0.0) return listOf(from)
    val angle = atan2(chord.y, chord.x)
    val nearest = (angle / RULED_STEP).roundToInt() * RULED_STEP
    if (abs(angle - nearest) > AXIS_SNAP_DEGREES * PI / 180) return listOf(from, to)
    val axis = Vec(cos(nearest), sin(nearest))
    return gridOf(listOf(start, start + axis * (chord.x * axis.x + chord.y * axis.y)))
}

// A finger held still keeps adding points in one spot, which would take most of the samples.
private fun withoutHold(path: List<Vec>): List<Vec> = path.dropLastWhile { (it - path.last()).length <= HOLD_TREMBLE } + path.last()

private fun extent(points: List<Vec>): Double = hypot(points.maxOf { it.x } - points.minOf { it.x }, points.maxOf { it.y } - points.minOf { it.y })

private fun pathLength(points: List<Vec>): Double = points.zipWithNext { a, b -> (b - a).length }.sum()

private fun resample(points: List<Vec>): List<Vec> {
    val step = pathLength(points) / (SAMPLES - 1)
    val out = ArrayList<Vec>(SAMPLES)
    out += points.first()
    var walked = 0.0
    for ((a, b) in points.zipWithNext()) {
        val segment = (b - a).length
        while (out.size < SAMPLES - 1 && step * out.size <= walked + segment && segment > 0) {
            out += a + (b - a) * ((step * out.size - walked) / segment)
        }
        walked += segment
    }
    out += points.last()
    return out
}

private fun lineOf(samples: List<Vec>): List<GridPoint>? {
    val chord = samples.last() - samples.first()
    val length = chord.length
    if (length < MIN_SHAPE) return null
    val axis = chord * (1 / length)
    var reached = 0.0
    var back = 0.0
    var worst = 0.0
    var sum = 0.0
    for (sample in samples) {
        val from = sample - samples.first()
        val along = from.x * axis.x + from.y * axis.y
        val off = abs(from.x * axis.y - from.y * axis.x)
        reached = max(reached, along)
        back = max(back, reached - along)
        worst = max(worst, off)
        sum += off
    }
    val limit = max(LINE_MAX_DEVIATION * length, LINE_SLACK)
    val straight = worst <= limit && back <= limit && sum / samples.size <= max(LINE_MEAN_DEVIATION * length, LINE_SLACK / 2)
    return if (straight) gridOf(listOf(samples.first(), samples.last())) else null
}

private fun closedShapeOf(samples: List<Vec>): List<GridPoint>? {
    val loop = closedLoop(samples) ?: return null
    if (!goesRoundOnce(loop)) return null
    val fit = bestFit(loop) ?: return null
    val outline = if (fit.round) ellipseOf(fit) else rectangleOf(fit)
    val wanders = pathLength(loop) > MAX_WANDER * pathLength(outline)
    return if (fit.accepted && !wanders) gridOf(outline) else null
}

// Cuts what was drawn past the start and closes the gap left before it.
private fun closedLoop(samples: List<Vec>): List<Vec>? {
    val start = samples.first()
    val from = (samples.size * OVERSHOOT_FROM).toInt()
    val end = (from..samples.lastIndex).minBy { (samples[it] - start).length }
    val drawn = samples.subList(0, end + 1)
    if ((drawn.last() - start).length > CLOSING_GAP * extent(drawn)) return null
    return resample(drawn + start)
}

private fun goesRoundOnce(loop: List<Vec>): Boolean {
    val center = Vec((loop.minOf { it.x } + loop.maxOf { it.x }) / 2, (loop.minOf { it.y } + loop.maxOf { it.y }) / 2)
    val steps = loop.zipWithNext { a, b ->
        val u = a - center
        val v = b - center
        atan2(u.x * v.y - u.y * v.x, u.x * v.x + u.y * v.y)
    }
    val turn = steps.sum()
    val backwards = steps.filter { it * turn < 0 }.sumOf { abs(it) }
    return abs(turn) in MIN_TURN..MAX_TURN && backwards <= MAX_BACKTURN
}

private fun bestFit(loop: List<Vec>): Fit? {
    var best: Fit? = null
    for (degrees in 0 until ANGLES) {
        val angle = degrees * PI / 180
        val turned = loop.map { it.turned(-angle) }
        val box = boxOf(turned)
        for (fit in listOfNotNull(rectangleFit(angle, turned, box), ellipseFit(angle, turned, box))) {
            if (best == null || fit.misfit < best.misfit) best = fit
        }
    }
    return best
}

private fun boxOf(points: List<Vec>): Box {
    val left = points.minOf { it.x }
    val right = points.maxOf { it.x }
    val top = points.minOf { it.y }
    val bottom = points.maxOf { it.y }
    return Box(Vec((left + right) / 2, (top + bottom) / 2), (right - left) / 2, (bottom - top) / 2)
}

// The bounding box sits on the outermost jitter, so each side moves to the average of the points nearest to it.
private fun settled(points: List<Vec>, box: Box): Box {
    val sums = DoubleArray(4)
    val counts = IntArray(4)
    for (point in points) {
        val p = point - box.center
        val vertical = box.halfWidth - abs(p.x) < box.halfHeight - abs(p.y)
        val side = if (vertical) (if (p.x < 0) 0 else 1) else (if (p.y < 0) 2 else 3)
        sums[side] += if (vertical) point.x else point.y
        counts[side]++
    }
    if (counts.any { it == 0 }) return box
    val (left, right, top, bottom) = List(4) { sums[it] / counts[it] }
    return Box(Vec((left + right) / 2, (top + bottom) / 2), (right - left) / 2, (bottom - top) / 2)
}

private fun rectangleFit(angle: Double, points: List<Vec>, bounds: Box): Fit? {
    val box = settled(points, bounds)
    if (box.halfWidth <= 0 || box.halfHeight <= 0) return null
    var sum = 0.0
    var worst = 0.0
    for (point in points) {
        val x = abs(point.x - box.center.x) - box.halfWidth
        val y = abs(point.y - box.center.y) - box.halfHeight
        val off = if (x > 0 || y > 0) hypot(max(x, 0.0), max(y, 0.0)) else -max(x, y)
        sum += off
        worst = max(worst, off)
    }
    return Fit(angle, box, false, sum / points.size, worst)
}

private fun ellipseFit(angle: Double, points: List<Vec>, box: Box): Fit? {
    var xxxx = 0.0
    var xxyy = 0.0
    var yyyy = 0.0
    var xx = 0.0
    var yy = 0.0
    for (point in points) {
        val p = point - box.center
        val x = p.x * p.x
        val y = p.y * p.y
        xxxx += x * x
        xxyy += x * y
        yyyy += y * y
        xx += x
        yy += y
    }
    val det = xxxx * yyyy - xxyy * xxyy
    val a = (xx * yyyy - yy * xxyy) / det
    val b = (yy * xxxx - xx * xxyy) / det
    if (!(a > 0 && b > 0)) return null
    var sum = 0.0
    var worst = 0.0
    for (point in points) {
        val p = point - box.center
        val rho = sqrt(a * p.x * p.x + b * p.y * p.y)
        val off = if (rho > 0) p.length * abs(1 - 1 / rho) else 1 / sqrt(max(a, b))
        sum += off
        worst = max(worst, off)
    }
    return Fit(angle, Box(box.center, 1 / sqrt(a), 1 / sqrt(b)), true, sum / points.size, worst)
}

private fun levelled(angle: Double): Double {
    val degrees = (angle * 180 / PI).roundToInt()
    return when {
        degrees <= AXIS_SNAP_DEGREES -> 0.0
        degrees >= ANGLES - AXIS_SNAP_DEGREES -> PI / 2
        else -> angle
    }
}

private fun ellipseOf(fit: Fit): List<Vec> {
    var a = fit.box.halfWidth
    var b = fit.box.halfHeight
    var angle = levelled(fit.angle)
    if (min(a, b) > CIRCLE_RATIO * max(a, b)) {
        a = fit.box.scale
        b = a
        angle = 0.0
    }
    val center = fit.box.center.turned(fit.angle)
    val count = (PI * (a + b) / ELLIPSE_STEP).roundToInt().coerceIn(ELLIPSE_MIN_POINTS, ELLIPSE_MAX_POINTS)
    return List(count + 1) {
        val t = 2 * PI * (it % count) / count
        center + Vec(a * cos(t), b * sin(t)).turned(angle)
    }
}

private fun rectangleOf(fit: Fit): List<Vec> {
    val center = fit.box.center.turned(fit.angle)
    val angle = levelled(fit.angle)
    val w = fit.box.halfWidth
    val h = fit.box.halfHeight
    val corners = listOf(Vec(-w, -h), Vec(w, -h), Vec(w, h), Vec(-w, h)).map { center + it.turned(angle) }
    // The renderer curves through every point and packStrokes drops collinear ones: without a slightly inset point
    // on each side of a corner the rectangle is drawn as a blob.
    val outline = corners.indices.flatMap { i ->
        val corner = corners[i]
        val before = toward(corner, corners[(i + 3) % 4])
        val after = toward(corner, corners[(i + 1) % 4])
        listOf(
            corner + before * CORNER_REACH + after * CORNER_INSET,
            corner,
            corner + after * CORNER_REACH + before * CORNER_INSET,
        )
    }
    return outline.subList(1, outline.size) + outline.take(2)
}

private fun toward(from: Vec, to: Vec): Vec = (to - from) * (1 / (to - from).length)

private fun gridOf(points: List<Vec>): List<GridPoint> =
    points.map { GridPoint(it.x.roundToInt().coerceIn(StrokeGrid), it.y.roundToInt().coerceIn(StrokeGrid)) }
