package app.fresence.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import app.fresence.card.tile.TRACK_ALPHA
import app.fresence.card.tile.crescent
import app.fresence.ui.avatar.DND_MOON_SHARE
import fresence.content.v1.TileShape
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import app.fresence.uikit.resources.Res as KitRes

private const val ASSET_PREFIX = "file:///android_asset/"
private const val GLYPH_CACHE_BYTES = 16 * 1024 * 1024
private const val PLAY_WIDTH = 0.866f
private const val PLAY_ROUNDING = 1f / 12
private const val PLAY_OPTICAL_SHIFT = 1f / 12
private const val WAVE_AMPLITUDE = 0.4f
private const val WAVE_LENGTH = 3.75f
private const val RING_DEGREES = 360f
private const val QUARTER_TURN = 90f
private val WavyRange = 0.1f..0.95f
private val NAME_FONT = "font/google_sans_flex.ttf" to "'wdth' 100, 'wght' 750, 'ROND' 100"
private val CYRILLIC_NAME_FONT = "font/google_sans.ttf" to "'wght' 700"

private fun alpha(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 255).roundToInt()

private fun canvasOf(width: Int, height: Int): Pair<Bitmap, Canvas> {
    val bitmap = Bitmap.createBitmap(max(width, 1), max(height, 1), Bitmap.Config.ARGB_8888)
    return bitmap to Canvas(bitmap)
}

private fun paint(fill: Float = 1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.WHITE
    alpha = alpha(fill)
}

// White masks with the alpha baked in: before Android 12 Glance tints through a SRC_ATOP color filter,
// which only keeps the mask alpha when the tint itself is opaque.
object Glyphs {
    @Volatile
    private var symbols: Typeface? = null
    private val cache = object : LruCache<Any, Bitmap>(GLYPH_CACHE_BYTES) {
        override fun sizeOf(key: Any, value: Bitmap) = value.byteCount
    }

    fun trim() = cache.evictAll()

    private data class SymbolKey(val name: String, val px: Int, val fill: Float)
    private data class RingKey(val px: Int, val strokePx: Float, val fraction: Float)
    private data class PlayKey(val px: Int)
    private data class MoonKey(val px: Int)
    private data class OutlineKey(val shape: TileShape, val px: Int, val strokePx: Float)
    private data class PlateKey(val shape: TileShape, val px: Int)
    private data class BlockKey(val width: Int, val height: Int, val corners: BlockCorners, val outerPx: Float, val innerPx: Float)
    private data class WaveKey(val px: Int, val strokePx: Float, val fraction: Float)
    private data class NameKey(val text: String, val sizePx: Int, val maxWidthPx: Int)

    private val nameFonts = ConcurrentHashMap<String, Typeface>()

    private fun nameFont(context: Context, text: String): Typeface {
        val cyrillic = text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC }
        val (file, axes) = if (cyrillic) CYRILLIC_NAME_FONT else NAME_FONT
        return nameFonts.getOrPut(file) {
            Typeface.Builder(context.assets, KitRes.getUri(file).removePrefix(ASSET_PREFIX)).setFontVariationSettings(axes).build()
        }
    }

    private fun symbolFont(context: Context): Typeface = symbols ?: Typeface.createFromAsset(
        context.assets,
        KitRes.getUri("font/material_symbols_rounded.ttf").removePrefix(ASSET_PREFIX),
    ).also { symbols = it }

    fun symbol(context: Context, name: String, px: Int, fill: Float = 1f): Bitmap {
        val key = SymbolKey(name, px, fill)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        val paint = paint(fill).apply {
            typeface = symbolFont(context)
            textSize = px.toFloat()
            textAlign = Paint.Align.CENTER
        }
        val metrics = paint.fontMetrics
        canvas.drawText(name, px / 2f, px / 2f - (metrics.ascent + metrics.descent) / 2, paint)
        return bitmap.also { cache.put(key, it) }
    }

    fun moon(px: Int): Bitmap {
        val key = MoonKey(px)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        canvas.drawPath(crescent(Offset(px / 2f, px / 2f), px * DND_MOON_SHARE).asAndroidPath(), paint())
        return bitmap.also { cache.put(key, it) }
    }

    fun play(px: Int): Bitmap {
        val key = PlayKey(px)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        val round = px * PLAY_ROUNDING
        val width = px * PLAY_WIDTH
        val left = (px - width) / 2 + width * PLAY_OPTICAL_SHIFT
        val triangle = Path().apply {
            moveTo(left + round, round)
            lineTo(left + width - round, px / 2f)
            lineTo(left + round, px - round)
            close()
        }
        val fill = paint().apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = round * 2
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(triangle, fill)
        return bitmap.also { cache.put(key, it) }
    }

    fun ring(px: Int, strokePx: Float, fraction: Float): Bitmap {
        val key = RingKey(px, strokePx, fraction)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        val inset = strokePx / 2
        val oval = RectF(inset, inset, px - inset, px - inset)
        val stroke = paint(TRACK_ALPHA).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(oval, 0f, 360f, false, stroke)
        stroke.alpha = alpha(1f)
        canvas.drawArc(oval, -90f, 360f * fraction.coerceIn(0f, 1f), false, stroke)
        return bitmap.also { cache.put(key, it) }
    }

    fun outline(shape: TileShape, px: Int, strokePx: Float): Bitmap {
        val key = OutlineKey(shape, px, strokePx)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        val inset = strokePx / 2
        val stroke = paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
        }
        canvas.drawPath(shape.path(RectF(inset, inset, px - inset, px - inset)), stroke)
        return bitmap.also { cache.put(key, it) }
    }

    fun plate(shape: TileShape, px: Int): Bitmap {
        val key = PlateKey(shape, px)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        canvas.drawPath(shape.path(RectF(0f, 0f, px.toFloat(), px.toFloat())), paint())
        return bitmap.also { cache.put(key, it) }
    }

    internal fun block(width: Int, height: Int, corners: BlockCorners, outerPx: Float, innerPx: Float): Bitmap {
        val key = BlockKey(width, height, corners, outerPx, innerPx)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(width, height)
        val clockwise = listOf(corners.topStart, corners.topEnd, corners.bottomEnd, corners.bottomStart)
        val radii = clockwise.map { if (it) outerPx else innerPx }.flatMap { listOf(it, it) }.toFloatArray()
        val outline = Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radii, Path.Direction.CW) }
        canvas.drawPath(outline, paint())
        return bitmap.also { cache.put(key, it) }
    }

    fun wave(px: Int, strokePx: Float, fraction: Float): Bitmap {
        val key = WaveKey(px, strokePx, fraction)
        cache.get(key)?.let { return it }
        val (bitmap, canvas) = canvasOf(px, px)
        val amplitude = strokePx * WAVE_AMPLITUDE
        val radius = px / 2f - strokePx / 2 - amplitude
        val gap = Math.toDegrees(2.0 * strokePx / radius).toFloat()
        val sweep = RING_DEGREES * fraction.coerceIn(0f, 1f)
        val stroke = paint(TRACK_ALPHA).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val track = RING_DEGREES - sweep - gap * 2
        val oval = RectF(px / 2f - radius, px / 2f - radius, px / 2f + radius, px / 2f + radius)
        if (track > 0f) canvas.drawArc(oval, sweep + gap - QUARTER_TURN, track, false, stroke)
        stroke.alpha = alpha(1f)
        val waves = (2 * PI * radius / (strokePx * WAVE_LENGTH)).roundToInt()
        val height = if (fraction in WavyRange) amplitude else 0f
        val line = Path()
        for (degree in 0..sweep.roundToInt()) {
            val angle = Math.toRadians(degree.toDouble() - QUARTER_TURN)
            val reach = radius + height * sin(Math.toRadians(degree.toDouble()) * waves)
            val x = (px / 2f + reach * cos(angle)).toFloat()
            val y = (px / 2f + reach * sin(angle)).toFloat()
            if (degree == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        canvas.drawPath(line, stroke)
        return bitmap.also { cache.put(key, it) }
    }

    fun name(context: Context, text: String, sizePx: Int, maxWidthPx: Int): Bitmap {
        val key = NameKey(text, sizePx, maxWidthPx)
        cache.get(key)?.let { return it }
        val paint = TextPaint(paint()).apply {
            typeface = nameFont(context, text)
            textSize = sizePx.toFloat()
        }
        val shown = TextUtils.ellipsize(text, paint, maxWidthPx.toFloat(), TextUtils.TruncateAt.END).toString()
        val metrics = paint.fontMetrics
        val (bitmap, canvas) = canvasOf(ceil(paint.measureText(shown)).toInt(), ceil(metrics.descent - metrics.ascent).toInt())
        canvas.drawText(shown, 0f, -metrics.ascent, paint)
        return bitmap.also { cache.put(key, it) }
    }
}
