package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.media.art
import app.fresence.card.sky.at
import app.fresence.model.STICKER_GRID
import app.fresence.model.Stroke
import app.fresence.model.isValid
import app.fresence.model.unpackStrokes
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerShape
import fresence.content.v1.StickerText
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import androidx.compose.ui.graphics.drawscope.Stroke as PenStroke

const val STICKER_INSET = 0.13f
const val STICKER_TEXT_SCALE = 1.1f
val StickerGap = 2.5.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val StickerPolygons: Map<StickerLook, RoundedPolygon> by lazy {
    val papers = mapOf(
        Paper.PAPER_YELLOW to MaterialShapes.Cookie9Sided,
        Paper.PAPER_PINK to MaterialShapes.Clover4Leaf,
        Paper.PAPER_BLUE to MaterialShapes.SoftBurst,
        Paper.PAPER_GREEN to MaterialShapes.Arch,
    ).mapKeys { StickerLook(it.key, StickerShape.STICKER_SHAPE_UNSPECIFIED) }
    val shapes = mapOf(
        StickerShape.STICKER_SHAPE_SNOWFLAKE to upright(6, SNOWFLAKE_INNER, CornerRounding(SNOWFLAKE_OUTER_ROUNDING), CornerRounding(SNOWFLAKE_INNER_ROUNDING)),
        StickerShape.STICKER_SHAPE_STAR to upright(5, STAR_INNER, CornerRounding(STAR_OUTER_ROUNDING), CornerRounding(STAR_INNER_ROUNDING)),
        StickerShape.STICKER_SHAPE_BAUBLE to bauble(),
    ).mapKeys { StickerLook(Paper.PAPER_UNSPECIFIED, it.key) }
    (papers + shapes).mapValues { it.value.normalized() }
}

private val StickerSilhouettes: Map<StickerLook, Shape> by lazy { StickerPolygons.mapValues { PolygonShape(it.value) } }

private val StickerSafes: Map<StickerLook, StickerSafe> by lazy {
    StickerPolygons.keys.associateWith { StickerSafe(stickerRim(it.paper, it.shape, SAFE_SAMPLES)) }
}

data class StickerLook(val paper: Paper, val shape: StickerShape)

val StickerLooks: List<StickerLook> by lazy { StickerPolygons.keys.toList() }

fun stickerLook(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): StickerLook =
    StickerLook(Paper.PAPER_UNSPECIFIED, shape).takeIf { it in StickerPolygons } ?: StickerLook(paper, StickerShape.STICKER_SHAPE_UNSPECIFIED)

fun stickerSafe(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): StickerSafe? = StickerSafes[stickerLook(paper, shape)]

private fun upright(points: Int, inner: Float, outer: CornerRounding, notch: CornerRounding): RoundedPolygon {
    val vertices = FloatArray(points * 4)
    repeat(points * 2) { k ->
        val angle = -PI / 2 + k * PI / points
        val radius = if (k % 2 == 0) 1f else inner
        vertices[k * 2] = (cos(angle) * radius).toFloat()
        vertices[k * 2 + 1] = (sin(angle) * radius).toFloat()
    }
    return RoundedPolygon(vertices, perVertexRounding = List(points * 2) { if (it % 2 == 0) outer else notch })
}

private fun bauble(): RoundedPolygon {
    val ball = (0..BAUBLE_BALL_STEPS).map { step ->
        val angle = (-90 + BAUBLE_GAP_DEGREES + step * (360 - 2 * BAUBLE_GAP_DEGREES) / BAUBLE_BALL_STEPS.toDouble()) * PI / 180
        (cos(angle) * BAUBLE_BALL_RADIUS).toFloat() to (BAUBLE_BALL_CENTER + sin(angle) * BAUBLE_BALL_RADIUS).toFloat()
    }
    val cap = listOf(-BAUBLE_CAP_HALF to BAUBLE_CAP_TOP, BAUBLE_CAP_HALF to BAUBLE_CAP_TOP)
    val roundings = ball.map { CornerRounding.Unrounded } + cap.map { CornerRounding(BAUBLE_CAP_ROUNDING) }
    return RoundedPolygon((ball + cap).flatMap { listOf(it.first, it.second) }.toFloatArray(), perVertexRounding = roundings)
}

class FitLine(val topLeft: Offset, val scale: Float)

class StickerSafe(rim: List<Offset>) {
    private val left = FloatArray(SAFE_ROWS + 1)
    private val right = FloatArray(SAFE_ROWS + 1)

    init {
        for (i in 0..SAFE_ROWS) {
            val y = i / SAFE_ROWS.toFloat()
            var l = Float.NEGATIVE_INFINITY
            var r = Float.POSITIVE_INFINITY
            var crossedLeft = 0
            rim.indices.forEach { k ->
                val a = rim[k]
                val b = rim[(k + 1) % rim.size]
                if ((a.y <= y) == (b.y <= y)) return@forEach
                val x = a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x)
                if (x < 0.5f) {
                    crossedLeft++
                    l = maxOf(l, x)
                } else {
                    r = minOf(r, x)
                }
            }
            val inside = crossedLeft % 2 == 1 && l.isFinite() && r.isFinite()
            left[i] = if (inside) l else 1f
            right[i] = if (inside) r else 0f
        }
    }

    fun span(top: Float, bottom: Float): Pair<Float, Float> {
        if (top < 0f || bottom > 1f) return 1f to 0f
        val from = floor(top * SAFE_ROWS).toInt()
        val to = ceil(bottom * SAFE_ROWS).toInt()
        var l = 0f
        var r = 1f
        for (i in from..to) {
            l = maxOf(l, left[i])
            r = minOf(r, right[i])
        }
        return l to r
    }

    fun fit(at: Offset, ink: List<Rect>, tilt: Float, margin: Float): FitLine =
        inPlace(at, ink, tilt, margin) ?: moved(at, ink, tilt, margin, FIT_SHRINK, FIT_MOVES) ?: centred(ink)

    fun inPlace(at: Offset, ink: List<Rect>, tilt: Float, margin: Float): FitLine? {
        val place = placer(at, ink, tilt, margin)
        return scales(1f).filter { it >= FIT_SHRINK - FIT_SLACK }.firstNotNullOfOrNull { place(at.y, it) }
    }

    fun moved(at: Offset, ink: List<Rect>, tilt: Float, margin: Float, from: Float, moves: Int): FitLine? {
        val place = placer(at, ink, tilt, margin)
        val widest = (0..SAFE_ROWS).maxOf { right[it] - left[it] } - 2f * margin
        val wide = ink.maxOf { it.right } - ink.minOf { it.left }
        scales(minOf(from, widest / wide)).forEach { scale ->
            for (step in 0..moves) {
                for (sign in if (step == 0) intArrayOf(1) else intArrayOf(-1, 1)) {
                    place(at.y + sign * step * FIT_MOVE, scale)?.let { return it }
                }
            }
        }
        return null
    }

    fun centred(ink: List<Rect>): FitLine {
        val bounds = Rect(ink.minOf { it.left }, ink.minOf { it.top }, ink.maxOf { it.right }, ink.maxOf { it.bottom })
        return FitLine(Offset(0.5f, 0.5f) - bounds.center * FIT_MIN, FIT_MIN)
    }

    private fun scales(from: Float): List<Float> {
        val top = FIT_MIN + floor((from - FIT_MIN + FIT_SLACK) / FIT_STEP) * FIT_STEP
        return generateSequence(top) { it - FIT_STEP }.takeWhile { it >= FIT_MIN - FIT_SLACK }.toList()
    }

    private fun placer(at: Offset, ink: List<Rect>, tilt: Float, margin: Float): (Float, Float) -> FitLine? {
        val turn = tilt * PI / 180.0
        val cos = cos(turn).toFloat()
        val sin = sin(turn).toFloat()
        val edge = ink.flatMap { box ->
            val across = ceil(box.width / FIT_SAMPLE).toInt().coerceAtLeast(1)
            val down = ceil(box.height / FIT_SAMPLE).toInt().coerceAtLeast(1)
            (0..across).flatMap { i ->
                val x = box.left + box.width * i / across
                listOf(Offset(x, box.top), Offset(x, box.bottom))
            } + (1 until down).flatMap { i ->
                val y = box.top + box.height * i / down
                listOf(Offset(box.left, y), Offset(box.right, y))
            }
        }
        return place@{ y, scale ->
            var lo = Float.NEGATIVE_INFINITY
            var hi = Float.POSITIVE_INFINITY
            for (point in edge) {
                val dx = point.x * scale
                val dy = point.y * scale
                val px = dx * cos - dy * sin
                val py = y + dx * sin + dy * cos
                val (l, r) = span(py - margin, py + margin)
                lo = maxOf(lo, l + margin - px)
                hi = minOf(hi, r - margin - px)
                if (lo > hi) return@place null
            }
            FitLine(Offset(at.x.coerceIn(lo, hi), y), scale)
        }
    }
}

fun stickerShape(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): Shape = StickerSilhouettes.getValue(stickerLook(paper, shape))

fun stickerRim(paper: Paper, shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, perCubic: Int = RIM_SAMPLES): List<Offset> =
    StickerPolygons.getValue(stickerLook(paper, shape)).cubics.flatMap { c ->
        (0 until perCubic).map {
            val t = it / perCubic.toFloat()
            val m = 1f - t
            val a = m * m * m
            val b = 3f * m * m * t
            val d = 3f * m * t * t
            val e = t * t * t
            Offset(
                a * c.anchor0X + b * c.control0X + d * c.control1X + e * c.anchor1X,
                a * c.anchor0Y + b * c.control0Y + d * c.control1Y + e * c.anchor1Y,
            )
        }
    }

val StickerTilts = listOf(-4.5f, 3.5f, -2.5f, 5f)

private val Papers = mapOf(
    Paper.PAPER_YELLOW to Color(0xFFFFF4B0),
    Paper.PAPER_PINK to Color(0xFFFFD0DC),
    Paper.PAPER_BLUE to Color(0xFFB3DCFF),
    Paper.PAPER_GREEN to Color(0xFFA4DD98),
)

private val Inks = mapOf(
    Ink.INK_BLACK to Color(0xFF202124),
    Ink.INK_BLUE to Color(0xFF1A62D6),
    Ink.INK_RED to Color(0xFFD32F2F),
    Ink.INK_GREEN to Color(0xFF1E8E3E),
)

val StickerPapers: List<Paper> = Papers.keys.toList()
val StickerInks: List<Ink> = Inks.keys.toList()

fun paperColor(paper: Paper): Color = Papers[paper] ?: Color.Transparent

private fun Color.chroma(): Float = maxOf(red, green, blue) - minOf(red, green, blue)

@Composable
private fun tonalScheme(): ColorScheme? {
    val colors = MaterialTheme.colorScheme
    val chroma = colors.primary.chroma()
    if (chroma >= MONO_CHROMA) return colors
    if (chroma < TINT_CHROMA) return null
    val dark = colors.surface.luminance() < HALF_LUMINANCE
    return remember(colors.primary, dark) { dynamicColorScheme(seedColor = colors.primary, isDark = dark, style = PaletteStyle.TonalSpot) }
}

@Composable
fun tonedPaper(paper: Paper): Color {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < HALF_LUMINANCE
    tonalScheme()?.let { return tonalRole(paper, it, dark).first }
    return lerp(paperColor(paper), if (dark) colors.surface else colors.primary, if (dark) DARK_DIM else LIGHT_TONE)
}

private fun tonalRole(paper: Paper, colors: ColorScheme, dark: Boolean): Pair<Color, Color> = when (paper) {
    Paper.PAPER_YELLOW -> if (dark) colors.tertiary to colors.onTertiary else colors.tertiaryContainer to colors.onTertiaryContainer
    Paper.PAPER_PINK -> if (dark) colors.primary to colors.onPrimary else colors.primaryContainer to colors.onPrimaryContainer
    Paper.PAPER_BLUE -> if (dark) {
        lerp(colors.secondary, colors.surface, DARK_BLUE_MIX) to colors.onSurface
    } else {
        colors.secondaryContainer to colors.onSecondaryContainer
    }
    else -> if (dark) colors.onSurfaceVariant to colors.surface else lerp(colors.primaryContainer, colors.tertiaryContainer, 0.5f) to colors.onSurface
}

private const val DARK_BLUE_MIX = 0.35f

fun inkColor(ink: Ink): Color = Inks[ink] ?: Color.Transparent

@Composable
fun paperInk(ink: Ink, paper: Paper): Color {
    val scheme = tonalScheme()
    if (ink != Ink.INK_BLACK || scheme == null) return inkColor(ink)
    return tonalRole(paper, scheme, MaterialTheme.colorScheme.surface.luminance() < HALF_LUMINANCE).second
}

private const val HALF_LUMINANCE = 0.5f
private const val DARK_SHADOW_ALPHA = 0.75f
private const val LIGHT_SHADOW_ALPHA = 0.5f
private val PaperShadowDrop = 0.4.dp
private const val PAPER_SHADOW_BODY = 0.5f
private val PaperShadowRadius = 1.2.dp
private const val SKIA_SIGMA_PER_RADIUS = 0.57735f
private const val SKIA_SIGMA_BIAS_PX = 0.5f
private val PaperShadowRings = listOf(0.66f to 0.24f, 1.27f to 0.12f, 1.93f to 0.06f)
private const val DARK_DIM = 0.06f
private const val LIGHT_TONE = 0.04f
private const val MONO_CHROMA = 0.06f
private const val TINT_CHROMA = 0.02f
private const val LINE_HEIGHT_PER_EM = 1.25f
private const val RIM_SAMPLES = 12
private const val SNOWFLAKE_INNER = 0.42f
private const val SNOWFLAKE_OUTER_ROUNDING = 0.16f
private const val SNOWFLAKE_INNER_ROUNDING = 0.06f
private const val STAR_INNER = 0.5f
private const val STAR_OUTER_ROUNDING = 0.16f
private const val STAR_INNER_ROUNDING = 0.08f
private const val BAUBLE_CAP_HALF = 0.2f
private const val BAUBLE_CAP_TOP = -0.98f
private const val BAUBLE_CAP_ROUNDING = 0.1f
private const val BAUBLE_BALL_RADIUS = 0.82f
private const val BAUBLE_BALL_CENTER = 0.14f
private const val BAUBLE_GAP_DEGREES = 16
private const val BAUBLE_BALL_STEPS = 64
private const val SAFE_SAMPLES = 24
private const val SAFE_ROWS = 200
private const val FIT_MIN = 0.4f
private const val FIT_STEP = 0.025f
const val FIT_SHRINK = 0.8f
private const val FIT_SLACK = 1e-4f
private const val FIT_SAMPLE = 0.02f
private const val INK_ASCENT = 0.76f
private const val INK_BASE = 0.03f
private const val INK_DESCENT = 0.24f
private const val DESCENDERS = "gjpqyQ,;()[]{}|/@_руфдщцДЦЩ"
private const val FIT_MOVE = 0.005f
private const val FIT_MOVES = 24
private const val FIT_EDGE = 0.015f
private const val WRAP_LINES = 3
private const val WRAP_MOVES = 80
private const val WRAP_GAIN = 1.15f

@Composable
fun stickerFont(): FontFamily = MaterialTheme.typography.bodyLarge.fontFamily ?: FontFamily.Default

sealed interface StickerMark {
    val ink: Ink

    class Lines(override val ink: Ink, val strokes: List<Stroke>) : StickerMark

    class Words(override val ink: Ink, val text: StickerText) : StickerMark
}

class StickerArt(val paper: Paper, val marks: List<StickerMark>, val shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED)

fun stickerArt(sticker: Sticker): StickerArt? {
    if (!sticker.isValid()) return null
    return StickerArt(sticker.paper, sticker.items.mapNotNull(::stickerMark), sticker.shape)
}

fun stickerMark(item: StickerItem): StickerMark? {
    val strokes = item.strokes
    val text = item.text
    return when {
        strokes != null -> unpackStrokes(strokes)?.let { StickerMark.Lines(item.ink, it) }
        text != null -> StickerMark.Words(item.ink, text)
        else -> null
    }
}

fun stickerSquare(width: Float, height: Float): Rect {
    val side = minOf(width, height)
    return Rect(Offset((width - side) / 2, (height - side) / 2), Size(side, side))
}

@Composable
fun StickerView(sticker: Sticker, modifier: Modifier = Modifier, byline: String? = null, shadowed: Boolean = true) {
    val art = remember(sticker) { stickerArt(sticker) }
    if (art == null) {
        Box(modifier)
        return
    }
    StickerPaper(art, modifier, byline, shadowed)
}

@Composable
fun StickerPaper(
    art: StickerArt,
    modifier: Modifier = Modifier,
    byline: String? = null,
    shadowed: Boolean = true,
    described: Boolean = true,
    extra: DrawScope.(Rect) -> Unit = {},
) {
    val paper = tonedPaper(art.paper)
    val shape = stickerShape(art.paper, art.shape)
    val shadow = paperShadowAlpha()
    val marks = artMarks(art)
    val cast = if (shadowed) modifier.paperShadow(shape) { shadow } else modifier
    Canvas(if (described) cast.semantics { contentDescription = stickerDescription(art, byline) } else cast) {
        val square = stickerSquare(size.width, size.height).inset()
        drawPaperBody(shape, paper) { marks(square) }
        extra(square)
    }
}

@Composable
fun paperShadowAlpha(): Float = if (MaterialTheme.colorScheme.surface.luminance() < HALF_LUMINANCE) DARK_SHADOW_ALPHA else LIGHT_SHADOW_ALPHA

// Not Modifier.dropShadow: on Android it blurs a bitmap on the main thread for every new size, so a note that grows
// rebuilds it each frame. Soft rings at multiples of the sigma Skia derives from that blur radius stand in for its
// Gaussian falloff and cost a few path strokes.
fun Modifier.paperShadow(shape: Shape, alpha: () -> Float): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val sigma = PaperShadowRadius.toPx() * SKIA_SIGMA_PER_RADIUS + SKIA_SIGMA_BIAS_PX
    val rings = PaperShadowRings.map { (sigmas, weight) -> PenStroke(sigmas * sigma * 2) to weight }
    val drop = PaperShadowDrop.toPx()
    onDrawBehind {
        val shown = alpha()
        if (shown > 0f) {
            translate(top = drop) {
                drawOutline(outline, Color.Black, alpha = shown * PAPER_SHADOW_BODY)
                rings.forEach { (pen, weight) -> drawOutline(outline, Color.Black, alpha = shown * weight, style = pen) }
            }
        }
    }
}

fun stickerDescription(art: StickerArt, byline: String?): String {
    val words = art.marks.mapNotNull { (it as? StickerMark.Words)?.text?.text }.joinToString(" ")
    return listOfNotNull(words.ifBlank { null }, byline).joinToString(", ")
}

@Composable
fun artMarks(art: StickerArt): DrawScope.(Rect) -> Unit {
    val measurer = rememberTextMeasurer()
    val font = stickerFont()
    val inks = art.marks.map { it.ink }.distinct().associateWith { paperInk(it, art.paper) }
    val drawn = art.marks.any { it is StickerMark.Lines }
    val shape = stickerShape(art.paper, art.shape)
    return { square ->
        val draw: DrawScope.() -> Unit = { drawMarks(art.marks, square, measurer, font, stickerSafe(art.paper, art.shape)) { inks.getValue(it) } }
        if (drawn) {
            val edge = Path()
            edge.addOutline(shape.createOutline(size, layoutDirection, this))
            clipPath(edge, block = draw)
        } else {
            draw()
        }
    }
}

fun Rect.inset(): Rect = deflate(width * STICKER_INSET)

// The paper is its own silhouette, so no caller needs a path clip: an anti-aliased path clip is a mask Skia rasterizes
// on the CPU and uploads as a texture every frame its size or transform changes.
fun DrawScope.drawPaperBody(shape: Shape, fill: Color, content: DrawScope.() -> Unit) {
    drawSilhouette(shape.createOutline(size, layoutDirection, this), fill)
    content()
}

// An aliased fill is tessellated on the GPU; the thin anti-aliased stroke over its edge smooths the stair steps.
fun DrawScope.drawSilhouette(outline: Outline, fill: Color) {
    drawIntoCanvas {
        it.drawOutline(
            outline,
            Paint().apply {
                color = fill
                isAntiAlias = false
            },
        )
    }
    drawOutline(outline, fill, style = PenStroke(SILHOUETTE_EDGE_PX))
}

private const val SILHOUETTE_EDGE_PX = 1.5f

fun DrawScope.drawMarks(
    marks: List<StickerMark>,
    square: Rect,
    measurer: TextMeasurer,
    font: FontFamily,
    safe: StickerSafe? = null,
    inkOf: (Ink) -> Color = ::inkColor,
) {
    val unit = square.width / STICKER_GRID
    marks.forEach { mark ->
        val color = inkOf(mark.ink)
        when (mark) {
            is StickerMark.Lines -> mark.strokes.forEach { drawStroke(it, color, square, unit) }
            is StickerMark.Words -> drawWords(mark.text, color, square, unit, measurer, font, safe)
        }
    }
}

fun stickerCanvas(inset: Rect): Rect = inset.inflate(inset.width * STICKER_INSET / (1f - 2f * STICKER_INSET))

private fun DrawScope.drawWords(text: StickerText, color: Color, square: Rect, unit: Float, measurer: TextMeasurer, font: FontFamily, safe: StickerSafe?) {
    val at = square.topLeft + Offset(text.x * unit, text.y * unit)
    val size = text.size * unit * STICKER_TEXT_SCALE / LINE_HEIGHT_PER_EM
    fun style(px: Float) = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = px.toSp(), color = color)
    fun line(px: Float) = measurer.measure(text.text, style(px), softWrap = false, maxLines = 1)
    val full = line(size)
    if (safe == null) {
        rotate(text.tilt.toFloat(), at) { drawText(full, topLeft = at) }
        return
    }
    val canvas = stickerCanvas(square)
    val side = canvas.width
    val typed = (at - canvas.topLeft) / side
    val margin = StickerGap.toPx() / side + FIT_EDGE
    val tilt = text.tilt.toFloat()
    fun ink(layout: TextLayoutResult): List<Rect> {
        val chars = layout.layoutInput.text.text
        return chars.indices.filterNot { chars[it].isWhitespace() }.map { i ->
            val box = layout.getBoundingBox(i)
            val baseline = layout.getLineBaseline(layout.getLineForOffset(i))
            val below = if (chars[i] in DESCENDERS || chars[i].isSurrogate()) INK_DESCENT else INK_BASE
            Rect(box.left / side, (baseline - INK_ASCENT * size) / side, box.right / side, (baseline + below * size) / side)
        }
    }
    val one = ink(full)
    if (one.isEmpty()) return
    val kept = safe.inPlace(typed, one, tilt, margin)
    val (lines, fit) = kept?.let { text.text to it } ?: wrapped(text.text, full, size, measurer, ::style, ::ink, safe, typed, tilt, margin)
        ?: (text.text to safe.centred(one))
    val layout = when {
        lines != text.text -> block(lines, size * fit.scale, measurer, ::style)
        fit.scale < 1f -> line(size * fit.scale)
        else -> full
    }
    val topLeft = if (fit.scale == 1f && fit.topLeft == typed) at else canvas.topLeft + fit.topLeft * side
    rotate(tilt, topLeft) { drawText(layout, topLeft = topLeft) }
}

private fun wrapped(
    text: String,
    full: TextLayoutResult,
    size: Float,
    measurer: TextMeasurer,
    style: (Float) -> TextStyle,
    ink: (TextLayoutResult) -> List<Rect>,
    safe: StickerSafe,
    typed: Offset,
    tilt: Float,
    margin: Float,
): Pair<String, FitLine>? {
    val single = safe.moved(typed, ink(full), tilt, margin, FIT_SHRINK, FIT_MOVES)?.let { text to it }
    return (2..WRAP_LINES).fold(single) { best, count ->
        val lines = splitLines(text, count, full) ?: return@fold best
        val fit = safe.moved(typed, ink(block(lines, size, measurer, style)), tilt, margin, 1f, WRAP_MOVES) ?: return@fold best
        if (best == null || fit.scale >= best.second.scale * WRAP_GAIN) lines to fit else best
    }
}

private fun block(lines: String, px: Float, measurer: TextMeasurer, style: (Float) -> TextStyle): TextLayoutResult {
    val left = measurer.measure(lines, style(px), softWrap = false)
    return measurer.measure(lines, style(px).copy(textAlign = TextAlign.Center), softWrap = false, constraints = Constraints.fixedWidth(left.size.width))
}

fun splitLines(text: String, count: Int, layout: TextLayoutResult): String? {
    val words = Regex("\\S+").findAll(text).map { it.range }.toList()
    if (words.size < count) return null
    fun wide(from: Int, to: Int) = layout.getBoundingBox(words[to].last).right - layout.getBoundingBox(words[from].first).left
    fun cuts(from: Int, left: Int): Pair<Float, List<Int>> {
        if (left == 1) return wide(from, words.lastIndex) to emptyList()
        return (from + 1..words.size - left + 1).map { cut ->
            val (rest, more) = cuts(cut, left - 1)
            maxOf(wide(from, cut - 1), rest) to listOf(cut) + more
        }.minBy { it.first }
    }
    val starts = listOf(0) + cuts(0, count).second
    return starts.indices.joinToString("\n") { i ->
        val end = if (i == starts.lastIndex) words.lastIndex else starts[i + 1] - 1
        text.substring(words[starts[i]].first, words[end].last + 1)
    }
}

fun DrawScope.drawStroke(stroke: Stroke, color: Color, square: Rect, unit: Float) {
    val first = stroke.points.first()
    val pen = PenStroke(stroke.width * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (stroke.points.size == 1) {
        drawCircle(color, pen.width / 2, square.topLeft + Offset(first.x * unit, first.y * unit))
        return
    }
    val points = stroke.points.map { square.topLeft + Offset(it.x * unit, it.y * unit) }
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        points.zipWithNext().dropLast(1).forEach { (control, next) ->
            val mid = (control + next) / 2f
            quadraticTo(control.x, control.y, mid.x, mid.y)
        }
        lineTo(points.last().x, points.last().y)
    }
    drawPath(path, color, style = pen)
}
