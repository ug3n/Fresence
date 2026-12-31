package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import app.fresence.card.media.LocalViewerDecodeSize
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.ON_SCREEN_FRACTION
import app.fresence.card.motion.RunGated
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.rememberRunning
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.media.PictureWait
import app.fresence.media.rememberPictureWait
import app.fresence.uikit.FrameCount
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.snapshot.snapshotFlow
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.decode.DecodeUtils
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.pxOrElse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

expect fun ImageRequest.Builder.stillFrame(): ImageRequest.Builder

internal expect val Image.isAnimated: Boolean

internal const val ANIMATED_IMAGE_MAX_PIXELS = 4096L * 4096

@Suppress("ktlint:standard:max-line-length")
internal class AnimatedImageTooLarge(width: Int, height: Int) :
    IllegalArgumentException("animated image ${width}x$height is over $ANIMATED_IMAGE_MAX_PIXELS pixels")

internal fun requireAnimatedPixelBudget(width: Int, height: Int) {
    if (width.toLong() * height > ANIMATED_IMAGE_MAX_PIXELS) throw AnimatedImageTooLarge(width, height)
}

internal fun animatedFrameSize(width: Int, height: Int, options: Options): IntSize {
    val shrink = DecodeUtils.computeSizeMultiplier(
        width,
        height,
        options.size.width.pxOrElse { width },
        options.size.height.pxOrElse { height },
        options.scale,
        options.maxBitmapSize,
    ).coerceAtMost(1.0)
    return IntSize(ceil(width * shrink).toInt(), ceil(height * shrink).toInt())
}

internal suspend fun settleAnimation(animated: Boolean, limit: Duration?, onSettled: (Boolean) -> Unit) {
    if (!animated) return
    if (limit == null) return onSettled(false)
    delay(limit)
    onSettled(true)
}

private val RESIZE_SETTLE = 150.milliseconds

@OptIn(FlowPreview::class)
internal suspend fun followGrowth(laidOut: () -> IntSize, onGrown: (IntSize) -> Unit) {
    var covered = IntSize.Zero
    snapshotFlow(laidOut)
        .filter { it != IntSize.Zero }
        .onEach { if (covered == IntSize.Zero) covered = it }
        .debounce(RESIZE_SETTLE)
        .collect { size ->
            if (size.width <= covered.width && size.height <= covered.height) return@collect
            covered = IntSize(max(size.width, covered.width), max(size.height, covered.height))
            onGrown(covered)
        }
}

private enum class PictureArrival { LOADING, CACHED, LATE }

private class PictureLoad(private val wait: PictureWait?) {
    var arrival by mutableStateOf(PictureArrival.LOADING)
        private set
    var blankShown = false

    fun placeholderShown() {
        if (arrival == PictureArrival.LOADING) arrival = PictureArrival.CACHED
    }

    fun succeeded(late: Boolean, lateAfterBlank: Boolean) {
        wait?.arrived()
        if (arrival != PictureArrival.LOADING) return
        arrival = if (late || lateAfterBlank && blankShown) PictureArrival.LATE else PictureArrival.CACHED
    }

    fun failed() {
        wait?.failed()
    }
}

class CoalescedLoads : Interceptor {
    private val guard = Mutex()
    private val running = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val inFlight = MutableStateFlow(0)

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        inFlight.update { it + 1 }
        try {
            return coalesced(chain)
        } finally {
            inFlight.update { it - 1 }
        }
    }

    private suspend fun coalesced(chain: Interceptor.Chain): ImageResult {
        val key = chain.request.memoryCacheKey ?: chain.request.data.toString()
        val mine = CompletableDeferred<Unit>()
        val leader = guard.withLock { running[key] ?: null.also { running[key] = mine } }
        if (leader != null) {
            leader.await()
            return chain.proceed()
        }
        try {
            return chain.proceed()
        } finally {
            withContext(NonCancellable) { guard.withLock { running.remove(key) } }
            mine.complete(Unit)
        }
    }

    internal suspend fun awaitIdle() {
        inFlight.first { it == 0 }
    }
}

private const val SETTLE_FRAMES = 3

// Requests start in the frames after composition, so the count is read only once a few frames have passed.
suspend fun ImageLoader.awaitPicturesSettled(cap: Duration) {
    withTimeoutOrNull(cap) {
        awaitDrawn(SETTLE_FRAMES)
        components.interceptors.filterIsInstance<CoalescedLoads>().forEach { it.awaitIdle() }
    }
}

private fun stillFrameKey(data: Any) = "$data#still"

private fun cachedPlaceholder(context: PlatformContext, data: Any): MemoryCache.Key? {
    val cache = SingletonImageLoader.get(context).memoryCache ?: return null
    return listOf(MemoryCache.Key(stillFrameKey(data)), MemoryCache.Key(data.toString())).firstOrNull { cache[it] != null }
}

private fun sharperCached(context: PlatformContext, key: MemoryCache.Key?, drawn: IntSize, laidOut: IntSize): IntSize? {
    if (key == null || drawn == IntSize.Zero || (laidOut.width <= drawn.width && laidOut.height <= drawn.height)) return null
    val cached = SingletonImageLoader.get(context).memoryCache?.get(key)?.image ?: return null
    return IntSize(cached.width, cached.height).takeIf { it.width > drawn.width && it.height > drawn.height }
}

private suspend fun keepStillFrame(context: PlatformContext, data: Any, size: IntSize) {
    val request = ImageRequest.Builder(context).data(data).stillFrame().memoryCacheKey(stillFrameKey(data))
        .size(size.width, size.height).precision(Precision.INEXACT).build()
    SingletonImageLoader.get(context).execute(request)
}

@Composable
@Suppress("ktlint:standard:max-line-length")
fun Picture(
    data: Any,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    colorFilter: ColorFilter? = null,
    fadeAfterBlank: Boolean = false,
    crossfade: Boolean = false,
    scrim: Color = Color.Unspecified,
    onDraw: () -> Unit = {},
    onArrive: () -> Unit = {},
    decodeSize: IntSize? = LocalViewerDecodeSize.current,
) {
    val context = LocalPlatformContext.current
    var animated by remember(data) { mutableStateOf(false) }
    var playing by remember(data) { mutableStateOf<MemoryCache.Key?>(null) }
    var animation by remember(data) { mutableStateOf<Image?>(null) }
    var settled by remember(data) { mutableStateOf(false) }
    val presence = rememberScreenPresence(ON_SCREEN_FRACTION)
    val limit = LocalAnimationLimit.current
    LaunchedEffect(animated, limit) { settleAnimation(animated, limit) { settled = it } }
    val motion = tileMotion()
    val still = animation != null && (settled || !motion)
    val running = rememberRunning(animation as? RunGated, allowed = animated && !still) { presence.visible }
    MarkFrames(FrameCount.ANIMATED_TILES, running)
    val wait = rememberPictureWait(data)
    val load = remember(data, wait) { PictureLoad(wait) }
    val fade = remember(data) { Animatable(0f) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val arrived by rememberUpdatedState(onArrive)
    ShownTimeEffect(load.arrival) {
        if (load.arrival == PictureArrival.LATE) fade.animateTo(1f, effects)
        if (load.arrival != PictureArrival.LOADING) arrived()
    }
    var shown by remember(data) { mutableStateOf<MemoryCache.Key?>(null) }
    var laidOut by remember(data) { mutableStateOf(IntSize.Zero) }
    var grown by remember(data) { mutableStateOf<IntSize?>(null) }
    var drawn by remember(data) { mutableStateOf(IntSize.Zero) }
    var onScreen by remember(data) { mutableStateOf<Image?>(null) }
    var sharper by remember(data) { mutableStateOf<IntSize?>(null) }
    if (decodeSize == null) LaunchedEffect(data) { followGrowth({ laidOut }) { grown = it } }
    LaunchedEffect(animated) { if (animated && laidOut != IntSize.Zero) keepStillFrame(context, data, laidOut) }
    val request = remember(data, still, grown, sharper, decodeSize) {
        ImageRequest.Builder(context).data(data).apply {
            decodeSize?.let { size(it.width, it.height) }
            sharper?.let { size(it.width, it.height).precision(Precision.INEXACT) }
            // Coil treats the smaller bitmap it cached for this Picture as valid for the larger size
            if (sharper == null) grown?.let { size(it.width, it.height).precision(Precision.INEXACT).memoryCachePolicy(CachePolicy.WRITE_ONLY) }
            // Coil on Android keeps no animated image in the memory cache, so a new Picture of a GIF starts from its kept still frame
            if (still) {
                stillFrame().memoryCacheKey(stillFrameKey(data)).placeholderMemoryCacheKey(playing ?: shown)
            } // The cache entry under this key may since hold a smaller copy, written by a thumb of the same file
            else if (onScreen != null) {
                placeholder(onScreen)
            } else {
                placeholderMemoryCacheKey(shown ?: cachedPlaceholder(context, data))
            }
        }.build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = contentScale,
        alignment = alignment,
        colorFilter = colorFilter,
        onState = { state ->
            when (state) {
                is AsyncImagePainter.State.Loading -> if (state.painter != null && !crossfade) load.placeholderShown()
                is AsyncImagePainter.State.Success -> {
                    shown = state.result.memoryCacheKey
                    drawn = IntSize(state.result.image.width, state.result.image.height)
                    if (!state.result.image.isAnimated) onScreen = state.result.image
                    load.succeeded(late = state.result.dataSource == DataSource.NETWORK || crossfade, lateAfterBlank = fadeAfterBlank)
                    onDraw()
                    if (state.result.image.isAnimated) {
                        // Coil returns a null memoryCacheKey for animated results on Android, so the key cannot gate the settle timer
                        if (motion) animated = true
                        animation = state.result.image
                        playing = state.result.memoryCacheKey
                    }
                }
                is AsyncImagePainter.State.Error -> {
                    load.failed()
                    onError()
                }
                else -> Unit
            }
        },
        modifier = modifier.onSizeChanged {
            laidOut = it
            if (decodeSize == null) sharperCached(context, shown, drawn, it)?.let { size -> sharper = size }
        }.then(presence.tracker).graphicsLayer {
            if (load.arrival == PictureArrival.LOADING) load.blankShown = true
            alpha = if (load.arrival == PictureArrival.CACHED) 1f else fade.value
        }.then(
            if (scrim.isSpecified) {
                Modifier.drawWithContent {
                    drawContent()
                    drawRect(scrim)
                }
            } else {
                Modifier
            },
        ),
    )
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun KeptPicture(
    url: String?,
    last: String?,
    onKeep: (String) -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    colorFilter: ColorFilter? = null,
) {
    listOfNotNull(last, url).distinct().forEach {
        key(it) {
            Picture(
                it,
                onError = { if (it == url) onError() },
                modifier,
                contentScale,
                alignment,
                colorFilter,
                fadeAfterBlank = last == null,
                crossfade = last != null && it != last,
                onArrive = { if (it == url) onKeep(it) },
            )
        }
    }
}
