package app.fresence.card.tile

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Constraints
import app.fresence.media.RecentCache
import app.fresence.media.rememberPictureWait
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlin.math.max

internal const val ADMIT_MS = 600L
private const val ART_STEP_PX = 128
private const val ART_KEPT = 6

@Composable
internal fun <T> rememberAdmitted(offer: T, identity: (T) -> Any?, ready: (T) -> Boolean): T {
    val gate = remember { Gate(offer, identity(offer)) }
    val latest by rememberUpdatedState(offer)
    val isReady by rememberUpdatedState(ready)
    val identityOf by rememberUpdatedState(identity)
    val id = identity(offer)
    val admitted = id == gate.shownId || id == gate.released || ready(offer)
    val shown = if (admitted) offer else gate.shown
    SideEffect { gate.show(shown, identity(shown), admitted) }
    if (!admitted) {
        LaunchedEffect(id) {
            val since = gate.since ?: withFrameMillis { it }.also { gate.since = it }
            untilFrame(since + ADMIT_MS) { snapshotFlow { isReady(latest) }.first { it } }
            gate.released = identityOf(latest)
        }
    }
    return shown
}

private class Gate<T>(var shown: T, var shownId: Any?) {
    var since: Long? = null
    var released by mutableStateOf<Any?>(null)

    fun show(value: T, id: Any?, current: Boolean) {
        shown = value
        shownId = id
        if (current) {
            since = null
            released = null
        }
    }
}

@Stable
internal class ArtStore(private val loader: ImageLoader, private val context: PlatformContext) {
    private val loaded = RecentCache<String, ArtLoad>(ART_KEPT)
    private var revision by mutableIntStateOf(0)

    fun look(url: String): ArtLook = when (val load = find(url)) {
        is ArtLoad.Ready -> ArtLook.Drawn(load.image)
        ArtLoad.Failed, ArtLoad.Late -> ArtLook.Missing
        null -> cached(url)?.let(ArtLook::Drawn) ?: ArtLook.Waiting
    }

    fun settled(url: String): Boolean = look(url) != ArtLook.Waiting

    suspend fun load(url: String, px: Int) = coroutineScope {
        if (loaded[url].let { it is ArtLoad.Ready || it == ArtLoad.Failed }) return@coroutineScope
        val hit = cached(url)
        if (hit != null) return@coroutineScope store(url, ArtLoad.Ready(hit))
        val request = ImageRequest.Builder(context).data(url).size(px, px).precision(Precision.INEXACT).build()
        val result = async { (loader.execute(request) as? SuccessResult)?.let { ArtLoad.Ready(it.image) } ?: ArtLoad.Failed }
        try {
            if (untilFrame(withFrameMillis { it } + ADMIT_MS) { result.join() } == null) store(url, ArtLoad.Late)
            store(url, result.await())
        } finally {
            if (loaded[url] == ArtLoad.Late) forget(url)
        }
    }

    private fun forget(url: String) {
        loaded.remove(url)
        revision++
    }

    private fun store(url: String, load: ArtLoad) {
        loaded[url] = load
        revision++
    }

    private fun find(url: String): ArtLoad? = revision.let { loaded[url] }

    private fun cached(url: String): Image? = loader.memoryCache?.get(MemoryCache.Key(url))?.image
}

internal sealed interface ArtLook {
    data object Waiting : ArtLook

    data class Drawn(val image: Image) : ArtLook

    data object Missing : ArtLook
}

private sealed interface ArtLoad {
    class Ready(val image: Image) : ArtLoad

    data object Late : ArtLoad

    data object Failed : ArtLoad
}

private suspend fun <R> untilFrame(deadline: Long, block: suspend () -> R): R? = coroutineScope {
    val work = async { block() }
    val clock = async { awaitFrame(deadline) }
    select {
        work.onAwait { it }
        clock.onAwait { null }
    }.also { coroutineContext.cancelChildren() }
}

internal suspend fun awaitFrame(deadline: Long) {
    var now = withFrameMillis { it }
    while (now < deadline) now = withFrameMillis { it }
}

@Composable
internal fun rememberArtStore(): ArtStore {
    val context = LocalPlatformContext.current
    return remember(context) { ArtStore(SingletonImageLoader.get(context), context) }
}

internal val BoxWithConstraintsScope.artSidePx: Int get() = max(constraints.maxWidth.bounded(), constraints.maxHeight.bounded())

private fun Int.bounded() = if (this == Constraints.Infinity) 0 else this

@Composable
internal fun <T> ArtStore.admit(offer: T, identity: (T) -> Any?, sidePx: Int, urls: (T) -> List<String>): T {
    val shown = rememberAdmitted(offer, identity) { urls(it).all(::settled) }
    val px = (sidePx.coerceAtLeast(1) + ART_STEP_PX - 1) / ART_STEP_PX * ART_STEP_PX
    (urls(shown) + urls(offer)).distinct().forEach { url ->
        key(url) {
            val wait = rememberPictureWait(url)
            LaunchedEffect(url, px) {
                load(url, px)
                if (look(url) == ArtLook.Missing) wait?.failed() else wait?.arrived()
            }
        }
    }
    return shown
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ArtImage(image: Image, modifier: Modifier, colorFilter: ColorFilter? = null) {
    val context = LocalPlatformContext.current
    val painter = remember(image, context) { image.asPainter(context) }
    Image(painter, null, modifier, contentScale = ContentScale.Crop, colorFilter = colorFilter)
}
