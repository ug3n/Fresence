package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Constraints
import app.fresence.media.RecentCache
import app.fresence.media.rememberPictureWait
import app.fresence.uikit.snapshot.snapshotFlow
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.math.max

internal const val ADMIT_MS = 600L
private const val ART_STEP_PX = 128
private const val ART_KEPT = 6

@Composable
internal fun <T> rememberAdmitted(offer: T, identity: (T) -> Any?, limitMs: Long = ADMIT_MS, ready: (T) -> Boolean): T {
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
            untilFrame(since + limitMs) { snapshotFlow { isReady(latest) }.first { it } }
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
    Loads(urls(shown) + urls(offer), sidePx)
    return shown
}

@Composable
internal fun ArtStore.Loads(urls: List<String>, sidePx: Int) {
    val px = (sidePx.coerceAtLeast(1) + ART_STEP_PX - 1) / ART_STEP_PX * ART_STEP_PX
    urls.distinct().forEach { url ->
        key(url) {
            val wait = rememberPictureWait(url)
            LaunchedEffect(url, px) {
                load(url, px)
                if (look(url) == ArtLook.Missing) wait?.failed() else wait?.arrived()
            }
        }
    }
}

@Stable
internal class BackdropPresence {
    var whole by mutableStateOf(true)
        private set
    private val shown = Animatable(1f)

    suspend fun leave(spec: AnimationSpec<Float>) {
        whole = false
        shown.animateTo(0f, spec)
    }

    suspend fun comeBack(spec: AnimationSpec<Float>) {
        if (whole) return
        shown.animateTo(1f, spec)
        whole = true
    }

    fun of(modifier: Modifier): Modifier = if (whole) modifier else modifier.graphicsLayer { alpha = shown.value }
}

@Stable
internal class BackdropLayer(val picture: Backdrop.Picture, val crossfades: Boolean, val group: BackdropPresence) {
    val presence = BackdropPresence()
    var drawn by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var arrived by mutableStateOf(false)
        private set
    val whole: Boolean get() = presence.whole && group.whole
    val coversPlate: Boolean get() = whole && (arrived || !crossfades)

    fun arrive() {
        drawn = true
        arrived = true
    }
}

@Stable
private class BackdropLayers(first: Backdrop?) {
    private val layers = mutableStateListOf<BackdropLayer>()
    private var clipSettled = first is Backdrop.Clip

    init {
        if (first is Backdrop.Picture) layers.add(BackdropLayer(first, crossfades = false, BackdropPresence()))
    }

    fun layerOf(picture: Backdrop.Picture): BackdropLayer = layers.lastOrNull { it.picture == picture && !it.failed } ?: BackdropLayer(
        picture,
        crossfades = !clipSettled || layers.any { it.drawn },
        group = layers.lastOrNull()?.group?.takeIf { it.whole } ?: BackdropPresence(),
    )

    fun visible(shown: Backdrop?, target: BackdropLayer?): List<BackdropLayer> {
        if (shown is Backdrop.Clip) return emptyList()
        val joining = listOfNotNull(target).filter { it !in layers }
        return layers.filter { it.drawn || it === target } + joining
    }

    @Composable
    @NonRestartableComposable
    fun Follow(shown: Backdrop?, target: BackdropLayer?, wanted: Boolean) {
        SideEffect {
            if (shown !is Backdrop.Picture) clipSettled = shown is Backdrop.Clip
            val replacedAtOnce = shown is Backdrop.Clip || !wanted
            layers.removeAll { replacedAtOnce || !it.drawn && it !== target }
            if (!replacedAtOnce && target != null && target !in layers) layers.add(target)
        }
        val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        LaunchedEffect(target) { if (target == null) leave(spec) else settle(target, spec) }
    }

    private suspend fun leave(spec: AnimationSpec<Float>) {
        coroutineScope { layers.map { it.group }.distinct().forEach { launch { it.leave(spec) } } }
        layers.clear()
    }

    private suspend fun settle(target: BackdropLayer, spec: AnimationSpec<Float>) {
        coroutineScope {
            launch { target.group.comeBack(spec) }
            launch { target.presence.comeBack(spec) }
            layers.map { it.group }.distinct().filter { it !== target.group }.forEach { launch { it.leave(spec) } }
            layers.drop(layers.indexOf(target) + 1).filter { it.group === target.group }.forEach { launch { it.presence.leave(spec) } }
        }
        snapshotFlow { target.arrived }.first { it }
        clipSettled = false
        layers.retainAll { it === target }
    }
}

internal class BackdropFront(val shown: Backdrop?, private val target: BackdropLayer?, private val pictures: List<BackdropLayer>) {
    val overPlate = target != null && pictures.none { it.coversPlate }
    val drawn = shown != null && (!overPlate || pictures.any { it.drawn && it.group === target?.group })
    val scrimApart = target == null || pictures.size == 1 && !target.crossfades && target.whole

    @Composable
    @Suppress("ktlint:compose:modifier-missing-check")
    @NonRestartableComposable
    fun Pictures(scrim: Color) {
        pictures.groupBy { it.group }.forEach { (group, layers) ->
            key(group) {
                Box(group.of(Modifier.fillMaxSize())) { layers.forEach { key(it) { LayerPicture(it, scrim) } } }
            }
        }
    }

    @Composable
    private fun LayerPicture(layer: BackdropLayer, scrim: Color) = Picture(
        layer.picture.data,
        onError = { layer.failed = true },
        layer.presence.of(Modifier.fillMaxSize()),
        crossfade = layer.crossfades,
        scrim = if (layer === target && scrimApart) Color.Unspecified else scrim,
        onDraw = { layer.drawn = true },
        onArrive = layer::arrive,
    )
}

@Composable
internal fun rememberBackdropFront(backdrop: Backdrop?, wanted: Boolean): BackdropFront {
    val layers = remember { BackdropLayers(backdrop) }
    val layer = remember(backdrop) { (backdrop as? Backdrop.Picture)?.let(layers::layerOf) }
    val shown = backdrop.takeUnless { layer?.failed == true }
    val target = layer?.takeUnless { it.failed }
    layers.Follow(shown, target, wanted)
    return BackdropFront(shown, target, if (wanted) layers.visible(shown, target) else emptyList())
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ArtImage(image: Image, modifier: Modifier, colorFilter: ColorFilter? = null) {
    val context = LocalPlatformContext.current
    val painter = remember(image, context) { image.asPainter(context) }
    Image(painter, null, modifier, contentScale = ContentScale.Crop, colorFilter = colorFilter)
}
