@file:Suppress("ktlint:compose:lambda-param-in-effect", "ktlint:compose:param-order-check")

package app.fresence.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.size
import androidx.glance.unit.ColorProvider
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import app.fresence.card.media.BACKDROP_ALPHA
import app.fresence.card.tile.MUTED_ALPHA
import app.fresence.card.tile.cachedClipFrame
import app.fresence.card.tile.polygon
import app.fresence.card.tile.rgbaBitmap
import app.fresence.card.tile.stillFrame
import app.fresence.thumbhash.thumbHashToRgba
import app.fresence.uikit.isSymbolName
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import fresence.content.v1.TileShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.ByteString
import java.io.File
import kotlin.math.roundToInt

private const val MAX_ART_PX = 720
private const val ROUNDED_TILE_CORNER_FRACTION = 0.11f

@Composable
internal fun px(dp: Dp): Int = px(dp, LocalContext.current.resources.displayMetrics.density)

@Composable
fun SymbolImage(name: String, size: Dp, tint: ColorProvider, fill: Float = 1f, modifier: GlanceModifier = GlanceModifier, description: String? = null) {
    if (!isSymbolName(name)) return
    val context = LocalContext.current
    val side = px(size)
    val bitmap = remember(name, side, fill) { Glyphs.symbol(context, name, side, fill) }
    Image(ImageProvider(bitmap), description, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

@Composable
internal fun MoonImage(size: Dp, tint: ColorProvider) {
    val side = px(size)
    val bitmap = remember(side) { Glyphs.moon(side) }
    Image(ImageProvider(bitmap), null, GlanceModifier.size(size), colorFilter = ColorFilter.tint(tint))
}

@Composable
internal fun MaskImage(bitmap: Bitmap, size: DpSize, tint: ColorProvider, description: String? = null) {
    Image(ImageProvider(bitmap), description, GlanceModifier.size(size.width, size.height), colorFilter = ColorFilter.tint(tint))
}

private fun artKey(data: Any, width: Int, height: Int) = "widget:$data@${width.coerceAtMost(MAX_ART_PX)}x${height.coerceAtMost(MAX_ART_PX)}"

private suspend fun loadBitmap(context: Context, data: Any, width: Int, height: Int): Bitmap? {
    val request = ImageRequest.Builder(context)
        .data(data)
        .stillFrame()
        .size(width.coerceAtMost(MAX_ART_PX), height.coerceAtMost(MAX_ART_PX))
        .memoryCacheKey(artKey(data, width, height))
        .allowHardware(false)
        .build()
    return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
}

private fun cachedBitmap(context: Context, data: Any, width: Int, height: Int): Bitmap? =
    SingletonImageLoader.get(context).memoryCache?.get(MemoryCache.Key(artKey(data, width, height)))?.image?.toBitmap()

@Composable
internal fun rememberBitmaps(sources: List<Any>, width: Int, height: Int): Bitmap? {
    val context = LocalContext.current
    val cached = remember(sources, width, height) {
        sources.firstNotNullOfOrNull { cachedBitmap(context, it, width, height) }
            ?: sources.firstOrNull { it is File && it.exists() }?.let { runBlocking { loadBitmap(context, it, width, height) } }
    }
    val loaded = rememberLoaded(sources, width, height) { sources.firstNotNullOfOrNull { loadBitmap(context, it, width, height) } }
    return cached ?: loaded
}

@Composable
internal fun PrefetchArt(sources: List<Any>, size: DpSize) {
    if (LocalWidgetPreview.current) return
    val context = LocalContext.current
    val width = px(size.width)
    val height = px(size.height)
    LaunchedEffect(sources, width, height) { sources.forEach { loadBitmap(context, it, width, height) } }
}

@Composable
internal fun <T> rememberLoaded(vararg keys: Any?, load: suspend () -> T?): T? {
    if (LocalWidgetPreview.current) return remember(*keys) { runBlocking { load() } }
    val loaded by produceState<T?>(null, *keys) { value = load() }
    return loaded
}

@Composable
internal fun Art(data: Any?, placeholder: String, tone: Tone, size: DpSize, blur: Bitmap? = null) {
    val bitmap = rememberBitmaps(listOfNotNull(data), px(size.width), px(size.height)) ?: blur
    val modifier = GlanceModifier.size(size.width, size.height)
    if (bitmap != null) {
        Image(ImageProvider(bitmap), null, modifier, contentScale = ContentScale.Crop)
        return
    }
    Box(modifier.background(tone.content(BACKDROP_ALPHA)), contentAlignment = Alignment.Center) {
        SymbolImage(placeholder, minOf(24.dp, size.height / 2), tone.content, MUTED_ALPHA)
    }
}

@Composable
internal fun rememberClipStill(clipId: String?, thumbhash: ByteString?, clipFile: String?, width: Int, height: Int, shape: TileShape?): Bitmap? {
    val w = width.coerceAtMost(MAX_ART_PX)
    val h = height.coerceAtMost(MAX_ART_PX)
    val context = LocalContext.current
    val blurred = rememberClipBlur(thumbhash, w, h, shape)
    val key = clipId?.let { clipStillKey(it, clipFile, w, h, shape) }
    val cached = remember(key) { key?.let { SingletonImageLoader.get(context).memoryCache?.get(it)?.image?.toBitmap() } }
    val frame = rememberLoaded(key) {
        if (cached != null || clipId == null || key == null) return@rememberLoaded null
        clipFrame(clipId, clipFile, w, h, shape)?.also { SingletonImageLoader.get(context).memoryCache?.set(key, MemoryCache.Value(it.asImage())) }
    }
    return cached ?: frame ?: blurred
}

private fun clipStillKey(clipId: String, clipFile: String?, width: Int, height: Int, shape: TileShape?) =
    MemoryCache.Key("widget-clip:$clipId:$clipFile@${width}x$height:$shape")

@Composable
internal fun rememberClipBlur(thumbhash: ByteString?, width: Int, height: Int, shape: TileShape? = null): Bitmap? {
    val w = width.coerceAtMost(MAX_ART_PX)
    val h = height.coerceAtMost(MAX_ART_PX)
    return remember(thumbhash, w, h, shape) {
        thumbhash?.let { runCatching { thumbHashToRgba(it.toByteArray()) }.getOrNull()?.rgbaBitmap()?.fitted(w, h, shape) }
    }
}

private suspend fun clipFrame(clipId: String, clipFile: String?, width: Int, height: Int, shape: TileShape?): Bitmap? {
    val source = clipFile?.let { cachedClipFrame("$clipId:$it", it, maxOf(width, height))?.asAndroidBitmap() } ?: return null
    return withContext(Dispatchers.Default) { source.fitted(width, height, shape) }
}

private fun Bitmap.fitted(width: Int, height: Int, shape: TileShape?): Bitmap {
    val cropped = centerCrop(width, height)
    return shape?.let { cropped.masked(it) } ?: cropped
}

private fun Bitmap.centerCrop(width: Int, height: Int): Bitmap {
    val scale = maxOf(width.toFloat() / this.width, height.toFloat() / this.height)
    val srcWidth = (width / scale).roundToInt().coerceIn(1, this.width)
    val srcHeight = (height / scale).roundToInt().coerceIn(1, this.height)
    val left = (this.width - srcWidth) / 2
    val top = (this.height - srcHeight) / 2
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(this, Rect(left, top, left + srcWidth, top + srcHeight), Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

internal fun Bitmap.masked(shape: TileShape): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(this@masked, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    Canvas(out).drawPath(shape.path(RectF(0f, 0f, width.toFloat(), height.toFloat())), paint)
    return out
}

internal fun TileShape.path(bounds: RectF): Path {
    polygon?.let { return it.fittedPath(bounds) }
    return Path().apply {
        if (this@path == TileShape.TILE_SHAPE_CIRCLE) {
            addOval(bounds, Path.Direction.CW)
        } else {
            val radius = minOf(bounds.width(), bounds.height()) * ROUNDED_TILE_CORNER_FRACTION
            addRoundRect(bounds, radius, radius, Path.Direction.CW)
        }
    }
}

private fun RoundedPolygon.fittedPath(bounds: RectF): Path {
    val (left, top, right, bottom) = calculateBounds()
    val fit = Matrix().apply { setRectToRect(RectF(left, top, right, bottom), bounds, Matrix.ScaleToFit.FILL) }
    return toPath().apply { transform(fit) }
}
