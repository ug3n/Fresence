package app.fresence.card.builtin

import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.tile.BOLT_SYMBOL
import app.fresence.card.tile.Charge
import app.fresence.card.tile.NUMERAL_SCALE
import app.fresence.card.tile.TILE_FLOOR_SP
import app.fresence.card.tile.TILE_MAX_FONT_SCALE
import app.fresence.card.tile.charge
import app.fresence.card.tile.kindIcon
import app.fresence.card.tile.reading
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import fresence.content.v1.DeviceKind

internal class BatterySpace(val cols: Int, val width: Float, val height: Float, val textScale: Float, val rtl: Boolean = false, val reserve: Float = 0f)

internal class BatteryInks(val plate: String, val solid: String)

internal class BatteryStrings(val kindName: (DeviceKind) -> String, val lastSeen: (BatteryRow) -> String?)

private const val ROW_GAP = 4f
private const val LIST_INSET = 8f
private const val NARROW = 100f
private const val TIGHT = 150f
private const val GLYPH_GRID = 24f
private const val MAX_ROW = 54f
private const val ROOMY = 40f
private const val TWO_COLUMNS = 4
private const val LINE = 1.2f
private const val SOFT = 0.5f
private const val LIGHT = 0.2f
private const val LOW_TINT = 0.45f
private const val NAME_ALPHA = 0.85f
private const val OFFLINE_SHARE = 0.55f
private const val NAME_MIN_SP = 8f
private const val NAME_FACE = "body"
private const val VALUE_FACE = "hero"
private const val ELLIPSIS = "…"
private const val SQUARE_CORNERS = "round:1:0"
private const val SWEEP_PEAK = 0.2f
private const val SWEEP_BEFORE = -0.5f
private const val SWEEP_PAST = 1.5f
private const val SWEEP_BLEED = 1.5f

internal fun batteryScene(
    rows: List<BatteryRow>,
    space: BatterySpace,
    inks: BatteryInks,
    strings: BatteryStrings,
    parked: Set<DeviceId> = emptySet(),
    measure: (text: String, face: String) -> Float,
): Scene {
    val draw = BatteryDrawing(space, inks, strings, measure, parked)
    val nodes = if (rows.size == 1) listOf(draw.single(rows.single())) else draw.list(rows)
    return Scene(space.width, space.height, inks.plate, nodes)
}

private class RowInk(val track: String, val fill: String, val solid: String, val value: String, val name: String, val onSolid: String)

private class Area(val start: Float, val middle: Float, val room: Float)

private class TextPlace(val x: Float, val y: Float, val size: Float, val room: Float, val align: String)

private class BatteryDrawing(
    private val space: BatterySpace,
    private val inks: BatteryInks,
    private val strings: BatteryStrings,
    private val measure: (String, String) -> Float,
    private val parked: Set<DeviceId>,
) {
    private val textScale = space.textScale.coerceAtMost(TILE_MAX_FONT_SCALE)
    private val large = space.textScale > 1f

    fun list(rows: List<BatteryRow>): List<SceneNode> {
        if (rows.isEmpty()) return emptyList()
        val columns = if (space.cols >= TWO_COLUMNS) 2 else 1
        val perColumn = (rows.size + columns - 1) / columns
        val width = ((space.width - LIST_INSET * 2 - ROW_GAP * (columns - 1)) / columns).coerceAtLeast(0f)
        val height = ((space.height - LIST_INSET * 2 - ROW_GAP * (perColumn - 1)) / perColumn).coerceIn(0f, MAX_ROW)
        return rows.chunked(perColumn).flatMapIndexed { column, shown ->
            val left = LIST_INSET + column * (width + ROW_GAP)
            val top = (space.height - shown.size * height - (shown.size - 1) * ROW_GAP) / 2
            shown.mapIndexed { index, row ->
                val reserve = if (column == columns - 1 && index == 0) space.reserve else 0f
                row(row, width, height, reserve, x = mirrored(left, width), y = top + index * (height + ROW_GAP))
            }
        }
    }

    private fun row(row: BatteryRow, width: Float, height: Float, reserve: Float, x: Float, y: Float): SceneNode {
        val charge = row.charge()
        val ink = ink(row, charge)
        val box = BatteryBox(width, height, space.rtl)
        val content = if (width < NARROW) narrowRow(row, charge, ink, box, reserve) else wideRow(row, charge, ink, box, reserve)
        val rounded = width >= NARROW
        val fill = fillWidth(charge, width, height, rounded)
        val level = fill.takeIf { it > 0f }?.let {
            if (rounded) pill("fill", box.left(0f, it), it, height, ink.fill) else rect("fill", box.left(0f, it), 0f, it, height, ink.fill)
        }
        val sweep = level?.let { sweepAlong(box, fill, rounded, glowInk(charge, ink), row.device.device in parked) }
        val back = listOfNotNull(rect("track", 0f, 0f, width, height, ink.track), level, sweep)
        return group("row:${row.key}", x, y, back + content, clip = roundShape("clip", width / 2, height / 2, width, height, height / 2))
    }

    private fun glowInk(charge: Charge?, ink: RowInk): String? = ink.solid.takeIf { charge?.charging == true }

    private fun fillWidth(charge: Charge?, width: Float, height: Float, rounded: Boolean): Float {
        val fill = width * (charge?.fraction ?: 0f)
        return if (rounded && fill > 0f) fill.coerceAtLeast(height).coerceAtMost(width) else fill
    }

    private fun narrowRow(row: BatteryRow, charge: Charge?, ink: RowInk, box: BatteryBox, reserve: Float): List<SceneNode> {
        val edge = if (large) 4f else 5f
        val glyph = minOf((box.height - 8f).coerceAtLeast(0f), if (large) 13f else 16f)
        val middle = box.height / 2
        val start = edge + glyph + 2f
        val room = box.width - start - edge - reserve
        return glyph(row, box.x(edge + glyph / 2), middle, glyph, ink.solid) +
            value(charge, ink, box, Area(start, middle, room), 13f, bolt = if (large) 6f else 8f, sign = false)
    }

    private fun wideRow(row: BatteryRow, charge: Charge?, ink: RowInk, box: BatteryBox, reserve: Float): List<SceneNode> {
        val badge = minOf((box.height - 8f).coerceAtLeast(0f), if (large) 24f else 28f)
        val middle = box.height / 2
        val start = 3f + badge + 6f
        val end = box.width - 3f - reserve - 4f
        val roomy = box.height >= ROOMY
        val valueSize = if (roomy) 16f else 13f
        val bolt = valueSize * if (large) 0.5f else 0.8f
        val sign = box.width >= TIGHT
        val valueWidth = valueWidth(charge, valueSize, bolt, sign).coerceAtMost(end - start)
        val gap = if (roomy && !large) 6f else 4f
        val circle = shape("badge", "circle", box.x(3f + badge / 2), middle, badge, badge, ink.solid)
        return listOf(circle) +
            glyph(row, box.x(3f + badge / 2), middle, badge * 0.72f, ink.onSolid) +
            name(row, ink, box, Area(start, middle, end - start - valueWidth - gap), if (roomy) 12f else 11f) +
            value(charge, ink, box, Area(end - valueWidth, middle, valueWidth), valueSize, bolt, sign)
    }

    fun single(row: BatteryRow): SceneNode {
        val charge = row.charge()
        val ink = ink(row, charge)
        val box = BatteryBox(space.width, space.height, space.rtl)
        val fraction = charge?.fraction ?: 0f
        val wide = space.cols > 1
        val level = if (wide) {
            (box.width * fraction).let { rect("fill", box.left(0f, it), 0f, it, box.height, ink.fill) }
        } else {
            rect("fill", 0f, box.height * (1 - fraction), box.width, box.height * fraction, ink.fill)
        }
        val content = if (wide) wideSingle(row, charge, ink, box) else squareSingle(row, charge, ink, box)
        val sweep = when {
            fraction <= 0f -> null
            wide -> sweepAlong(box, box.width * fraction, rounded = false, glowInk(charge, ink), row.device.device in parked)
            else -> sweepUp(box, box.height * fraction, glowInk(charge, ink), row.device.device in parked)
        }
        val back = listOfNotNull(rect("track", 0f, 0f, box.width, box.height, ink.track), level.takeIf { fraction > 0f }, sweep)
        return group("single:${row.key}", 0f, 0f, back + content)
    }

    private fun wideSingle(row: BatteryRow, charge: Charge?, ink: RowInk, box: BatteryBox): List<SceneNode> {
        val end = box.width - 14f - space.reserve
        val room = end - 14f - 36f - 10f
        val nameLine = 12f * textScale * LINE
        val valueLine = valueSize(24f) * LINE
        val top = (box.height - nameLine - valueLine) / 2
        val bolt = 24f * 0.8f
        val valueWidth = valueWidth(charge, 24f, bolt, sign = true).coerceAtMost(room)
        return glyph(row, box.x(14f + 18f), box.height / 2, 36f, ink.solid) +
            name(row, ink, box, Area(end - room, top + nameLine / 2, room), 12f, atEnd = true) +
            value(charge, ink, box, Area(end - valueWidth, top + nameLine + valueLine / 2, valueWidth), 24f, bolt, sign = true)
    }

    private fun squareSingle(row: BatteryRow, charge: Charge?, ink: RowInk, box: BatteryBox): List<SceneNode> {
        val glyph = 30f
        val valueLine = valueSize(20f) * LINE
        val top = (box.height - glyph - 4f - valueLine) / 2
        val bolt = 20f * 0.8f
        val valueWidth = valueWidth(charge, 20f, bolt, sign = true).coerceAtMost(box.width - 20f)
        return glyph(row, box.width / 2, top + glyph / 2, glyph, ink.solid) +
            value(charge, ink, box, Area((box.width - valueWidth) / 2, top + glyph + 4f + valueLine / 2, valueWidth), 20f, bolt, sign = true)
    }

    private fun name(row: BatteryRow, ink: RowInk, box: BatteryBox, area: Area, size: Float, atEnd: Boolean = false): List<SceneNode> {
        val room = area.room
        if (room <= 0f) return emptyList()
        val name = row.shownName(strings.kindName)
        val seen = if (row.offline) strings.lastSeen(row) else null
        val full = listOfNotNull(name, seen).joinToString(" · ")
        val wanted = size * textScale
        val floor = if (space.textScale > 1f) maxOf(NAME_MIN_SP / textScale, TILE_FLOOR_SP) else NAME_MIN_SP
        val smallest = minOf(floor * textScale, wanted)
        val natural = measure(full, NAME_FACE)
        val fitted = if (natural * wanted <= room) wanted else (room / natural).coerceAtLeast(smallest)
        val at = box.x(if (atEnd) area.start + room else area.start)
        val align = if (atEnd != space.rtl) "end" else "start"
        return listOf(text("name", cut(full, fitted, room), NAME_FACE, ink.name, TextPlace(at, area.middle, fitted, room, align)))
    }

    private fun cut(text: String, size: Float, room: Float): String {
        if (measure(text, NAME_FACE) * size <= room) return text
        var kept = text.length - 1
        while (kept > 0 && (text[kept - 1].isHighSurrogate() || measure(text.take(kept) + ELLIPSIS, NAME_FACE) * size > room)) kept--
        return text.take(kept).trimEnd() + ELLIPSIS
    }

    private fun value(charge: Charge?, ink: RowInk, box: BatteryBox, area: Area, size: Float, bolt: Float, sign: Boolean): List<SceneNode> {
        val used = if (charge?.charging == true) bolt else 0f
        val glyph = if (used > 0f) icon("bolt", BOLT_SYMBOL, box.x(area.start + bolt / 2), area.middle, bolt, ink.value) else null
        val textRoom = (area.room - used).coerceAtLeast(0f)
        val align = if (space.rtl) "end" else "start"
        val place = TextPlace(box.x(area.start + used), area.middle, valueSize(size), textRoom, align)
        val number = text("value", valueText(charge, sign), VALUE_FACE, ink.value, place)
        return listOfNotNull(glyph, number)
    }

    private fun valueSize(size: Float) = size * NUMERAL_SCALE * textScale

    private fun valueText(charge: Charge?, sign: Boolean) = charge?.let { "${it.percent}${if (sign) "%" else ""}" } ?: "-"

    private fun valueWidth(charge: Charge?, size: Float, bolt: Float, sign: Boolean): Float =
        measure(valueText(charge, sign), VALUE_FACE) * valueSize(size) + if (charge?.charging == true) bolt else 0f

    private fun ink(row: BatteryRow, charge: Charge?): RowInk {
        fun shade(spec: String) = if (row.offline) "mix(${inks.plate},$spec,$OFFLINE_SHARE)" else spec
        val light = "mix(${inks.plate},${inks.solid},$LIGHT)"
        val low = charge?.low == true
        val value = if (low) "error" else inks.solid
        return RowInk(
            track = shade(light),
            fill = shade(if (low) "mix($light,error,$LOW_TINT)" else "mix(${inks.plate},${inks.solid},$SOFT)"),
            solid = shade(inks.solid),
            value = shade(value),
            name = shade("${inks.solid}@$NAME_ALPHA"),
            onSolid = shade(inks.plate),
        )
    }

    private fun glyph(row: BatteryRow, x: Float, y: Float, size: Float, ink: String): List<SceneNode> {
        if (row.device.kind != DeviceKind.DEVICE_KIND_TABLET) return listOf(icon("device", kindIcon(row.device.kind), x, y, size, ink))
        val unit = size / GLYPH_GRID
        val frame = node(
            "tablet",
            NodeKind.SHAPE,
            nums = mapOf("x" to x, "y" to y, "w" to 18f * unit, "h" to 18f * unit, "width" to 1.9f * unit),
            words = mapOf("shape" to "round:${18f / 14f}:${2f / 18f}", "stroke" to ink),
        )
        return listOf(frame, shape("lens", "circle", x + 5.6f * unit, y, 2.2f * unit, 2.2f * unit, ink))
    }

    private fun mirrored(left: Float, width: Float) = if (space.rtl) space.width - left - width else left
}

private class BatteryBox(val width: Float, val height: Float, private val rtl: Boolean) {
    fun x(fromStart: Float) = if (rtl) width - fromStart else fromStart

    fun left(fromStart: Float, span: Float) = if (rtl) width - fromStart - span else fromStart
}

private val BatteryRow.key: String get() = device.device.bytes.hex()

private fun BatteryRow.charge(): Charge? = element?.element?.reading().charge()

private fun BatteryRow.shownName(kindName: (DeviceKind) -> String): String = device.name?.value?.takeIf { it.isNotBlank() } ?: kindName(device.kind)

private fun sweepShare(parked: Boolean) = if (parked) SWEEP_BEFORE else SWEEP_PAST

private fun sweepAlong(box: BatteryBox, length: Float, rounded: Boolean, ink: String?, parked: Boolean): SceneNode {
    val middle = box.height / 2
    val centre = box.x(length / 2)
    val clip = if (rounded) {
        roundShape("clip", centre, middle, length, box.height, middle)
    } else {
        shape("clip", SQUARE_CORNERS, centre, middle, length, box.height)
    }
    val glow = ink?.let {
        glow(it, box.x(length * sweepShare(parked)), middle, length / 2, box.height * SWEEP_BLEED, vertical = false)
    }
    return group("sweep", 0f, 0f, listOfNotNull(glow), clip)
}

private fun sweepUp(box: BatteryBox, length: Float, ink: String?, parked: Boolean): SceneNode {
    val centre = box.width / 2
    val clip = shape("clip", SQUARE_CORNERS, centre, box.height - length / 2, box.width, length)
    val glow = ink?.let {
        glow(it, centre, box.height - length * sweepShare(parked), box.width * SWEEP_BLEED, length / 2, vertical = true)
    }
    return group("sweep", 0f, 0f, listOfNotNull(glow), clip)
}

private fun glow(ink: String, x: Float, y: Float, width: Float, height: Float, vertical: Boolean): SceneNode {
    val clear = "$ink@0"
    val peak = "$ink@$SWEEP_PEAK"
    val dx = if (vertical) 0f else width / 2
    val dy = if (vertical) height / 2 else 0f
    val angle = if (vertical) 90f else 0f
    fun half(id: String, side: Float, from: String, to: String) = node(
        id,
        NodeKind.SHAPE,
        nums = mapOf("x" to side * dx, "y" to side * dy, "w" to width, "h" to height, "angle" to angle),
        words = mapOf("shape" to SQUARE_CORNERS, "fill" to from, "fill2" to to),
    )
    return group("glow", x, y, listOf(half("before", -1f, clear, peak), half("after", 1f, peak, clear)))
}

private fun node(
    id: String,
    kind: NodeKind,
    nums: Map<String, Float> = emptyMap(),
    words: Map<String, String> = emptyMap(),
    points: List<Float> = emptyList(),
    children: List<SceneNode> = emptyList(),
    clip: SceneNode? = null,
) = SceneNode(
    id,
    kind,
    nums.mapValues { Num.Rest(it.value) },
    words,
    if (points.isEmpty()) emptyMap() else mapOf("points" to points.map { Num.Rest(it) }),
    children,
    clip,
)

private fun group(id: String, x: Float, y: Float, children: List<SceneNode>, clip: SceneNode? = null) =
    node(id, NodeKind.GROUP, nums = mapOf("x" to x, "y" to y), children = children, clip = clip)

private fun rect(id: String, x: Float, y: Float, width: Float, height: Float, fill: String) = node(
    id,
    NodeKind.LINE,
    nums = mapOf("floor" to y + height),
    words = mapOf("fill" to fill, "smooth" to "false"),
    points = listOf(x, y, x + width, y),
)

private fun pill(id: String, x: Float, width: Float, height: Float, fill: String) = node(
    id,
    NodeKind.LINE,
    nums = mapOf("width" to height),
    words = mapOf("fill" to fill, "smooth" to "false"),
    points = listOf(x + height / 2, height / 2, x + width - height / 2, height / 2),
)

private fun shape(id: String, shape: String, x: Float, y: Float, width: Float, height: Float, fill: String? = null) = node(
    id,
    NodeKind.SHAPE,
    nums = mapOf("x" to x, "y" to y, "w" to width, "h" to height),
    words = listOfNotNull("shape" to shape, fill?.let { "fill" to it }).toMap(),
)

private fun roundShape(id: String, x: Float, y: Float, width: Float, height: Float, radius: Float): SceneNode {
    val side = maxOf(width, height, 1f)
    val outline = "round:${width / height.coerceAtLeast(1f)}:${radius / side}"
    return node(id, NodeKind.SHAPE, nums = mapOf("x" to x, "y" to y, "w" to side, "h" to side), words = mapOf("shape" to outline))
}

private fun text(id: String, text: String, face: String, fill: String, at: TextPlace) = node(
    id,
    NodeKind.TEXT,
    nums = mapOf("x" to at.x, "y" to at.y, "size" to at.size, "maxW" to at.room),
    words = mapOf("text" to text, "face" to face, "align" to at.align, "base" to "mid", "fill" to fill),
)

private fun icon(id: String, symbol: String, x: Float, y: Float, size: Float, fill: String) = node(
    id,
    NodeKind.ICON,
    nums = mapOf("x" to x, "y" to y, "size" to size),
    words = mapOf("text" to symbol, "face" to "icon", "fill" to fill),
)
