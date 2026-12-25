package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val HALF_POINTS = 16
private const val ARC_STEPS = 12

private fun along(corners: List<Offset>): List<Offset> {
    val lengths = corners.zipWithNext { a, b -> (b - a).getDistance() }
    val total = lengths.sum()
    return (0 until HALF_POINTS).map { i ->
        var left = total * i / (HALF_POINTS - 1)
        var leg = 0
        while (leg < lengths.lastIndex && left > lengths[leg]) left -= lengths[leg++]
        val share = if (lengths[leg] == 0f) 0f else (left / lengths[leg]).coerceAtMost(1f)
        corners[leg] + (corners[leg + 1] - corners[leg]) * share
    }
}

private fun arc(center: Offset, rx: Float, ry: Float, from: Float, to: Float) = List(ARC_STEPS + 1) { i ->
    val angle = (from + (to - from) * i / ARC_STEPS) * PI.toFloat() / 180f
    center + Offset(rx * cos(angle), ry * sin(angle))
}

private fun capsule(w: Float, h: Float) = along(listOf(Offset(-w, 0f)) + arc(Offset(0f, w - h), w, w, 180f, 360f) + Offset(w, 0f)) +
    along(listOf(Offset(w, 0f)) + arc(Offset(0f, h - w), w, w, 0f, 180f) + Offset(-w, 0f))

private fun thereAndBack(corners: List<Offset>) = along(corners).let { it + it.reversed() }

private fun wedge(corner: Offset, first: Offset, second: Offset) = along(listOf(corner, first, corner)) + along(listOf(corner, second, corner))

private val eyeShapes: Map<Eyes, List<Offset>> = mapOf(
    Eyes.OPEN to capsule(2.5f, 5f),
    Eyes.WIDE to capsule(3.6f, 6.8f),
    Eyes.HALF to along(listOf(Offset(-2.5f, 0.65f), Offset(2.5f, 1.35f))) +
        along(listOf(Offset(2.5f, 1.35f)) + arc(Offset(0f, 2.5f), 2.5f, 2.5f, 0f, 180f) + Offset(-2.5f, 0.65f)),
    Eyes.CLOSED to thereAndBack(listOf(Offset(-4.5f, 1f), Offset(4.5f, 1f))),
    Eyes.HAPPY to thereAndBack(arc(Offset(0f, 2.5f), 5.5f, 4.5f, 200f, 340f)),
    Eyes.SQUEEZED to wedge(Offset(-3.5f, 0f), Offset(4f, -4.5f), Offset(4f, 4.5f)),
)

private val mouthShapes: Map<Mouth, List<Offset>> = mapOf(
    Mouth.FLAT to listOf(Offset(-5.5f, 41.2f), Offset(-2.5f, 42.4f), Offset(0f, 40f), Offset(2.5f, 42.4f), Offset(5.5f, 41.2f)),
    Mouth.SMILE to listOf(Offset(-8f, 39.5f), Offset(-4f, 45.5f), Offset(0f, 40.5f), Offset(4f, 45.5f), Offset(8f, 39.5f)),
    Mouth.O to listOf(Offset(0f, 40f), Offset(-5.2f, 42.7f), Offset(0f, 45.4f), Offset(5.2f, 42.7f), Offset(0f, 40f)),
    Mouth.WAVY to listOf(Offset(-7f, 42f), Offset(-3.5f, 39f), Offset(0f, 42f), Offset(3.5f, 45f), Offset(7f, 42f)),
)

private fun <T> blend(shapes: Map<T, List<Offset>>, weight: (T) -> Float): List<Offset> {
    val points = shapes.values.first().size
    return (0 until points).map { i -> shapes.entries.fold(Offset.Zero) { sum, (shape, at) -> sum + at[i] * weight(shape) } }
}

internal fun Pose.eyePoints(): List<Offset> {
    val open = blend(eyeShapes, ::eyes)
    return open.zip(eyeShapes.getValue(Eyes.CLOSED)) { a, b -> a + (b - a) * shut }
}

internal fun Pose.mouthPoints(): List<Offset> = blend(mouthShapes, ::mouth)
