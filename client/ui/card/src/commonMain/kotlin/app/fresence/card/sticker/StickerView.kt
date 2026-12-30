package app.fresence.card.sticker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.tile.PolygonShape
import app.fresence.model.InkRgb
import app.fresence.model.STICKER_GRID
import app.fresence.model.Stroke
import app.fresence.model.isValid
import app.fresence.model.rgb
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
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.drawscope.Stroke as PenStroke

const val STICKER_INSET = 0.13f
const val STICKER_TEXT_SCALE = 1.1f
val StickerGap = 2.5.dp

private class StickerCut(silhouette: () -> Shape, val rim: (perCubic: Int) -> List<Offset>) {
    val silhouette: Shape by lazy(silhouette)
    val safe by lazy { StickerSafe(rim(SAFE_SAMPLES)) }
    val reach by lazy { reachOf(rim(SAFE_SAMPLES)) }
}

private fun polygonCut(draw: () -> RoundedPolygon): StickerCut {
    val polygon by lazy { draw().normalized() }
    return StickerCut({ PolygonShape(polygon) }) { polygon.rim(it) }
}

private fun tracedCut(trace: () -> List<Offset>): StickerCut {
    val outline by lazy(trace)
    return StickerCut({ OutlineShape(outline) }) { outline }
}

internal class OutlineShape(private val outline: List<Offset>) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Generic(
        Path().apply {
            outline.forEachIndexed { i, p ->
                if (i == 0) moveTo(p.x * size.width, p.y * size.height) else lineTo(p.x * size.width, p.y * size.height)
            }
            close()
        },
    )
}

internal fun RoundedPolygon.rim(perCubic: Int): List<Offset> = cubics.flatMap { c ->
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val StickerCuts: Map<StickerLook, StickerCut> = mapOf(
    StickerLook() to polygonCut { MaterialShapes.Cookie9Sided },
    StickerLook(StickerShape.STICKER_SHAPE_SNOWFLAKE) to
        polygonCut { upright(6, SNOWFLAKE_INNER, CornerRounding(SNOWFLAKE_OUTER_ROUNDING), CornerRounding(SNOWFLAKE_INNER_ROUNDING)) },
    StickerLook(StickerShape.STICKER_SHAPE_STAR) to
        polygonCut { upright(5, STAR_INNER, CornerRounding(STAR_OUTER_ROUNDING), CornerRounding(STAR_INNER_ROUNDING)) },
    StickerLook(StickerShape.STICKER_SHAPE_BAUBLE) to polygonCut { bauble() },
    StickerLook(mechanic = StickerMechanic.EXCHANGE) to tracedCut(::exchangeOutline),
)

enum class StickerMechanic { EXCHANGE }

data class StickerLook(val shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, val mechanic: StickerMechanic? = null)

val StickerLooks: List<StickerLook> = StickerCuts.keys.toList()

fun stickerLook(shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): StickerLook = when {
    mechanic != null -> StickerLook(mechanic = mechanic)
    else -> StickerLook(shape).takeIf { it in StickerCuts } ?: StickerLook()
}

fun stickerSafe(shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED): StickerSafe = StickerCuts.getValue(stickerLook(shape)).safe

// What v0.30 draws for a plain sticker of each paper, where it differs from the plain silhouette.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val OlderPaperCuts: Map<Paper, StickerCut> = mapOf(
    Paper.PAPER_PINK to polygonCut { MaterialShapes.Clover4Leaf },
    Paper.PAPER_BLUE to polygonCut { MaterialShapes.SoftBurst },
    Paper.PAPER_GREEN to polygonCut { MaterialShapes.Arch },
)

private val OlderPaperWords: Map<Paper, Lazy<StickerSafe>> = OlderPaperCuts.mapValues { (_, older) -> lazy { stickerSafe() within older.safe } }

internal fun wordsSafe(paper: Paper, shape: StickerShape): StickerSafe =
    OlderPaperWords[paper]?.takeIf { stickerLook(shape) == StickerLook() }?.value ?: stickerSafe(shape)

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

fun stickerShape(shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, mechanic: StickerMechanic? = null): Shape =
    StickerCuts.getValue(stickerLook(shape, mechanic)).silhouette

fun stickerRim(shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED, perCubic: Int = RIM_SAMPLES, mechanic: StickerMechanic? = null): List<Offset> =
    StickerCuts.getValue(stickerLook(shape, mechanic)).rim(perCubic)

internal fun stickerReach(shape: StickerShape, mechanic: StickerMechanic?): FloatArray = StickerCuts.getValue(stickerLook(shape, mechanic)).reach

val StickerTilts = listOf(-4.5f, 3.5f, -2.5f, 5f)

private val Papers = mapOf(
    Paper.PAPER_YELLOW to Color(0xFFFFF4B0),
    Paper.PAPER_PINK to Color(0xFFFFD0DC),
    Paper.PAPER_BLUE to Color(0xFFB3DCFF),
    Paper.PAPER_GREEN to Color(0xFFA4DD98),
)

private fun opaque(rgb: Int) = Color(0xFF000000.toInt() or rgb)

private val Inks = InkRgb.mapValues { opaque(it.value) }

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

fun inkColor(ink: Ink, rgb: Int? = null): Color = rgb?.let(::opaque) ?: Inks[ink] ?: Color.Transparent

@Composable
fun paperInk(ink: Ink, paper: Paper, rgb: Int? = null): Color {
    val scheme = tonalScheme()
    if (rgb != null || ink != Ink.INK_BLACK || scheme == null) return inkColor(ink, rgb)
    return tonalRole(paper, scheme, MaterialTheme.colorScheme.surface.luminance() < HALF_LUMINANCE).second
}

private const val HALF_LUMINANCE = 0.5f
private const val DARK_SHADOW_ALPHA = 0.75f
private const val LIGHT_SHADOW_ALPHA = 0.5f
private val PaperShadowDrop = 0.4.dp
private const val PAPER_SHADOW_BODY = 0.5f
private val PaperShadowRadius = 1.2.dp
private val PaperShadowBleed = 4.dp
private const val SKIA_SIGMA_PER_RADIUS = 0.57735f
private const val SKIA_SIGMA_BIAS_PX = 0.5f
private val PaperShadowRings = listOf(0.66f to 0.24f, 1.27f to 0.12f, 1.93f to 0.06f)
private const val DARK_DIM = 0.06f
private const val LIGHT_TONE = 0.04f
private const val MONO_CHROMA = 0.06f
private const val TINT_CHROMA = 0.02f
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

@Composable
fun stickerFont(): FontFamily = MaterialTheme.typography.bodyLarge.fontFamily ?: FontFamily.Default

sealed interface StickerMark {
    val ink: Ink
    val rgb: Int?

    class Lines(override val ink: Ink, val strokes: List<Stroke>, override val rgb: Int? = null) : StickerMark

    class Words(override val ink: Ink, val text: StickerText, override val rgb: Int? = null) : StickerMark
}

class StickerArt(
    val paper: Paper,
    val marks: List<StickerMark>,
    val shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED,
    val ownerMarks: Int = 0,
    val exchange: ExchangeFace? = null,
) {
    val mechanic: StickerMechanic? get() = StickerMechanic.EXCHANGE.takeIf { exchange != null }

    val replay by lazy(LazyThreadSafetyMode.NONE) { InkReplay(marks, ownerMarks) }
}

fun stickerArt(sticker: Sticker, exchange: ExchangeFace? = null): StickerArt? {
    if (!sticker.isValid()) return null
    return StickerArt(sticker.paper, sticker.items.mapNotNull(::stickerMark), sticker.shape, sticker.owner_items, exchange)
}

fun stickerMark(item: StickerItem): StickerMark? {
    val strokes = item.strokes
    val text = item.text
    return when {
        strokes != null -> unpackStrokes(strokes)?.let { StickerMark.Lines(item.ink, it, item.rgb) }
        text != null -> StickerMark.Words(item.ink, text, item.rgb)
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
    drawn: () -> Float = { 1f },
    extra: DrawScope.(Rect) -> Unit = {},
) {
    val paper = tonedPaper(art.paper)
    val shape = stickerShape(art.shape, art.mechanic)
    val shadow = paperShadowAlpha()
    val marks = paperMarks(art, drawn)
    val cast = if (shadowed) modifier.paperShadow(shape) { shadow } else modifier
    Canvas(if (described) cast.semantics { contentDescription = stickerDescription(art, byline) } else cast) {
        val square = stickerSquare(size.width, size.height).inset()
        drawPaperBody(shape, paper) {
            marks(square)
        }
        extra(square)
    }
}

@Composable
internal fun paperMarks(art: StickerArt, drawn: () -> Float = { 1f }): DrawScope.(Rect) -> Unit {
    val face = art.exchange?.let { exchangeArt(art, it, drawn) } ?: return artMarks(art, drawn)
    return { face() }
}

@Composable
fun paperShadowAlpha(): Float = if (MaterialTheme.colorScheme.surface.luminance() < HALF_LUMINANCE) DARK_SHADOW_ALPHA else LIGHT_SHADOW_ALPHA

// Not Modifier.dropShadow: on Android it blurs a bitmap on the main thread for every new size, so a note that grows
// rebuilds it each frame. Soft rings at multiples of the sigma Skia derives from that blur radius stand in for its
// Gaussian falloff and cost a few path strokes.
fun Modifier.paperShadow(shape: Shape, alpha: () -> Float): Modifier = drawWithCache {
    val cast = shadowCast(shape)
    onDrawBehind { cast(alpha()) }
}

// The render thread strokes a path again for every frame of the window; a layer of its own strokes a note at rest once.
fun Modifier.restingPaperShadow(shape: Shape, alpha: Float): Modifier = drawWithCache {
    val cast = shadowCast(shape)
    val bleed = PaperShadowBleed.toPx()
    val layer = obtainGraphicsLayer()
    layer.compositingStrategy = CompositingStrategy.Offscreen
    layer.record(size = Size(size.width + 2 * bleed, size.height + 2 * bleed).toIntSize()) { translate(bleed, bleed) { cast(alpha) } }
    onDrawBehind { translate(-bleed, -bleed) { drawLayer(layer) } }
}

private fun CacheDrawScope.shadowCast(shape: Shape): DrawScope.(Float) -> Unit {
    val outline = shape.createOutline(size, layoutDirection, this)
    val sigma = PaperShadowRadius.toPx() * SKIA_SIGMA_PER_RADIUS + SKIA_SIGMA_BIAS_PX
    val rings = PaperShadowRings.map { (sigmas, weight) -> PenStroke(sigmas * sigma * 2) to weight }
    val drop = PaperShadowDrop.toPx()
    return { shown ->
        if (shown > 0f) {
            translate(top = drop) {
                drawOutline(outline, Color.Black, alpha = shown * PAPER_SHADOW_BODY)
                rings.forEach { (pen, weight) -> drawOutline(outline, Color.Black, alpha = shown * weight, style = pen) }
            }
        }
    }
}

fun stickerDescription(art: StickerArt, byline: String?): String {
    val words = art.marks.mapNotNull { (it as? StickerMark.Words)?.text?.text?.trimEnd()?.replace('\n', ' ') }.joinToString(" ")
    return listOfNotNull(words.ifBlank { null }, byline).joinToString(", ")
}

@Composable
fun artMarks(art: StickerArt, drawn: () -> Float = { 1f }): DrawScope.(Rect) -> Unit {
    val pen = rememberMarkPen()
    val inks = art.marks.map { it.ink }.distinct().associateWith { paperInk(it, art.paper) }
    return { square ->
        val ink = drawn()
        drawArt(art, square, pen, { art.replay.share(it, ink) }) { inks.getValue(it) }
    }
}

internal fun DrawScope.drawArt(art: StickerArt, square: Rect, pen: MarkPen, shareOf: (Int) -> Float = { 1f }, inkOf: (Ink) -> Color = ::inkColor) {
    val draw: DrawScope.() -> Unit = { drawMarks(art.marks, square, pen, stickerSafe(art.shape), shareOf, inkOf) }
    if (art.marks.none { it is StickerMark.Lines || it is StickerMark.Words && it.text.laidByWriter }) return draw()
    val edge = Path()
    edge.addOutline(stickerShape(art.shape).createOutline(size, layoutDirection, this))
    clipPath(edge, block = draw)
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
    pen: MarkPen,
    safe: StickerSafe? = null,
    shareOf: (Int) -> Float = { 1f },
    inkOf: (Ink) -> Color = ::inkColor,
) {
    val unit = square.width / STICKER_GRID
    marks.forEachIndexed { i, mark ->
        val color = mark.rgb?.let(::opaque) ?: inkOf(mark.ink)
        val share = shareOf(i)
        when (mark) {
            is StickerMark.Lines -> drawStrokes(mark.strokes, color, square, unit, share)
            is StickerMark.Words -> drawWords(mark.text, color, square, pen, safe, share)
        }
    }
}

fun stickerCanvas(inset: Rect): Rect = inset.inflate(inset.width * STICKER_INSET / (1f - 2f * STICKER_INSET))

fun DrawScope.drawStroke(stroke: Stroke, color: Color, square: Rect, unit: Float, share: Float = 1f) {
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
    drawPath(path.upTo(share), color, style = pen)
}
