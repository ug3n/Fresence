package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.media.PictureWait
import app.fresence.media.RecentCache
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasOp
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private const val GLYPH_CHARS = "0123456789:"
private const val MARGIN_OF_HEIGHT = 0.25f
private const val SETTLE_MS = 100L
private const val REMEMBERED_PRINTS = 64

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

/** What the digits of a text are printed from: a set of the drawing, the outlines of the drawing and the theme. */
internal data class GlyphInk(val set: GlyphSet, val outlines: List<Outline>, val colors: ColorScheme)

/** [size] is the height of the digits in units, [scale] pixels in a unit. */
internal data class GlyphAsk(val ink: GlyphInk, val size: Float, val scale: Float) {
    fun lines(): Map<Char, GlyphLine> = buildMap {
        for (glyph in ink.set.glyphs) {
            val char = glyph.char.singleOrNull()?.takeIf { it in GLYPH_CHARS } ?: continue
            glyphLine("$char", "$char", ink.set, ink.outlines, this@GlyphAsk.size)?.let { put(char, it) }
        }
    }
}

internal class Digit(val line: GlyphLine, val image: ImageBitmap)

/** Every glyph of a set as a picture: there are all of them or none. */
internal class Digits(val ask: GlyphAsk, val glyphs: Map<Char, Digit>) {
    val widest: Float = glyphs.filterKeys { it.isDigit() }.values.maxOfOrNull { it.line.width } ?: 0f
}

private class Stamp(val line: GlyphLine, val key: CanvasKey)

// A tile that comes back finds its pictures without hashing the outlines on the thread that draws.
private val stamped = RecentCache<GlyphAsk, Map<Char, Stamp>>(REMEMBERED_PRINTS)

private data class GlyphSlot(val print: GlyphPrint, val char: Char)

/**
 * The pictures of the digits of one text node. It has the ones it printed last until those for a new set, size or theme are
 * all there. [CanvasPictures] counts each glyph as a canvas. It prints while [run] runs.
 */
internal class GlyphPrint(private val host: CanvasHost, private val firstPicture: PictureWait? = null) {
    private val wanted = MutableStateFlow<GlyphAsk?>(null)
    private var front: Digits? = null
    private var arrived by mutableIntStateOf(0)
    private var joined = emptySet<Char>()
    private val released = MutableStateFlow(false)

    /** Called in the draw scope, which it draws again once new pictures are there. */
    fun digits(ink: GlyphInk, size: Float, scale: Float): Digits? {
        arrived
        val ask = GlyphAsk(ink, size, scale)
        val before = wanted.value
        if (!released.value && ask != before) {
            if (before?.ink != ink || before.size != size) join(ask)
            if (front == null) recall(ask)
            if (front == null) firstPicture?.begin()
            wanted.value = ask
        }
        return front
    }

    val printed: Boolean get() = front != null

    suspend fun loadOnce() {
        val ask = wanted.value ?: return
        print(ask.copy(scale = min(ask.scale, host.pictures.largestScale)))?.let(::show)
    }

    fun release() {
        firstPicture?.arrived()
        released.value = true
        joined.forEach { host.pictures.leave(GlyphSlot(this, it)) }
        joined = emptySet()
    }

    private fun join(ask: GlyphAsk) {
        val lines = ask.lines()
        (joined - lines.keys).forEach { host.pictures.leave(GlyphSlot(this, it)) }
        lines.forEach { (char, line) -> host.pictures.join(GlyphSlot(this, char), line.canvas) }
        joined = lines.keys
        if (lines.isEmpty()) front = null
    }

    private fun recall(ask: GlyphAsk) {
        val held = ask.copy(scale = min(ask.scale, host.pictures.largestScale))
        val stamps = stamped[held] ?: return
        val glyphs = stamps.mapValues { (char, stamp) ->
            val picture = host.pictures.kept(stamp.key, painter = GlyphSlot(this, char)) ?: return
            Digit(stamp.line, picture.image)
        }
        front = Digits(held, glyphs)
    }

    suspend fun run() = coroutineScope {
        val printing = launch { follow() }
        released.first { it }
        printing.cancel()
    }

    private suspend fun follow() {
        combine(wanted.filterNotNull(), host.pictures.largestScales) { ask, largest -> ask.copy(scale = min(ask.scale, largest)) }
            .distinctUntilChanged()
            .collectLatest { ask ->
                val shown = front
                if (shown?.ask == ask) return@collectLatest
                if (shown != null) delay(SETTLE_MS)
                val next = print(ask)
                if (next != null) {
                    show(next)
                } else if (shown != null && (shown.ask.ink != ask.ink || shown.ask.size != ask.size)) {
                    show(null)
                }
                firstPicture?.arrived()
            }
    }

    private suspend fun print(ask: GlyphAsk): Digits? {
        val lines = ask.lines().takeIf { it.isNotEmpty() } ?: return null
        val stamps = withContext(CanvasDispatchers.digest) {
            lines.mapValues { (_, line) -> Stamp(line, CanvasKey(line.canvas, line.outlines, ask.ink.colors, ask.scale, host.build)) }
        }
        val glyphs = stamps.mapValues { (char, stamp) ->
            val slot = GlyphSlot(this, char)
            if (host.pictures.refusal(stamp.key, slot) != null) return null
            Digit(stamp.line, host.pictures.kept(stamp.key, slot)?.image ?: return null)
        }
        stamped[ask] = stamps
        return Digits(ask, glyphs)
    }

    private fun show(next: Digits?) {
        front = next
        arrived++
        val stamps = next?.let { stamped[it.ask] } ?: return
        stamps.forEach { (char, stamp) -> host.pictures.hold(GlyphSlot(this, char), listOf(stamp.key)) }
    }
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
