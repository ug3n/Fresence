package app.fresence.card.scene

import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasOp
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlin.math.roundToInt

private const val GLYPH_CHARS = "0123456789:"
private const val MARGIN_OF_HEIGHT = 0.25f

/** Characters a `{until}` or `{since}` may fill. The cost check counts no more, so a longer line is not drawn in glyphs. */
private const val RUNNING_CHARS = 8

/**
 * A line in the digits of a program as a canvas of its own, so every replayer draws it. The text starts [margin] from the
 * left, is [width] wide and stands on a baseline [margin] + [ascent] from the top.
 */
class GlyphLine internal constructor(val canvas: SceneCanvas, val outlines: List<Outline>, val width: Float, val ascent: Float, val margin: Float)

/**
 * [shown] is what [raw] reads now, [outlines] is the table of the drawing, [size] the height of the digits in units.
 * Null where the text is drawn in its face.
 */
fun glyphLine(shown: String, raw: String, set: GlyphSet, outlines: List<Outline>, size: Float): GlyphLine? {
    val places = glyphPlaces(raw) ?: return null
    // The cost check counts nothing for a set with a broken glyph, used or not.
    if (shown.length > places.size || set.glyphs.any { !(it.advance >= 0f) }) return null
    val glyphs = shown.map { set.glyph(it) ?: return null }
    return set.line(glyphs, outlines, size)
}

/** What a running text may fill place by place, null for any character; null as a whole when it is never drawn in glyphs. */
internal fun glyphPlaces(raw: String): List<Char?>? {
    val places = mutableListOf<Char?>()
    var from = 0
    for (token in Token.findAll(raw)) {
        places += raw.substring(from, token.range.first).toList()
        repeat(RUNNING_CHARS) { places += null }
        from = token.range.last + 1
    }
    places += raw.substring(from).toList()
    return places.takeIf { all -> all.all { it == null || it in GLYPH_CHARS } }
}

// The last of two equal ones, as the cost check counts it.
internal fun GlyphSet.glyph(char: Char): Glyph? = glyphs.lastOrNull { it.char.length == 1 && it.char[0] == char }

internal fun GlyphSet.line(line: List<Glyph>, outlines: List<Outline>, size: Float): GlyphLine? {
    if (line.isEmpty() || !(size > 0f) || !(height > 0f) || line.any { !(it.advance >= 0f) }) return null
    val margin = height * MARGIN_OF_HEIGHT
    val scale = size / height
    val pool = outlines.toMutableList()
    var at = 0f
    val placed = line.map { glyph ->
        // Clipped to its own box, so that a layer or noise of a glyph costs its box and not the line.
        val box = pool.size
        pool += boxOutline(-margin, -(height + margin), glyph.advance + margin, margin)
        CanvasOp(group = CanvasGroup(dx = at, clip = CanvasClip(outline = box), ops = glyph.ops)).also { at += glyph.advance }
    }
    val scaled = CanvasGroup(dx = margin * scale, dy = (height + margin) * scale, scale_x = scale, scale_y = scale, ops = placed)
    val canvas = SceneCanvas(w = (at + 2 * margin) * scale, h = (height + 2 * margin) * scale, ops = listOf(CanvasOp(group = scaled)))
    return GlyphLine(canvas, pool, width = at * scale, ascent = size, margin = margin * scale)
}

private fun boxOutline(left: Float, top: Float, right: Float, bottom: Float): Outline {
    fun steps(units: Float) = (units * STEPS_PER_UNIT).roundToInt()
    val across = steps(right) - steps(left)
    val down = steps(bottom) - steps(top)
    return Outline(verbs = "MLLLZ", steps = listOf(steps(left), steps(top), across, 0, 0, down, -across, 0))
}
