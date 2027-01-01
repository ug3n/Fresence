package app.fresence.model.canvas

import app.fresence.model.allNodes
import app.fresence.protocol.CANVAS_BITMAP_CELLS_MAX
import app.fresence.protocol.CANVAS_BLURS_MAX
import app.fresence.protocol.CANVAS_BLUR_MAX_RADIUS
import app.fresence.protocol.CANVAS_CHARS_MAX
import app.fresence.protocol.CANVAS_DASHES_MAX
import app.fresence.protocol.CANVAS_DEPTH_MAX
import app.fresence.protocol.CANVAS_LAYERS_AREA_MAX
import app.fresence.protocol.CANVAS_NOISE_AREA_MAX
import app.fresence.protocol.CANVAS_NOISE_OCTAVES_MAX
import app.fresence.protocol.CANVAS_OPS_MAX
import app.fresence.protocol.CANVAS_PATTERN_CELLS_MAX
import app.fresence.protocol.CANVAS_SEGMENTS_MAX
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasDrop
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasImage
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasRibbon
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasText
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import fresence.content.v1.Num as WireNum
import fresence.content.v1.Scene as WireScene

private const val LARGEST = 100_000f
private const val LARGEST_SIDE = 640f
private const val PALETTE_MAX = 255
private const val HALF_TURN = 180f
private const val LUMA_LAYERS = 3
private const val MASK_LAYERS = 2
private const val UNSIZED_TEXT = 16f
const val STEPS_PER_UNIT = 10
const val MAX_COLOR_CHARS = 320

/** The fonts of the app a text of a canvas may name, in step with the faces of the card. A style pack adds its own. */
val CANVAS_FONTS = setOf(
    "", "google_sans", "google_sans_flex", "google_sans_code", "material_symbols_rounded", "mono", "icon",
    "body", "strong", "hero", "tall", "wide", "light",
)

/** [refusal] is why nobody may draw the list, null when it is inside the bounds. [ribbons] is the length of all ribbons in units. */
class CanvasCost internal constructor(val refusal: String?, val ribbons: Float)

/** Reckons what a replay of [canvas] would draw, without drawing: the owner's check and every viewer have to agree. */
fun canvasCost(canvas: SceneCanvas, outlines: List<Outline>, pictures: Int = 0): CanvasCost =
    CanvasCount(outlines, pictures).reckoned { add(canvas, sizeArea = canvas.w * canvas.h) }

/**
 * [canvasCost] of all canvases of one size together: they share its bounds, and areas are areas of [scene]. A text in one
 * of the [glyphs] counts as the glyphs it draws.
 */
fun canvasCost(scene: WireScene, outlines: List<Outline>, pictures: Int = 0, glyphs: List<GlyphSet> = emptyList()): CanvasCost =
    CanvasCount(outlines, pictures).reckoned {
        val (width, height) = scene.drawnSize() ?: refuse("a size over the grid")
        val nodes = scene.allNodes()
        nodes.mapNotNull { it.canvas }.forEach { add(it, sizeArea = width * height) }
        for (text in nodes.mapNotNull { it.text }) {
            val set = glyphs.firstOrNull { it.name == text.glyphs } ?: continue
            val size = text.size.largest().takeIf { it >= 1f && it.isFinite() } ?: UNSIZED_TEXT
            add(text.text, set, size, sizeArea = width * height)
        }
    }

private fun WireNum?.largest(): Float {
    if (this == null) return 0f
    loop?.let { return it.keys.maxOrNull() ?: 0f }
    span?.let { return max(it.from, it.to) }
    return value_ ?: 0f
}

/** What one glyph adds to each bound that all of a size share; [areas] is its own picture in areas of the tile. */
private data class Tally(
    val ops: Int,
    val segments: Int,
    val layers: Float,
    val blurs: Int,
    val noise: Float,
    val chars: Int,
    val cells: Int,
    val dashes: Float,
    val ribbons: Float,
    val areas: Float,
) {
    fun atWorst(other: Tally) = Tally(
        max(ops, other.ops),
        max(segments, other.segments),
        max(layers, other.layers),
        max(blurs, other.blurs),
        max(noise, other.noise),
        max(chars, other.chars),
        max(cells, other.cells),
        max(dashes, other.dashes),
        max(ribbons, other.ribbons),
        max(areas, other.areas),
    )
}

private fun CanvasCount.reckoned(count: CanvasCount.() -> Unit): CanvasCost = try {
    count()
    CanvasCost(null, ribbons)
} catch (refused: CanvasRefused) {
    CanvasCost(refused.reason, 0f)
}

private class CanvasRefused(val reason: String) : Exception(reason)

private fun refuse(reason: String): Nothing = throw CanvasRefused(reason)

private fun need(holds: Boolean, reason: () -> String) {
    if (!holds) refuse(reason())
}

private fun checked(vararg numbers: Float) {
    for (number in numbers) {
        need(number.isFinite()) { "a number is not finite" }
        need(abs(number) <= LARGEST) { "the number $number is out of range" }
    }
}

private fun positive(what: String, vararg numbers: Float) {
    checked(*numbers)
    need(numbers.all { it > 0f }) { "$what has to be over 0" }
}

private fun notNegative(what: String, vararg numbers: Float) {
    checked(*numbers)
    need(numbers.all { it >= 0f }) { "$what is below 0" }
}

private class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val area: Float get() = max(0f, right - left) * max(0f, bottom - top)

    fun cut(other: Box) = Box(max(left, other.left), max(top, other.top), min(right, other.right), min(bottom, other.bottom))

    fun wider(by: Float) = Box(left - by, top - by, right + by, bottom + by)

    fun stretched(dx: Float, dy: Float) = Box(left + min(dx, 0f), top + min(dy, 0f), right + max(dx, 0f), bottom + max(dy, 0f))
}

/** Where a command draws: x and y of the tile are `a x + c y + e` and `b x + d y + f`, [seen] is the clip in units of the tile. */
private class Spot(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val e: Float,
    val f: Float,
    val seen: Box,
    val depth: Int,
    val patterned: Boolean = false,
) {
    val stretch: Float get() = max(hypot(a, b), hypot(c, d))

    fun deeper(seen: Box = this.seen) = Spot(a, b, c, d, e, f, seen, depth + 1, patterned)

    fun placed(group: CanvasGroup): Spot {
        val turn = group.turn * PI.toFloat() / HALF_TURN
        val x = group.scale_x ?: 1f
        val y = group.scale_y ?: 1f
        val (sin, cos) = sin(turn) to cos(turn)
        val moved = Spot(
            (a * cos + c * sin) * x,
            (b * cos + d * sin) * x,
            (c * cos - a * sin) * y,
            (d * cos - b * sin) * y,
            a * group.dx + c * group.dy + e,
            b * group.dx + d * group.dy + f,
            seen,
            depth + 1,
            patterned,
        )
        checked(moved.a, moved.b, moved.c, moved.d, moved.e, moved.f)
        return moved
    }

    fun covers(box: Box): Box {
        val xs = floatArrayOf(box.left, box.right).flatMap { x -> listOf(box.top, box.bottom).map { y -> a * x + c * y + e } }
        val ys = floatArrayOf(box.left, box.right).flatMap { x -> listOf(box.top, box.bottom).map { y -> b * x + d * y + f } }
        return Box(xs.min(), ys.min(), xs.max(), ys.max()).cut(seen)
    }
}

/** [length] is that of the control points, never less than the curve's own. */
private class Measured(val segments: Int, val box: Box, val length: Float)

private fun Outline.measured(): Measured {
    val unit = if (per_unit == 0) STEPS_PER_UNIT.toFloat() else per_unit.toUInt().toFloat()
    var x = 0L
    var y = 0L
    var used = 0
    var length = 0f
    var start = Box(0f, 0f, 0f, 0f)
    var box: Box? = null
    need(verbs.startsWith('M')) { "an outline has to begin with M" }
    for (verb in verbs) {
        repeat(pointsOf(verb)) {
            need(used + 1 < steps.size) { "the verbs of an outline do not fit its steps" }
            val (dx, dy) = steps[used] to steps[used + 1]
            used += 2
            x += dx
            y += dy
            val at = Box(x / unit, y / unit, x / unit, y / unit)
            checked(at.left, at.top)
            if (verb == 'M') start = at else length += hypot(dx / unit, dy / unit)
            box = box?.let { Box(min(it.left, at.left), min(it.top, at.top), max(it.right, at.right), max(it.bottom, at.bottom)) } ?: at
        }
        if (verb == 'Z') length += hypot(x / unit - start.left, y / unit - start.top)
    }
    need(used == steps.size) { "the verbs of an outline do not fit its steps" }
    checked(length)
    return Measured(verbs.length, checkNotNull(box), length)
}

private fun pointsOf(verb: Char): Int = when (verb) {
    'M', 'L' -> 1
    'Q' -> 2
    'C' -> 3
    'Z' -> 0
    else -> refuse("an outline has the unknown verb $verb")
}

private class CanvasCount(private val outlines: List<Outline>, private val pictures: Int) {
    private val measured = arrayOfNulls<Measured>(outlines.size)
    private var tile = 1f
    private var own = 1f
    private var pictured = 0f
    private var ops = 0
    private var segments = 0
    private var layers = 0f
    private var ownLayers = 0f
    private var blurs = 0
    private var noise = 0f
    private var ownNoise = 0f
    private var chars = 0
    private var cells = 0
    private var dashes = 0f
    var ribbons = 0f
        private set

    fun add(canvas: SceneCanvas, sizeArea: Float) {
        positive("the size of a canvas", canvas.w, canvas.h)
        need(max(canvas.w, canvas.h) <= LARGEST_SIDE) { "a canvas over $LARGEST_SIDE units" }
        val seen = Box(0f, 0f, canvas.w, canvas.h)
        tile = sizeArea
        own = seen.area
        ownLayers = 0f
        ownNoise = 0f
        layerPicturesPastOneArea(own / tile)
        all(canvas.ops, Spot(1f, 0f, 0f, 1f, 0f, 0f, seen, depth = 0))
    }

    /** A running text is counted with the dearest glyph in every place it may fill. */
    fun add(raw: String, set: GlyphSet, size: Float, sizeArea: Float) {
        val places = glyphPlaces(raw) ?: return
        if (places.isEmpty()) return
        val each = set.glyphs.associate { glyph -> glyph.char to (alone(set, glyph, size, sizeArea) ?: return) }
        val dearest = each.values.reduceOrNull(Tally::atWorst) ?: return
        var areas = 0f
        for (place in places) {
            val glyph = if (place == null) dearest else each[place.toString()] ?: return
            take(glyph)
            areas += glyph.areas
        }
        layerPicturesPastOneArea(areas)
    }

    private fun alone(set: GlyphSet, glyph: Glyph, size: Float, sizeArea: Float): Tally? {
        val line = set.line(listOf(glyph), outlines, size) ?: return null
        val count = CanvasCount(line.outlines, pictures).apply { add(line.canvas, sizeArea) }
        return with(count) { Tally(ops, segments, layers, blurs, noise, chars, cells, dashes, ribbons, own / tile) }
    }

    private fun take(glyph: Tally) {
        countOps(glyph.ops)
        countSegments(glyph.segments)
        pile(glyph.layers)
        repeat(glyph.blurs) { countBlur() }
        countNoise(glyph.noise, ownAreas = 0f)
        countChars(glyph.chars)
        countCells(glyph.cells)
        countDashes(glyph.dashes)
        ribbons += glyph.ribbons
    }

    private fun countOps(more: Int) {
        ops += more
        need(ops <= CANVAS_OPS_MAX) { "over $CANVAS_OPS_MAX commands" }
    }

    private fun countSegments(more: Int) {
        segments += more
        need(segments <= CANVAS_SEGMENTS_MAX) { "over $CANVAS_SEGMENTS_MAX segments" }
    }

    private fun countNoise(areas: Float, ownAreas: Float) {
        noise += areas
        ownNoise += ownAreas
        need(max(noise, ownNoise) <= CANVAS_NOISE_AREA_MAX) { "noise over $CANVAS_NOISE_AREA_MAX areas of the tile" }
    }

    private fun countChars(more: Int) {
        chars += more
        need(chars <= CANVAS_CHARS_MAX) { "over $CANVAS_CHARS_MAX characters" }
    }

    private fun countCells(more: Int) {
        cells += more
        need(cells <= CANVAS_BITMAP_CELLS_MAX) { "over $CANVAS_BITMAP_CELLS_MAX cells of bitmaps" }
    }

    private fun countDashes(more: Float) {
        dashes += more
        need(dashes <= CANVAS_DASHES_MAX) { "over $CANVAS_DASHES_MAX dashes" }
    }

    private fun layerPicturesPastOneArea(areas: Float) {
        val before = max(0f, pictured - 1f)
        pictured += areas
        pile(max(0f, pictured - 1f) - before)
    }

    private fun all(list: List<CanvasOp>, spot: Spot) {
        need(spot.depth <= CANVAS_DEPTH_MAX) { "nested deeper than $CANVAS_DEPTH_MAX" }
        countOps(list.size)
        for (op in list) one(op, spot)
    }

    private fun one(op: CanvasOp, spot: Spot) {
        op.group?.let { return group(it, spot) }
        op.layer?.let { return layer(it, spot) }
        op.mask?.let { return mask(it, spot) }
        op.fill?.let { return inked(it.paint, it.effects, spot, outline(it.outline).box) }
        op.stroke?.let { return stroke(it, spot) }
        op.ribbon?.let { return ribbon(it, spot) }
        op.shade?.let { shade ->
            outline(shade.outline)
            return drop(shade.drop ?: refuse("a shade has no drop"), spot)
        }
        op.text?.let { return text(it, spot) }
        op.bitmap?.let { return bitmap(it) }
        op.image?.let { return image(it, spot) }
        refuse("a command of a newer version")
    }

    private fun outline(index: Int): Measured {
        val outline = outlines.getOrNull(index) ?: refuse("no outline $index")
        val known = measured[index] ?: outline.measured().also { measured[index] = it }
        countSegments(known.segments)
        return known
    }

    private fun layered(times: Int, seen: Box) {
        ownLayers += times * seen.area / own
        pile(times * seen.area / tile)
    }

    private fun pile(areas: Float) {
        layers += areas
        need(max(layers, ownLayers) <= CANVAS_LAYERS_AREA_MAX) { "layers over $CANVAS_LAYERS_AREA_MAX areas of the tile" }
    }

    private fun blur(radius: Float, spot: Spot) {
        notNegative("a blur", radius)
        if (radius == 0f) return
        need(radius * spot.stretch <= CANVAS_BLUR_MAX_RADIUS) { "a blur over $CANVAS_BLUR_MAX_RADIUS units" }
        countBlur()
    }

    private fun countBlur() = need(++blurs <= CANVAS_BLURS_MAX) { "over $CANVAS_BLURS_MAX blurs" }

    private fun tone(color: String) = need(color.length <= MAX_COLOR_CHARS) { "a colour over $MAX_COLOR_CHARS characters" }

    private fun drop(drop: CanvasDrop, spot: Spot) {
        tone(drop.color)
        checked(drop.dx, drop.dy)
        blur(drop.blur, spot)
    }

    private fun effects(sent: CanvasEffects?, spot: Spot) {
        val effects = sent ?: return
        checked(effects.alpha ?: 1f)
        blur(effects.blur, spot)
        effects.shadow?.let { drop(it, spot) }
    }

    private fun clipped(clip: CanvasClip?, spot: Spot): Box {
        val box = outline((clip ?: return spot.seen).outline).box
        return if (clip.out_) spot.seen else spot.covers(box)
    }

    private fun group(group: CanvasGroup, spot: Spot) {
        checked(group.dx, group.dy, group.turn, group.scale_x ?: 1f, group.scale_y ?: 1f)
        val placed = spot.placed(group)
        val seen = clipped(group.clip, placed)
        all(group.ops, Spot(placed.a, placed.b, placed.c, placed.d, placed.e, placed.f, seen, placed.depth, placed.patterned))
    }

    private fun layer(layer: CanvasLayer, spot: Spot) {
        val inside = spot.deeper(clipped(layer.clip, spot))
        effects(layer.effects, spot)
        layered(if (layer.backdrop != null) 2 else 1, inside.seen)
        layer.effects?.shadow?.let { layered(1, inside.seen.stretched(spot.a * it.dx + spot.c * it.dy, spot.b * it.dx + spot.d * it.dy)) }
        layer.backdrop?.let { backdrop(it, spot) }
        all(layer.ops, inside)
    }

    // Android replays what lies behind for every backdrop, so one without a blur counts as a blur too.
    private fun backdrop(backdrop: CanvasBackdrop, spot: Spot) {
        blur(backdrop.blur, spot)
        if (backdrop.blur == 0f) countBlur()
        notNegative("a tone of a backdrop", backdrop.saturate ?: 1f, backdrop.brightness ?: 1f)
        val lens = backdrop.lens ?: return
        checked(lens.x, lens.y, lens.bend)
        positive("the size of a lens", lens.w, lens.h, lens.depth)
        notNegative("the radius or dispersion of a lens", lens.radius, lens.dispersion)
        need(lens.dispersion <= 1f) { "the dispersion of a lens is over 1" }
    }

    private fun mask(mask: CanvasMask, spot: Spot) {
        layered(if (mask.luma) LUMA_LAYERS else MASK_LAYERS, spot.seen)
        all(mask.content, spot.deeper())
        all(mask.mask, spot.deeper())
    }

    private fun stroke(stroke: CanvasStroke, spot: Spot) {
        val outline = outline(stroke.outline)
        notNegative("the width of a stroke", stroke.width)
        checked(stroke.phase)
        if (stroke.dash.isNotEmpty()) {
            notNegative("a dash", *stroke.dash.toFloatArray())
            val period = stroke.dash.sum()
            need(stroke.dash.size % 2 == 0 && period > 0f) { "a dash takes pairs of on and off" }
            countDashes(outline.length / period * (stroke.dash.size / 2))
        }
        inked(stroke.paint, stroke.effects, spot, outline.box.wider(stroke.width))
    }

    private fun ribbon(ribbon: CanvasRibbon, spot: Spot) {
        val outline = outline(ribbon.outline)
        need(ribbon.widths.isNotEmpty()) { "a ribbon has no widths" }
        notNegative("the width of a ribbon", *ribbon.widths.toFloatArray())
        ribbons += outline.length
        inked(ribbon.paint, ribbon.effects, spot, outline.box.wider(ribbon.widths.max()))
    }

    private fun text(text: CanvasText, spot: Spot) {
        countChars(text.text.length)
        need(text.font in CANVAS_FONTS || text.font in PACK_FONTS) { "no font ${text.font}" }
        checked(text.x, text.y, text.letter_spacing)
        positive("the size of a text", text.size)
        notNegative("the width of a text", text.max, text.rim_width)
        tone(text.rim)
        text.path?.let { path ->
            outline(path.outline)
            checked(path.offset, path.dy)
        }
        inked(text.paint, text.effects, spot, null)
    }

    private fun bitmap(bitmap: CanvasBitmap) {
        checked(bitmap.x, bitmap.y)
        positive("the cell of a bitmap", bitmap.cell)
        countCells(bitmap.cells.size)
        need(bitmap.cols > 0 && bitmap.cells.size % bitmap.cols == 0) { "the cells of a bitmap are not whole rows" }
        need(bitmap.palette.size <= PALETTE_MAX) { "over $PALETTE_MAX colours in the palette of a bitmap" }
        bitmap.palette.forEach(::tone)
        for (i in 0 until bitmap.cells.size) {
            val index = bitmap.cells[i].toInt() and 0xFF
            need(index <= bitmap.palette.size) { "no colour $index in the palette of a bitmap" }
        }
    }

    private fun image(image: CanvasImage, spot: Spot) {
        need(image.picture in 0 until pictures) { "no picture ${image.picture}" }
        checked(image.x, image.y, image.focus_x ?: 0f, image.focus_y ?: 0f)
        positive("the size of a picture", image.w, image.h)
        effects(image.effects, spot)
    }

    /** [box] is what the paint covers in the units of the command, null when only the clip tells. */
    private fun inked(sent: CanvasPaint?, effects: CanvasEffects?, spot: Spot, box: Box?) {
        val paint = sent ?: refuse("a command has no paint")
        effects(effects, spot)
        if (effects?.shadow != null && effects.blend.value != 0) layered(1, spot.seen)
        val covered = box?.let(spot::covers) ?: spot.seen
        paint.gradient?.let { return gradient(it) }
        paint.noise?.let { return noise(it, covered) }
        paint.pattern?.let { return pattern(it, spot, covered) }
        tone(paint.color ?: refuse("a command has no paint"))
    }

    private fun gradient(gradient: CanvasGradient) {
        need(gradient.stops.size >= 2) { "a gradient takes two colours" }
        for (stop in gradient.stops) checked(stop.at).also { tone(stop.color) }
        gradient.linear?.let { return checked(it.x0, it.y0, it.x1, it.y1) }
        gradient.radial?.let {
            checked(it.cx, it.cy)
            return notNegative("the radius of a gradient", it.r)
        }
        val sweep = gradient.sweep ?: refuse("a gradient of a newer version")
        checked(sweep.cx, sweep.cy, sweep.from, sweep.to)
        need(sweep.from < sweep.to) { "a sweep has to end after it begins" }
    }

    private fun noise(paint: CanvasNoise, covered: Box) {
        positive("the size of noise", paint.size)
        tone(paint.color)
        checked(paint.gain)
        need(paint.octaves in 1..CANVAS_NOISE_OCTAVES_MAX) { "noise takes 1 to $CANVAS_NOISE_OCTAVES_MAX octaves" }
        countNoise(covered.area / tile * paint.octaves, ownAreas = covered.area / own * paint.octaves)
    }

    private fun pattern(pattern: CanvasPattern, spot: Spot, covered: Box) {
        need(!spot.patterned) { "a pattern inside a pattern" }
        val zoom = pattern.scale ?: 1f
        positive("the size of a pattern", pattern.w, pattern.h, zoom)
        checked(pattern.x, pattern.y, pattern.turn)
        val scale = zoom * spot.stretch
        checked(scale)
        val cell = Box(0f, 0f, pattern.w * scale, pattern.h * scale)
        need(covered.area <= CANVAS_PATTERN_CELLS_MAX * cell.area) { "over $CANVAS_PATTERN_CELLS_MAX cells of a pattern" }
        layered(1, cell)
        all(pattern.ops, Spot(scale, 0f, 0f, scale, 0f, 0f, cell, spot.depth + 1, patterned = true))
    }
}
