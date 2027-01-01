package app.fresence.card.scene

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import app.fresence.uikit.resources.Res
import fresence.content.v1.CanvasAlign
import fresence.content.v1.CanvasBackdrop
import fresence.content.v1.CanvasBase
import fresence.content.v1.CanvasBitmap
import fresence.content.v1.CanvasBlend
import fresence.content.v1.CanvasCap
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasEffects
import fresence.content.v1.CanvasGradient
import fresence.content.v1.CanvasGroup
import fresence.content.v1.CanvasJoin
import fresence.content.v1.CanvasLayer
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasShade
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasText
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

// A mask blur is drawn on a canvas scaled so that its sigma is this many units: the least sigma of [radiusOf] never shows.
private const val MASK_SIGMA = 8f
private const val LEAST_SEEN_SIGMA = 0.1f

private const val GRAIN_PIXELS_OVER_COVERED = 2f
private const val LEAST_GRAIN_PIXELS = 4096f
private const val MIXED_STOPS = 8
private const val FULL_TURN = 360f
private const val OPAQUE = 0xFF
private const val RGB = 0xFFFFFF
private const val ASSETS = "android_asset/"
private const val CONTENT = 0
private const val MASK = 1

private val Luma = ColorMatrixColorFilter(
    floatArrayOf(
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    ),
)

private object CanvasTypefaces {
    private val faces = ConcurrentHashMap<CanvasFace, Typeface>()

    fun of(face: CanvasFace, assets: AssetManager): Typeface = faces.computeIfAbsent(face) {
        if (face.ofPack) ofPack(face) else ofApp(face, assets)
    }

    private fun ofApp(face: CanvasFace, assets: AssetManager): Typeface {
        val builder = Typeface.Builder(assets, Res.getUri("font/${face.file}.ttf").substringAfter(ASSETS))
        if (face.axes.isNotEmpty()) builder.setFontVariationSettings(face.variations())
        return checkNotNull(builder.build()) { "cannot read the font ${face.file}" }
    }

    private fun ofPack(face: CanvasFace): Typeface {
        val bytes = face.packBytes()
        val buffer = ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { rewind() }
        val builder = Font.Builder(buffer)
        if (face.axes.isNotEmpty()) builder.setFontVariationSettings(face.variations())
        return Typeface.CustomFallbackBuilder(FontFamily.Builder(builder.build()).build()).build()
    }

    private fun CanvasFace.variations() = axes.entries.joinToString { (axis, value) -> "'$axis' $value" }
}

/** The picture is a hardware bitmap: the layers of a list are drawn on the GPU. A lens bends from Android 13 on. */
class AndroidCanvasReplayer(private val assets: AssetManager) : CanvasReplayer {
    override fun replay(drawing: CanvasDrawing, colors: ColorScheme): ImageBitmap =
        onGpu(drawing.width, drawing.height, Bitmap.Config.HARDWARE, AndroidReplay(drawing, colors, assets)::draw).asImageBitmap()
}

/** Commands with a surface of their own: a backdrop inside sees [start] and what this list has drawn before it. Keys are ways to a command. */
private class Scope(val ops: List<CanvasOp>, val place: CanvasPlace, val start: Recorded? = null) {
    val behind = HashMap<List<Int>, Recorded?>()
    val softened = HashMap<List<Int>, Recorded>()
    val inner = HashMap<List<Int>, Scope>()
}

private data class PatternKey(val pattern: CanvasPattern, val across: Int, val down: Int)

private class Source(
    private val argb: Int,
    private val shader: Shader? = null,
    private val local: Matrix = Matrix(),
    private val smooth: Boolean = true,
    private val filter: (shade: Int?) -> ColorFilter? = { shade -> shade?.let { BlendModeColorFilter(it, BlendMode.SRC_IN) } },
) {
    fun dress(paint: Paint, scale: Float, shade: Int?) {
        paint.color = argb
        paint.isFilterBitmap = smooth
        paint.colorFilter = filter(shade)
        shader?.setLocalMatrix(Matrix(local).apply { postScale(scale, scale) })
        paint.shader = shader
    }
}

/** [draw] multiplies its coordinates by the scale it gets. Without a [box] only the clip tells what is covered. */
private class Shape(val box: RectF?, val letters: Paint? = null, val draw: (Canvas, Paint, Float) -> Unit)

private fun shapeOf(path: Path, width: Float = 0f) = Shape(path.box().apply { inset(-width, -width) }) { canvas, paint, scale ->
    canvas.drawPath(if (scale == 1f) path else path.scaled(scale), paint)
}

private fun Path.scaled(scale: Float): Path = Path().also { transform(Matrix().apply { setScale(scale, scale) }, it) }

@Suppress("TooManyFunctions")
private class AndroidReplay(private val drawing: CanvasDrawing, private val colors: ColorScheme, private val assets: AssetManager) {
    private val patterns = HashMap<PatternKey, BitmapShader>()
    private val grain = GrainFields()
    private val nodes = CanvasNodes(drawing.width, drawing.height)

    fun draw(canvas: Canvas) {
        val matrix = Matrix().apply { setScale(drawing.scale, drawing.scale) }
        canvas.playFromPixels(Scope(drawing.canvas.ops, CanvasPlace.whole(matrix, drawing.width, drawing.height)))
    }

    private fun Canvas.playFromPixels(scope: Scope, until: List<Int>? = null) = kept {
        concat(scope.place.matrix)
        play(scope, until)
    }

    private fun Canvas.play(scope: Scope, until: List<Int>? = null) = kept {
        scope.start?.drawOn(this, scope.place)
        all(scope, scope.ops, scope.place, emptyList(), until)
    }

    /** [until] is the way from here to the command to stop before. */
    private fun Canvas.all(scope: Scope, ops: List<CanvasOp>, place: CanvasPlace, at: List<Int>, until: List<Int>? = null) {
        val stop = until?.first() ?: ops.size
        for (i in 0 until stop) one(scope, ops[i], place, at + i)
        val further = until?.drop(1)?.ifEmpty { null } ?: return
        group(scope, checkNotNull(ops[stop].group), place, at + stop, further)
    }

    private fun Canvas.one(scope: Scope, op: CanvasOp, place: CanvasPlace, at: List<Int>) {
        op.group?.let { return group(scope, it, place, at) }
        op.layer?.let { return layer(scope, it, place, at) }
        op.mask?.let { return mask(scope, it, place, at) }
        op.fill?.let { fill ->
            return ink(shapeOf(drawing.path(fill.outline, fill.even_odd).asAndroidPath()), fill.paint, fill.effects, place)
        }
        op.stroke?.let { return ink(shapeOf(path(it.outline), it.width), it.paint, it.effects, place, it) }
        op.ribbon?.let { return ink(shapeOf(drawing.ribbon(it).asAndroidPath()), it.paint, it.effects, place) }
        op.shade?.let { return shade(it, place) }
        op.text?.let { return if (it.path == null) words(it, place) else along(it, place) }
        op.bitmap?.let { return cells(it) }
        error("a command without a replay")
    }

    private fun path(index: Int): Path = drawing.path(index).asAndroidPath()

    private fun path(clip: CanvasClip): Path = drawing.path(clip.outline, clip.even_odd).asAndroidPath()

    private fun color(spec: String): Int = sceneColor(spec, colors).toArgb()

    private fun Canvas.clip(clip: CanvasClip?) {
        if (clip == null) return
        if (clip.out_) clipOutPath(path(clip)) else clipPath(path(clip))
    }

    private fun Canvas.group(scope: Scope, group: CanvasGroup, place: CanvasPlace, at: List<Int>, until: List<Int>? = null) {
        if (group.flat) return
        val inside = place.placed(group).takeIf { it.inverse != null }?.clipped(group.clip, ::path) ?: return
        if (inside.seen.isEmpty) return
        kept {
            translate(group.dx, group.dy)
            rotate(group.turn)
            scale(group.scale_x ?: 1f, group.scale_y ?: 1f)
            clip(group.clip)
            all(scope, group.ops, inside, at, until)
        }
    }

    private fun blend(effects: CanvasEffects?): BlendMode {
        val sent = effects?.blend ?: CanvasBlend.CANVAS_BLEND_UNSPECIFIED
        return if (sent == CanvasBlend.CANVAS_BLEND_UNSPECIFIED) BlendMode.SRC_OVER else BlendMode.valueOf(sent.name.removePrefix("CANVAS_BLEND_"))
    }

    private fun Canvas.ink(shape: Shape, sent: CanvasPaint?, effects: CanvasEffects?, place: CanvasPlace, pen: CanvasStroke? = null) {
        val paint = checkNotNull(sent)
        val alpha = effects?.alpha ?: 1f
        val sigma = (effects?.blur ?: 0f) / 2
        val mode = blend(effects)
        val shadow = effects?.shadow
        if (shadow == null) return pass(shape, source(paint, alpha, shape.box, sigma, place), pen, sigma, place, mode = mode)
        val soft = hypot(sigma, shadow.blur / 2)
        val moved = place.moved(shadow.dx, shadow.dy)
        kept {
            if (mode != BlendMode.SRC_OVER) saveLayer(null, Paint().apply { blendMode = mode })
            kept {
                translate(shadow.dx, shadow.dy)
                pass(shape, source(paint, alpha, shape.box, soft, moved), pen, soft, moved, shade = color(shadow.color))
            }
            pass(shape, source(paint, alpha, shape.box, sigma, place), pen, sigma, place)
        }
    }

    private fun Canvas.pass(
        shape: Shape,
        source: Source?,
        pen: CanvasStroke?,
        sigma: Float,
        place: CanvasPlace,
        shade: Int? = null,
        mode: BlendMode = BlendMode.SRC_OVER,
    ) {
        if (source == null) return
        val soft = sigma * place.stretch >= LEAST_SEEN_SIGMA
        val scale = if (soft) MASK_SIGMA / sigma else 1f
        val paint = Paint(shape.letters ?: Paint(Paint.ANTI_ALIAS_FLAG))
        source.dress(paint, scale, shade)
        pen?.dress(paint, scale)
        paint.blendMode = mode
        if (soft) paint.maskFilter = BlurMaskFilter(radiusOf(MASK_SIGMA), BlurMaskFilter.Blur.NORMAL)
        kept {
            scale(1 / scale, 1 / scale)
            shape.draw(this, paint, scale)
        }
    }

    private fun CanvasStroke.dress(paint: Paint, scale: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width * scale
        paint.strokeCap = when (cap) {
            CanvasCap.CANVAS_CAP_BUTT -> Paint.Cap.BUTT
            CanvasCap.CANVAS_CAP_SQUARE -> Paint.Cap.SQUARE
            else -> Paint.Cap.ROUND
        }
        paint.strokeJoin = when (join) {
            CanvasJoin.CANVAS_JOIN_MITER -> Paint.Join.MITER
            CanvasJoin.CANVAS_JOIN_BEVEL -> Paint.Join.BEVEL
            else -> Paint.Join.ROUND
        }
        if (dash.isNotEmpty()) paint.pathEffect = DashPathEffect(FloatArray(dash.size) { dash[it] * scale }, phase * scale)
    }

    /** Null when the paint would not show. */
    private fun source(sent: CanvasPaint, alpha: Float, box: RectF?, sigma: Float, place: CanvasPlace): Source? {
        val share = alpha.coerceIn(0f, 1f)
        val argb = (share * OPAQUE).toInt() shl 24
        sent.gradient?.let { return Source(argb, gradient(it)) }
        sent.pattern?.let { return pattern(it, argb, place) }
        sent.noise?.let { return noise(it, share, box, sigma, place) }
        val plain = color(checkNotNull(sent.color))
        return Source((plain and RGB) or (((plain ushr 24) * share).toInt() shl 24))
    }

    private fun gradient(sent: CanvasGradient): Shader {
        val tones = sent.tones(::color)
        sent.linear?.let {
            val (places, mixed) = spread(tones)
            return LinearGradient(it.x0, it.y0, it.x1, it.y1, mixed, places, Shader.TileMode.CLAMP)
        }
        sent.radial?.let {
            val (places, mixed) = spread(tones)
            return RadialGradient(it.cx, it.cy, max(it.r, LEAST_RADIUS), mixed, places, Shader.TileMode.CLAMP)
        }
        val sweep = checkNotNull(sent.sweep)
        val (places, mixed) = spread(turned(tones, sweep.from, sweep.to))
        return SweepGradient(sweep.cx, sweep.cy, mixed, places)
    }

    // Android's sweep has no from and to: the stops move to their part of the turn and are cut at its ends.
    private fun turned(stops: List<Pair<Float, Int>>, from: Float, to: Float): List<Pair<Float, Int>> {
        val moved = stops.map { (at, tone) -> (from + at * (to - from)) / FULL_TURN to tone }
        fun toneAt(at: Float): Int {
            val next = moved.indexOfFirst { it.first >= at }
            if (next == 0) return moved.first().second
            if (next < 0) return moved.last().second
            val (start, end) = moved[next - 1] to moved[next]
            return mixed(start.second, end.second, (at - start.first) / (end.first - start.first))
        }
        return listOf(0f to toneAt(0f)) + moved.filter { it.first in 0f..1f } + listOf(1f to toneAt(1f))
    }

    // Android mixes premultiplied colours, the list means plain ones: stops are added where the two differ.
    private fun spread(stops: List<Pair<Float, Int>>): Pair<FloatArray, IntArray> {
        val out = mutableListOf(stops.first())
        stops.zipWithNext { (at, tone), (nextAt, next) ->
            if (tone ushr 24 != next ushr 24 && (tone and RGB) != (next and RGB) && nextAt > at) {
                for (i in 1..MIXED_STOPS) (i / (MIXED_STOPS + 1f)).let { out += at + (nextAt - at) * it to mixed(tone, next, it) }
            }
            out += nextAt to next
        }
        return out.map { it.first }.toFloatArray() to out.map { it.second }.toIntArray()
    }

    private fun mixed(a: Int, b: Int, share: Float): Int {
        fun part(shift: Int): Int {
            val from = (a ushr shift) and OPAQUE
            return (from + (((b ushr shift) and OPAQUE) - from) * share).roundToInt() shl shift
        }
        return part(24) or part(16) or part(8) or part(0)
    }

    private fun pattern(pattern: CanvasPattern, argb: Int, place: CanvasPlace): Source {
        val density = place.density * pattern.zoom
        val key = PatternKey(pattern, drawing.cellSide(pattern.w, density), drawing.cellSide(pattern.h, density))
        val shader = patterns.getOrPut(key) { cell(key) }
        val local = Matrix().apply {
            setScale(pattern.zoom * pattern.w / key.across, pattern.zoom * pattern.h / key.down)
            postRotate(pattern.turn)
            postTranslate(pattern.x, pattern.y)
        }
        return Source(argb, shader, local)
    }

    private fun cell(key: PatternKey): BitmapShader {
        val bitmap = Bitmap.createBitmap(key.across, key.down, Bitmap.Config.ARGB_8888)
        val matrix = Matrix().apply { setScale(key.across / key.pattern.w, key.down / key.pattern.h) }
        val place = CanvasPlace.whole(matrix, key.across, key.down)
        if (place.inverse != null) Canvas(bitmap).playFromPixels(Scope(key.pattern.ops, place))
        return BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun noise(noise: CanvasNoise, alpha: Float, box: RectF?, sigma: Float, place: CanvasPlace): Source? {
        val wide = box?.let { RectF(it).apply { inset(-SIGMAS * sigma, -SIGMAS * sigma) } }
        val covered = wide?.let(place::covered) ?: place.seen
        if (covered.isEmpty) return null
        val area = RectF(covered).also(checkNotNull(place.inverse)::mapRect)
        if (wide != null) area.cut(wide)
        if (area.isEmpty) return null
        val field = grain.field(
            Grain((1 / noise.size).coerceAtMost(HIGHEST_FREQUENCY), noise.octaves, noise.seed.toFloat().toInt()),
            area,
            place.stretch,
            max(GRAIN_PIXELS_OVER_COVERED * covered.width() * covered.height(), LEAST_GRAIN_PIXELS),
        )
        val local = Matrix().apply {
            setScale(1 / field.density, 1 / field.density)
            postTranslate(field.left, field.top)
        }
        val shader = BitmapShader(field.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val tone = color(noise.color)
        val opacity = (tone ushr 24) / OPAQUE.toFloat() * alpha
        return Source(Color.BLACK, shader, local, field.smooth) { shade ->
            grained(noise.gain, shade ?: tone, if (shade == null) opacity else opacity * (shade ushr 24) / OPAQUE)
        }
    }

    private fun grained(gain: Float, tone: Int, opacity: Float): ColorFilter {
        fun channel(shift: Int) = ((tone ushr shift) and OPAQUE).toFloat()
        return ColorMatrixColorFilter(
            floatArrayOf(
                0f, 0f, 0f, 0f, channel(16),
                0f, 0f, 0f, 0f, channel(8),
                0f, 0f, 0f, 0f, channel(0),
                0f, 0f, 0f, gain * opacity, (0.5f - gain / 2) * opacity * OPAQUE,
            ),
        )
    }

    private fun Canvas.shade(shade: CanvasShade, place: CanvasPlace) = kept {
        val drop = checkNotNull(shade.drop)
        val shape = drawing.path(shade.outline)
        if (shade.inner_) clipPath(shape.asAndroidPath()) else clipOutPath(shape.asAndroidPath())
        translate(drop.dx, drop.dy)
        val cast = if (shade.inner_) shape.around(drop) else shape
        pass(shapeOf(cast.asAndroidPath()), Source(color(drop.color)), null, drop.blur / 2, place.moved(drop.dx, drop.dy))
    }

    private fun letters(text: CanvasText, size: Float) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        hinting = Paint.HINTING_OFF
        typeface = CanvasTypefaces.of(canvasFace(text.font, text.weight, text.text), assets)
        textSize = size
    }

    private fun Paint.widthOf(text: String) = getRunAdvance(text, 0, text.length, 0, text.length, false, text.length)

    private fun CanvasText.shift(room: Float): Float = when (align) {
        CanvasAlign.CANVAS_ALIGN_CENTER -> room / 2
        CanvasAlign.CANVAS_ALIGN_END -> room
        else -> 0f
    }

    private fun Canvas.lettered(text: CanvasText, place: CanvasPlace, shape: (width: Float) -> Shape) {
        if (text.rim.isEmpty()) return ink(shape(0f), text.paint, text.effects, place)
        val rim = CanvasStroke(width = text.rim_width * 2)
        ink(shape(rim.width), CanvasPaint(color = text.rim), text.effects, place, rim)
        ink(shape(0f), text.paint, text.effects?.copy(shadow = null), place)
    }

    private fun Canvas.words(text: CanvasText, place: CanvasPlace) {
        val signs = signsOf(text.text)
        var letters = letters(text, text.size)
        var spacing = text.letter_spacing
        val wide = trackedWidth(letters.widthOf(text.text), spacing, signs.size)
        if (text.max > 0f && wide > text.max) {
            spacing *= text.max / wide
            letters = letters(text, text.size * text.max / wide)
        }
        val size = letters.textSize
        val left = text.x - text.shift(trackedWidth(letters.widthOf(text.text), spacing, signs.size))
        val starts = signs.mapIndexed { i, sign ->
            left + letters.getRunAdvance(text.text, 0, text.text.length, 0, text.text.length, false, sign.at) + i * spacing
        }
        val metrics = letters.fontMetrics
        val base = text.y - when (text.base) {
            CanvasBase.CANVAS_BASE_MIDDLE -> (metrics.ascent + metrics.descent) / 2
            CanvasBase.CANVAS_BASE_TOP -> metrics.ascent
            else -> 0f
        }
        val shape = Shape(null, letters) { canvas, paint, scale ->
            paint.textSize = size * scale
            if (spacing == 0f) {
                canvas.drawText(text.text, left * scale, base * scale, paint)
            } else {
                signs.forEachIndexed { i, sign -> canvas.drawText(sign.text, starts[i] * scale, base * scale, paint) }
            }
        }
        lettered(text, place) { shape }
    }

    private fun Canvas.along(text: CanvasText, place: CanvasPlace) {
        val way = checkNotNull(text.path)
        val letters = letters(text, text.size)
        val signs = signsOf(text.text).map { it.text }
        val widths = signs.map { letters.widthOf(it) }
        val measure = PathMeasure(path(way.outline), false)
        val out = Path()
        val p = FloatArray(2)
        val t = FloatArray(2)
        var at = way.offset + text.shift(measure.length - trackedWidth(widths.sum(), text.letter_spacing, signs.size))
        signs.forEachIndexed { i, sign ->
            val half = widths[i] / 2
            val middle = at + half
            at += widths[i] + text.letter_spacing
            if (middle !in 0f..measure.length || !measure.getPosTan(middle, p, t)) return@forEachIndexed
            val glyph = Path().also { letters.getTextPath(sign, 0, sign.length, 0f, 0f, it) }
            val turn = Matrix().apply {
                setSinCos(t[1], t[0])
                postTranslate(p[0] - t[0] * half - t[1] * way.dy, p[1] - t[1] * half + t[0] * way.dy)
            }
            out.addPath(glyph, turn)
        }
        lettered(text, place) { shapeOf(out, it) }
    }

    private fun Canvas.cells(bitmap: CanvasBitmap) {
        val tones = bitmap.palette.map(::color)
        val rows = bitmap.cells.size / bitmap.cols
        if (rows == 0) return
        val pixels = IntArray(bitmap.cells.size) { tones.getOrElse((bitmap.cells[it].toInt() and OPAQUE) - 1) { Color.TRANSPARENT } }
        val image = Bitmap.createBitmap(pixels, bitmap.cols, rows, Bitmap.Config.ARGB_8888)
        val to = RectF(bitmap.x, bitmap.y, bitmap.x + bitmap.cols * bitmap.cell, bitmap.y + rows * bitmap.cell)
        drawBitmap(image, null, to, Paint().apply { isFilterBitmap = false })
    }

    private fun Canvas.layer(scope: Scope, layer: CanvasLayer, place: CanvasPlace, at: List<Int>) {
        val inside = place.clipped(layer.clip, ::path)
        if (inside.seen.isEmpty) return
        val effects = layer.effects
        val soft = Softness(effects, place)
        val content = if (soft.needed) inside.widened(soft.reach, soft.dx, soft.dy) else inside
        val start = layer.backdrop?.let { scope.behind.getOrPut(at) { behind(scope, at, content, it) } }
        val inner = scope.inner.getOrPut(at + CONTENT) { Scope(layer.ops, content, start) }
        val paint = Paint().apply {
            alpha = ((effects?.alpha ?: 1f).coerceIn(0f, 1f) * OPAQUE).toInt()
            blendMode = blend(effects)
        }
        kept {
            clip(layer.clip)
            if (!soft.needed || paint.alpha < OPAQUE || paint.blendMode != BlendMode.SRC_OVER) saveLayer(null, paint)
            if (soft.needed) scope.softened.getOrPut(at) { softened(inner, soft) }.drawOn(this, inside) else play(inner)
        }
    }

    /** The blur and the shadow of a layer in pixels of the tile. */
    private inner class Softness(effects: CanvasEffects?, place: CanvasPlace) {
        private val shadow = effects?.shadow
        private val offset = floatArrayOf(shadow?.dx ?: 0f, shadow?.dy ?: 0f).also(place.matrix::mapVectors)
        private val sigma = (effects?.blur ?: 0f) / 2 * place.stretch
        private val shadowSigma = (shadow?.blur ?: 0f) / 2 * place.stretch
        val dx = offset[0]
        val dy = offset[1]
        val reach = SIGMAS * hypot(sigma, shadowSigma) + 1
        val needed = shadow != null || radiusOf(sigma) > 0f

        fun effect(density: Float): RenderEffect? {
            val drawn = blurOf(sigma * density, Shader.TileMode.DECAL)
            if (shadow == null) return drawn
            val plain = drawn ?: RenderEffect.createOffsetEffect(0f, 0f)
            val moved = RenderEffect.createOffsetEffect(dx * density, dy * density, plain)
            val soft = checkNotNull(chain(moved, blurOf(shadowSigma * density, Shader.TileMode.DECAL)))
            val cast = RenderEffect.createColorFilterEffect(BlendModeColorFilter(color(shadow.color), BlendMode.SRC_IN), soft)
            return RenderEffect.createBlendModeEffect(cast, plain, BlendMode.SRC_OVER)
        }
    }

    private fun softened(inner: Scope, soft: Softness): Recorded = nodes.record(inner.place.seen.outer(), soft::effect) { it.playFromPixels(inner) }

    private fun behind(scope: Scope, at: List<Int>, place: CanvasPlace, backdrop: CanvasBackdrop): Recorded? {
        val sigma = backdrop.blur / 2 * place.stretch
        val lens = backdrop.lens?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
        val bend = lens?.let { abs(it.bend) * (1 + it.dispersion) * place.density } ?: 0f
        val reach = SIGMAS * sigma + bend + 1
        val area = RectF(place.seen).apply { inset(-reach, -reach) }.cut(scope.place.seen)
        if (area.isEmpty) return null
        val region = area.outer()
        return nodes.record(region, { density ->
            val tuned = chain(blurOf(sigma * density, Shader.TileMode.CLAMP), tune(backdrop.saturate ?: 1f, backdrop.brightness ?: 1f))
            if (lens != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) chain(tuned, bent(lens, place, region, density)) else tuned
        }) { it.playFromPixels(scope, until = at) }
    }

    private fun Canvas.mask(scope: Scope, mask: CanvasMask, place: CanvasPlace, at: List<Int>) = kept {
        saveLayer(null, null)
        play(scope.inner.getOrPut(at + CONTENT) { Scope(mask.content, place) })
        val cut = Paint().apply { blendMode = if (mask.invert) BlendMode.DST_OUT else BlendMode.DST_IN }
        if (mask.luma) cut.colorFilter = Luma
        saveLayer(null, cut)
        if (mask.luma) {
            // The filter reads plain colour, the desktop's reads premultiplied: over black the two are the same.
            drawColor(Color.BLACK)
            saveLayer(null, null)
        }
        play(scope.inner.getOrPut(at + MASK) { Scope(mask.mask, place) })
    }
}
