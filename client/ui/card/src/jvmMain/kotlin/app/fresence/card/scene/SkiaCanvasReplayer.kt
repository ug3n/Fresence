package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import fresence.content.v1.CanvasLens
import fresence.content.v1.CanvasMask
import fresence.content.v1.CanvasNoise
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasPattern
import fresence.content.v1.CanvasShade
import fresence.content.v1.CanvasStroke
import fresence.content.v1.CanvasText
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontVariation
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.PathMeasure
import org.jetbrains.skia.RSXform
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.jetbrains.skia.TextBlobBuilder
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.Typeface
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val OPAQUE = 0xFF
private const val BLACK = 0xFF shl 24

private object CanvasTypefaces {
    private val files = ConcurrentHashMap<String, Typeface>()
    private val faces = ConcurrentHashMap<CanvasFace, Typeface>()

    fun of(face: CanvasFace): Typeface = faces.computeIfAbsent(face) {
        val base = files.computeIfAbsent(face.file) { load(face) }
        if (face.axes.isEmpty()) base else base.makeClone(face.axes.map { (axis, value) -> FontVariation(axis, value) }.toTypedArray())
    }

    private fun load(face: CanvasFace): Typeface {
        val bytes = if (face.ofPack) {
            face.packBytes()
        } else {
            URI(Res.getUri("font/${face.file}.ttf")).toURL().openStream().use { it.readBytes() }
        }
        return checkNotNull(FontMgr.default.makeFromData(Data.makeFromBytes(bytes))) { "cannot read the font ${face.file}" }
    }
}

private val Lens by lazy {
    RuntimeEffect.makeForShader(
        LENS_FORMULAS + """
        half4 main(float2 at) {
            float2 p = at - centre;
            float2 shift = shiftAt(p);
            return sampled(at + shift, spreadAt(p, shift));
        }
        """,
    )
}

object SkiaCanvasReplayer : CanvasReplayer {
    override fun replay(drawing: CanvasDrawing, colors: ColorScheme): ImageBitmap = Surface.makeRasterN32Premul(drawing.width, drawing.height)
        .use { surface ->
            surface.canvas.scale(drawing.scale, drawing.scale)
            SkiaReplay(drawing, colors).run { surface.canvas.all(drawing.canvas.ops) }
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
}

@Suppress("TooManyFunctions")
private class SkiaReplay(private val drawing: CanvasDrawing, private val colors: ColorScheme) {
    fun Canvas.all(ops: List<CanvasOp>) = ops.forEach { one(it) }

    private inline fun Canvas.kept(draw: () -> Unit) {
        val count = save()
        draw()
        restoreToCount(count)
    }

    private fun Canvas.one(op: CanvasOp) {
        op.group?.let { return group(it) }
        op.layer?.let { return layer(it) }
        op.mask?.let { return mask(it) }
        op.fill?.let { fill ->
            val path = drawing.path(fill.outline, fill.even_odd).asSkiaPath()
            return ink(fill.paint, fill.effects) { drawPath(path, it) }
        }
        op.stroke?.let { stroke ->
            val path = path(stroke.outline)
            return ink(stroke.paint, stroke.effects, { pen(stroke) }) { drawPath(path, it) }
        }
        op.ribbon?.let { ribbon ->
            val path = drawing.ribbon(ribbon).asSkiaPath()
            return ink(ribbon.paint, ribbon.effects) { drawPath(path, it) }
        }
        op.shade?.let { return shade(it) }
        op.text?.let { return if (it.path == null) words(it) else along(it) }
        op.bitmap?.let { return cells(it) }
        error("a command without a replay")
    }

    private fun path(index: Int): Path = drawing.path(index).asSkiaPath()

    private fun color(spec: String): Int = sceneColor(spec, colors).toArgb()

    private fun Canvas.clip(clip: CanvasClip?) {
        if (clip == null) return
        val path = drawing.path(clip.outline, clip.even_odd).asSkiaPath()
        clipPath(path, if (clip.out_) ClipMode.DIFFERENCE else ClipMode.INTERSECT, true)
    }

    private fun Canvas.group(group: CanvasGroup) = kept {
        if (group.flat) return@kept
        translate(group.dx, group.dy)
        rotate(group.turn)
        scale(group.scale_x ?: 1f, group.scale_y ?: 1f)
        clip(group.clip)
        all(group.ops)
    }

    private fun blend(effects: CanvasEffects?): BlendMode {
        val sent = effects?.blend ?: CanvasBlend.CANVAS_BLEND_UNSPECIFIED
        return if (sent == CanvasBlend.CANVAS_BLEND_UNSPECIFIED) BlendMode.SRC_OVER else BlendMode.valueOf(sent.name.removePrefix("CANVAS_BLEND_"))
    }

    private fun Canvas.ink(sent: CanvasPaint?, effects: CanvasEffects?, dress: Paint.() -> Unit = {}, draw: Canvas.(Paint) -> Unit) {
        val sigma = (effects?.blur ?: 0f) / 2
        val mode = blend(effects)
        val paint = paint(checkNotNull(sent), effects?.alpha ?: 1f).apply(dress)
        val shadow = effects?.shadow
        if (shadow == null) return draw(paint.soft(sigma).apply { blendMode = mode })
        val cast = paint.makeClone().soft(hypot(sigma, shadow.blur / 2)).apply {
            val shaded = ColorFilter.makeBlend(color(shadow.color), BlendMode.SRC_IN)
            colorFilter = colorFilter?.let { ColorFilter.makeComposed(shaded, it) } ?: shaded
        }
        kept {
            if (mode != BlendMode.SRC_OVER) saveLayer(null, Paint().apply { blendMode = mode })
            translate(shadow.dx, shadow.dy)
            draw(cast)
            translate(-shadow.dx, -shadow.dy)
            draw(paint.soft(sigma))
        }
    }

    private fun Paint.soft(sigma: Float): Paint = apply {
        if (sigma > 0f) maskFilter = MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma)
    }

    private fun Canvas.paint(sent: CanvasPaint, alpha: Float): Paint {
        val share = alpha.coerceIn(0f, 1f)
        val paint = Paint().apply { isAntiAlias = true }
        val argb = sent.color?.let(::color) ?: BLACK
        paint.color = argb
        paint.alpha = ((argb ushr 24) * share).toInt()
        sent.gradient?.let { paint.shader = gradient(it) }
        sent.pattern?.let { paint.shader = pattern(it) }
        sent.noise?.let { noise ->
            paint.shader = noise(noise)
            paint.colorFilter = grain(noise)
        }
        return paint
    }

    private fun Paint.pen(stroke: CanvasStroke) {
        mode = PaintMode.STROKE
        strokeWidth = stroke.width
        strokeCap = when (stroke.cap) {
            CanvasCap.CANVAS_CAP_BUTT -> PaintStrokeCap.BUTT
            CanvasCap.CANVAS_CAP_SQUARE -> PaintStrokeCap.SQUARE
            else -> PaintStrokeCap.ROUND
        }
        strokeJoin = when (stroke.join) {
            CanvasJoin.CANVAS_JOIN_MITER -> PaintStrokeJoin.MITER
            CanvasJoin.CANVAS_JOIN_BEVEL -> PaintStrokeJoin.BEVEL
            else -> PaintStrokeJoin.ROUND
        }
        if (stroke.dash.isNotEmpty()) pathEffect = PathEffect.makeDash(stroke.dash.toFloatArray(), stroke.phase)
    }

    private fun gradient(sent: CanvasGradient): Shader {
        val tones = sent.tones(::color)
        val colors = tones.map { Color4f(it.second) }.toTypedArray()
        val places = tones.map { it.first }.toFloatArray()
        val gradient = Gradient(Gradient.Colors(colors, places, FilterTileMode.CLAMP, null), Gradient.Interpolation())
        sent.linear?.let { return Shader.makeLinearGradient(it.x0, it.y0, it.x1, it.y1, gradient, null) }
        sent.radial?.let { return Shader.makeRadialGradient(it.cx, it.cy, max(it.r, LEAST_RADIUS), gradient, null) }
        val sweep = checkNotNull(sent.sweep)
        return Shader.makeSweepGradient(sweep.cx, sweep.cy, sweep.from, sweep.to, gradient, null)
    }

    private fun Canvas.pattern(pattern: CanvasPattern): Shader {
        val device = localToDeviceAsMatrix33.mat
        val density = max(hypot(device[0], device[3]), hypot(device[1], device[4])) * pattern.zoom
        val across = drawing.cellSide(pattern.w, density)
        val down = drawing.cellSide(pattern.h, density)
        val image = Surface.makeRasterN32Premul(across, down).use { surface ->
            surface.canvas.scale(across / pattern.w, down / pattern.h)
            surface.canvas.all(pattern.ops)
            surface.makeImageSnapshot()
        }
        val matrix = Matrix33.makeTranslate(pattern.x, pattern.y)
            .makeConcat(Matrix33.makeRotate(pattern.turn))
            .makeConcat(Matrix33.makeScale(pattern.zoom * pattern.w / across, pattern.zoom * pattern.h / down))
        return image.use { it.makeShader(FilterTileMode.REPEAT, FilterTileMode.REPEAT, SamplingMode.LINEAR, matrix) }
    }

    private fun noise(noise: CanvasNoise): Shader {
        val frequency = (1 / noise.size).coerceAtMost(HIGHEST_FREQUENCY)
        return Shader.makeFractalNoise(frequency, frequency, noise.octaves, noise.seed.toFloat())
    }

    private fun grain(noise: CanvasNoise): ColorFilter {
        val tone = color(noise.color)
        fun share(shift: Int) = ((tone ushr shift) and OPAQUE) / OPAQUE.toFloat()
        val opacity = share(24)
        return ColorFilter.makeMatrix(
            ColorMatrix(
                0f, 0f, 0f, 0f, share(16),
                0f, 0f, 0f, 0f, share(8),
                0f, 0f, 0f, 0f, share(0),
                noise.gain * opacity, 0f, 0f, 0f, (0.5f - noise.gain / 2) * opacity,
            ),
        )
    }

    private fun Canvas.shade(shade: CanvasShade) {
        val drop = checkNotNull(shade.drop)
        val paint = Paint().apply {
            isAntiAlias = true
            color = color(drop.color)
        }.soft(drop.blur / 2)
        val shape = drawing.path(shade.outline)
        kept {
            clipPath(shape.asSkiaPath(), if (shade.inner_) ClipMode.INTERSECT else ClipMode.DIFFERENCE, true)
            translate(drop.dx, drop.dy)
            drawPath(if (shade.inner_) shape.around(drop).asSkiaPath() else shape.asSkiaPath(), paint)
        }
    }

    private fun font(text: CanvasText, size: Float) = Font(CanvasTypefaces.of(canvasFace(text.font, text.weight, text.text)), size).apply {
        edging = FontEdging.ANTI_ALIAS
        hinting = FontHinting.NONE
        isSubpixel = true
    }

    private fun CanvasText.shift(room: Float): Float = when (align) {
        CanvasAlign.CANVAS_ALIGN_CENTER -> room / 2
        CanvasAlign.CANVAS_ALIGN_END -> room
        else -> 0f
    }

    private fun Canvas.lettered(text: CanvasText, draw: Canvas.(Paint) -> Unit) {
        if (text.rim.isEmpty()) return ink(text.paint, text.effects, draw = draw)
        val rim = CanvasStroke(width = text.rim_width * 2)
        ink(CanvasPaint(color = text.rim), text.effects, { pen(rim) }, draw)
        ink(text.paint, text.effects?.copy(shadow = null), draw = draw)
    }

    private fun Canvas.words(text: CanvasText) {
        val signs = signsOf(text.text)
        var font = font(text, text.size)
        var line = TextLine.make(text.text, font)
        var spacing = text.letter_spacing
        var wide = trackedWidth(line.width, spacing, signs.size)
        if (text.max > 0f && wide > text.max) {
            val shrink = text.max / wide
            spacing *= shrink
            font = font(text, text.size * shrink)
            line = TextLine.make(text.text, font)
            wide = trackedWidth(line.width, spacing, signs.size)
        }
        val left = text.x - text.shift(wide)
        val base = text.y - when (text.base) {
            CanvasBase.CANVAS_BASE_MIDDLE -> (line.ascent + line.descent) / 2
            CanvasBase.CANVAS_BASE_TOP -> line.ascent
            else -> 0f
        }
        lettered(text) { paint ->
            if (spacing == 0f) {
                drawTextLine(line, left, base, paint)
            } else {
                signs.forEachIndexed { i, sign ->
                    drawTextLine(TextLine.make(sign.text, font), left + line.getCoordAtOffset(sign.at) + i * spacing, base, paint)
                }
            }
        }
    }

    private fun Canvas.along(text: CanvasText) {
        val way = checkNotNull(text.path)
        val font = font(text, text.size)
        val glyphs = font.getStringGlyphs(text.text)
        val widths = font.getWidths(glyphs)
        val measure = PathMeasure(path(way.outline), false)
        var at = way.offset + text.shift(measure.length - trackedWidth(widths.sum(), text.letter_spacing, glyphs.size))
        val kept = mutableListOf<Short>()
        val turns = mutableListOf<RSXform>()
        glyphs.forEachIndexed { i, glyph ->
            val half = widths[i] / 2
            val middle = at + half
            at += widths[i] + text.letter_spacing
            val p = measure.takeIf { middle in 0f..it.length }?.getPosition(middle) ?: return@forEachIndexed
            val t = measure.getTangent(middle) ?: return@forEachIndexed
            kept += glyph
            turns += RSXform(t.x, t.y, p.x - t.x * half - t.y * way.dy, p.y - t.y * half + t.x * way.dy)
        }
        if (kept.isEmpty()) return
        val blob = checkNotNull(TextBlobBuilder().appendRunRSXform(font, kept.toShortArray(), turns.toTypedArray()).build())
        lettered(text) { drawTextBlob(blob, 0f, 0f, it) }
    }

    private fun Canvas.cells(bitmap: CanvasBitmap) {
        val tones = bitmap.palette.map(::color)
        val rows = bitmap.cells.size / bitmap.cols
        if (rows == 0) return
        val bytes = ByteArray(bitmap.cells.size * Int.SIZE_BYTES)
        for (cell in 0 until bitmap.cells.size) {
            val argb = tones.getOrNull((bitmap.cells[cell].toInt() and OPAQUE) - 1) ?: continue
            repeat(Int.SIZE_BYTES) { bytes[cell * Int.SIZE_BYTES + it] = (argb ushr (it * Byte.SIZE_BITS)).toByte() }
        }
        val info = ImageInfo(bitmap.cols, rows, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        Image.makeRaster(info, bytes, bitmap.cols * Int.SIZE_BYTES).use { image ->
            val from = Rect.makeWH(bitmap.cols.toFloat(), rows.toFloat())
            val to = Rect.makeXYWH(bitmap.x, bitmap.y, bitmap.cols * bitmap.cell, rows * bitmap.cell)
            drawImageRect(image, from, to, SamplingMode.DEFAULT, Paint(), true)
        }
    }

    private fun Canvas.layer(layer: CanvasLayer) = kept {
        clip(layer.clip)
        val effects = layer.effects
        val sigma = (effects?.blur ?: 0f) / 2
        val blur = if (sigma > 0f) ImageFilter.makeBlur(sigma, sigma, FilterTileMode.DECAL) else null
        val shadow = effects?.shadow?.let {
            ImageFilter.makeDropShadow(it.dx, it.dy, it.blur / 2, it.blur / 2, color(it.color), null, null)
        }
        val paint = Paint().apply {
            alpha = ((effects?.alpha ?: 1f).coerceIn(0f, 1f) * OPAQUE).toInt()
            blendMode = blend(effects)
            imageFilter = chain(blur, shadow)
        }
        saveLayer(Canvas.SaveLayerRec(paint = paint, backdrop = layer.backdrop?.let(::behind)))
        all(layer.ops)
    }

    private fun chain(first: ImageFilter?, then: ImageFilter?): ImageFilter? =
        if (first != null && then != null) ImageFilter.makeCompose(then, first) else first ?: then

    // A backdrop without a filter would leave the layer empty: a blur of nothing copies what lies behind.
    private fun behind(backdrop: CanvasBackdrop): ImageFilter {
        val sigma = backdrop.blur / 2
        val blur = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP)
        val tuned = chain(blur, tune(backdrop.saturate ?: 1f, backdrop.brightness ?: 1f))
        return checkNotNull(chain(tuned, backdrop.lens?.let(::bent)))
    }

    private fun tune(saturate: Float, bright: Float): ImageFilter? {
        if (saturate == 1f && bright == 1f) return null
        val r = 0.213f * (1 - saturate)
        val g = 0.715f * (1 - saturate)
        val b = 0.072f * (1 - saturate)
        val matrix = ColorMatrix(
            (r + saturate) * bright, g * bright, b * bright, 0f, 0f,
            r * bright, (g + saturate) * bright, b * bright, 0f, 0f,
            r * bright, g * bright, (b + saturate) * bright, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        return ImageFilter.makeColorFilter(ColorFilter.makeMatrix(matrix), null, null)
    }

    private fun bent(lens: CanvasLens): ImageFilter {
        val builder = RuntimeShaderBuilder(Lens)
        builder.uniform("centre", lens.x + lens.w / 2, lens.y + lens.h / 2)
        builder.uniform("halfSize", lens.w / 2, lens.h / 2)
        builder.uniform("radius", min(lens.radius, min(lens.w, lens.h) / 2))
        builder.uniform("depth", lens.depth)
        builder.uniform("bend", lens.bend)
        builder.uniform("dispersion", lens.dispersion)
        return ImageFilter.makeRuntimeShader(builder, "content", null)
    }

    private fun Canvas.mask(mask: CanvasMask) = kept {
        saveLayer(Canvas.SaveLayerRec())
        kept { all(mask.content) }
        val cut = Paint().apply {
            blendMode = if (mask.invert) BlendMode.DST_OUT else BlendMode.DST_IN
            if (mask.luma) colorFilter = ColorFilter.luma
        }
        saveLayer(Canvas.SaveLayerRec(paint = cut))
        all(mask.mask)
    }
}
