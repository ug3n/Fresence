package app.fresence.ui.editor.shell

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fresence.content.v1.PlanKind

private const val QUIET = 0.88f

internal class StubPen(val plate: Color, val text: Color, val line: Color) {
    val quiet = lerp(plate, text, QUIET)
}

internal val StubLine = 1.5.dp
private val Hair = 1.dp
private val FrameCorner = 14.dp
private val NarrowSketch = 90.dp

internal const val STUB_ROWS = 3
internal const val TICK_BOX = 0.8f

internal fun rowGap(flat: Boolean): Dp = if (flat) 4.dp else 7.dp

internal fun rowHeight(height: Dp, flat: Boolean): Dp = (height - rowGap(flat) * (STUB_ROWS - 1)) / STUB_ROWS

internal fun DrawScope.sketch(kind: PlanKind, pen: StubPen, flat: Boolean) {
    val area = size.toRect()
    when (kind) {
        PlanKind.PLAN_KIND_NUMBER -> slots(NUMBER_SLOTS, area, pen)
        PlanKind.PLAN_KIND_TIME_LEFT -> time(area, pen, flat)
        PlanKind.PLAN_KIND_GOAL -> goal(area, pen, flat)
        PlanKind.PLAN_KIND_BY_DAYS -> days(area, pen)
        PlanKind.PLAN_KIND_OVER_TIME -> curve(area, pen)
        PlanKind.PLAN_KIND_MADE_OF -> parts(area, pen, flat)
        PlanKind.PLAN_KIND_LIST -> lines(area, pen, flat, 1f, listOf(0.92f, 0.66f, 0.8f))
        PlanKind.PLAN_KIND_TODO -> lines(area, pen, flat, TICK_BOX, listOf(0.7f, 0.92f, 0.6f))
        PlanKind.PLAN_KIND_STREAK -> streak(area, pen)
        PlanKind.PLAN_KIND_TEXT -> text(area, pen, flat)
        else -> scenery(kind, area, pen)
    }
}

private fun DrawScope.scenery(kind: PlanKind, area: Rect, pen: StubPen) {
    when (kind) {
        PlanKind.PLAN_KIND_PEOPLE -> people(area, pen)
        PlanKind.PLAN_KIND_PICTURE -> picture(area, pen)
        PlanKind.PLAN_KIND_PLACE -> place(area, pen)
        PlanKind.PLAN_KIND_PLAYER -> record(area, pen)
        PlanKind.PLAN_KIND_GAME -> figure(contour("sports_esports", area), pen)
        else -> Unit
    }
}

internal fun DrawScope.figure(path: Path, pen: StubPen) =
    drawPath(path, pen.line, style = Stroke(StubLine.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

private fun DrawScope.ring(center: Offset, radius: Float, pen: StubPen) = drawCircle(pen.line, radius, center, style = Stroke(StubLine.toPx()))

private fun rounded(rect: Rect, radius: Float) = Path().apply {
    addRoundRect(RoundRect(rect, CornerRadius(minOf(radius, rect.width / 2, rect.height / 2))))
}

private fun DrawScope.pill(left: Float, middle: Float, wide: Float, high: Float, pen: StubPen) =
    figure(rounded(Rect(left, middle - high / 2, left + wide, middle + high / 2), high / 2), pen)

private const val NUMBER_SLOTS = "00"
private const val TIME_SLOTS = "0:00"
private const val SLOT_WIDE = 0.6f
private const val SLOT_GAP = 0.09f
private const val DIGIT_THICK = 0.18f
private const val COLON_WIDE = 0.18f

private fun wide(sign: Char) = if (sign == ':') COLON_WIDE else SLOT_WIDE

private fun DrawScope.slots(pattern: String, area: Rect, pen: StubPen) {
    val share = pattern.sumOf { wide(it).toDouble() }.toFloat() + SLOT_GAP * (pattern.length - 1)
    val high = minOf(area.height, area.width / share)
    val top = area.bottom - high
    var left = area.left
    for (sign in pattern) {
        if (sign == ':') {
            for (at in listOf(0.33f, 0.67f)) ring(Offset(left + high * COLON_WIDE / 2, top + high * at), high * 0.05f + Hair.toPx(), pen)
        } else {
            val outer = Rect(Offset(left, top), Size(high * SLOT_WIDE, high))
            val zero = rounded(outer, high).apply {
                addPath(rounded(outer.deflate(high * DIGIT_THICK), high))
                fillType = PathFillType.EvenOdd
            }
            figure(zero, pen)
        }
        left += high * (wide(sign) + SLOT_GAP)
    }
}

private fun DrawScope.track(area: Rect, pen: StubPen, middle: Float, high: Float, share: Float) {
    pill(area.left, middle, area.width, high, pen)
    pill(area.left, middle, area.width * share, high, pen)
}

private fun DrawScope.time(area: Rect, pen: StubPen, flat: Boolean) {
    if (flat) return slots(TIME_SLOTS, area, pen)
    slots(TIME_SLOTS, Rect(area.left, area.top, area.right, area.bottom - 22.dp.toPx()), pen)
    track(area, pen, area.bottom - 6.dp.toPx(), 12.dp.toPx(), 0.7f)
}

private fun DrawScope.goal(area: Rect, pen: StubPen, flat: Boolean) {
    if (flat) return track(area, pen, area.center.y, 14.dp.toPx(), 0.62f)
    val outer = minOf(area.width, area.height) / 2
    val inner = outer * 0.76f
    ring(area.center, outer, pen)
    ring(area.center, inner, pen)
    val done = Path().apply {
        arcTo(Rect(area.center, outer), -90f, 230f, true)
        arcTo(Rect(area.center, inner), 140f, -230f, false)
        close()
    }
    figure(done, pen)
}

private fun DrawScope.days(area: Rect, pen: StubPen) {
    val heights = if (area.width < NarrowSketch.toPx()) listOf(0.4f, 0.65f, 1f, 0.75f, 0.5f) else listOf(0.35f, 0.6f, 0.45f, 1f, 0.7f, 0.3f, 0.55f)
    val gap = area.width * 0.035f
    val wide = (area.width - gap * (heights.size - 1)) / heights.size
    for ((at, share) in heights.withIndex()) {
        val left = area.left + at * (wide + gap)
        figure(rounded(Rect(left, area.bottom - area.height * share, left + wide, area.bottom), minOf(wide * 0.3f, 8.dp.toPx())), pen)
    }
}

private fun DrawScope.curve(area: Rect, pen: StubPen) {
    val dot = 5.dp.toPx()
    fun at(x: Float, y: Float) = Offset(area.left + area.width * x, area.top + area.height * y)
    val end = Offset(area.right - dot, area.top + area.height * 0.2f)
    val bend = Path().apply {
        fun bendTo(one: Offset, other: Offset, to: Offset) = cubicTo(one.x, one.y, other.x, other.y, to.x, to.y)
        val from = at(0f, 0.7f)
        moveTo(from.x, from.y)
        bendTo(at(0.25f, 0.15f), at(0.4f, 1f), at(0.62f, 0.45f))
        bendTo(at(0.72f, 0.2f), at(0.85f, 0.14f), end)
    }
    figure(bend, pen)
    drawLine(pen.line, area.bottomLeft, area.bottomRight, StubLine.toPx(), StrokeCap.Round)
    drawCircle(pen.plate, dot, end)
    ring(end, dot, pen)
}

private fun DrawScope.parts(area: Rect, pen: StubPen, flat: Boolean) {
    val high = rowHeight(area.height.toDp(), flat).toPx()
    for ((at, share) in listOf(1f, 0.64f, 0.38f).withIndex()) {
        val top = area.top + (high + rowGap(flat).toPx()) * at
        figure(rounded(Rect(area.left, top, area.left + area.width * share, top + high), high * 0.34f), pen)
    }
}

private fun DrawScope.lines(area: Rect, pen: StubPen, flat: Boolean, box: Float, widths: List<Float>) {
    val high = rowHeight(area.height.toDp(), flat).toPx()
    val side = high * box
    val left = area.left + side + (if (flat) 5.dp else 9.dp).toPx()
    for ((at, share) in widths.withIndex()) {
        val middle = area.top + (high + rowGap(flat).toPx()) * at + high / 2
        figure(rounded(Rect(area.left, middle - side / 2, area.left + side, middle + side / 2), side * 0.32f), pen)
        pill(left, middle, (area.right - left) * share, minOf((if (flat) 6.dp else 10.dp).toPx(), high), pen)
    }
}

private fun DrawScope.streak(area: Rect, pen: StubPen) {
    val across = if (area.width < NarrowSketch.toPx()) 4 else 7
    val wide = area.width / across
    val high = area.height / STUB_ROWS
    val radius = minOf(wide, high) * 0.4f
    val kept = across * (STUB_ROWS - 1) - 1
    repeat(across * STUB_ROWS) { at ->
        val center = Offset(area.left + wide * (at % across + 0.5f), area.top + high * (at / across + 0.5f))
        ring(center, radius, pen)
        if (at < kept) ring(center, radius * 0.45f, pen)
    }
}

private fun DrawScope.text(area: Rect, pen: StubPen, flat: Boolean) {
    val high = minOf((if (flat) 10.dp else 16.dp).toPx(), area.height / STUB_ROWS * 0.7f)
    for ((at, share) in listOf(1f, 0.86f, 0.5f).withIndex()) pill(area.left, area.top + area.height * (1 + 2 * at) / 6, area.width * share, high, pen)
}

private const val CROWD_WIDE = 1.5f

private fun DrawScope.people(whole: Rect, pen: StubPen) {
    val high = minOf(whole.height, whole.width)
    val wide = minOf(whole.width, high * CROWD_WIDE)
    val area = Rect(Offset(whole.center.x - wide / 2, whole.bottom - high), Size(wide, high))
    fun person(x: Float, grown: Float): Path {
        val head = area.height * 0.21f * grown
        val middle = area.left + area.width * x
        val top = area.bottom - area.height * grown
        val shoulders = top + head * 2.35f
        return Path().apply {
            addOval(Rect(Offset(middle, top + head), head))
            moveTo(middle - head * 1.8f, area.bottom)
            cubicTo(middle - head * 1.8f, shoulders + head * 0.4f, middle - head * 1.1f, shoulders, middle, shoulders)
            cubicTo(middle + head * 1.1f, shoulders, middle + head * 1.8f, shoulders + head * 0.4f, middle + head * 1.8f, area.bottom)
            close()
        }
    }
    val front = person(0.5f, 1f)
    clipPath(front, ClipOp.Difference) {
        figure(person(0.2f, 0.76f), pen)
        figure(person(0.8f, 0.76f), pen)
    }
    figure(front, pen)
}

private fun DrawScope.picture(area: Rect, pen: StubPen) {
    val frame = rounded(area, FrameCorner.toPx())
    val ground = area.bottom + StubLine.toPx()
    fun hill(from: Float, peak: Float, to: Float, top: Float) = Path().apply {
        moveTo(area.left + area.width * from, ground)
        quadraticTo(area.left + area.width * peak, area.bottom - area.height * top * 2, area.left + area.width * to, ground)
        close()
    }
    val near = hill(-0.35f, 0.25f, 0.85f, 0.62f)
    clipPath(frame) {
        clipPath(near, ClipOp.Difference) { figure(hill(0.25f, 0.8f, 1.35f, 0.44f), pen) }
        figure(near, pen)
        ring(Offset(area.left + area.width * 0.76f, area.top + area.height * 0.28f), area.height * 0.13f, pen)
    }
    figure(frame, pen)
}

private val Roads = listOf(
    Offset(-0.1f, 0.86f) to Offset(1.1f, 0.5f),
    Offset(0.2f, -0.1f) to Offset(0.34f, 1.1f),
    Offset(0.9f, -0.1f) to Offset(0.74f, 1.1f),
)

private fun DrawScope.place(area: Rect, pen: StubPen) {
    val frame = rounded(area, FrameCorner.toPx())
    fun at(share: Offset) = Offset(area.left + area.width * share.x, area.top + area.height * share.y)
    val road = minOf(9.dp.toPx(), area.height * 0.14f)
    clipPath(frame) {
        for ((from, to) in Roads) drawLine(pen.line, at(from), at(to), road)
        for ((from, to) in Roads) drawLine(pen.plate, at(from), at(to), road - StubLine.toPx() * 2)
    }
    figure(frame, pen)
    val pin = area.height * 0.72f
    val center = Offset(area.center.x, area.top + area.height * 0.44f)
    drawCircle(pen.plate, pin * 0.29f, center - Offset(0f, pin * 0.07f))
    thinIcon("location_on", center, pin, StubLine.toPx(), pen.line)
}

private fun DrawScope.record(area: Rect, pen: StubPen) {
    val radius = minOf(area.width, area.height) / 2
    ring(area.center, radius, pen)
    for (share in listOf(0.8f, 0.6f)) drawCircle(pen.line.copy(alpha = 0.6f), radius * share, area.center, style = Stroke(Hair.toPx()))
    ring(area.center, radius * 0.38f, pen)
    ring(area.center, radius * 0.08f, pen)
}
