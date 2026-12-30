package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Constraints
import app.fresence.card.media.LocalMediaFetch
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.ShownTimeKeeper
import app.fresence.media.RecentCache
import app.fresence.media.rememberPictureWait
import app.fresence.model.WidgetView
import app.fresence.uikit.minute
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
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
import fresence.content.v1.Background
import fresence.content.v1.Media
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
            gate.time.run {
                val since = gate.since ?: withFrameMillis { it }.also { gate.since = it }
                untilFrame(since + limitMs) { snapshotFlow { isReady(latest) }.first { it } }
            }
            gate.released = identityOf(latest)
        }
    }
    return shown
}

private class Gate<T>(var shown: T, var shownId: Any?) {
    val time = ShownTimeKeeper()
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
    var coverStrip: StripState<Media>? = null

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

internal suspend fun <R> untilFrame(deadline: Long, block: suspend () -> R): R? = coroutineScope {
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
            ShownTimeEffect(url, px) {
                load(url, px)
                if (look(url) == ArtLook.Missing) wait?.failed() else wait?.arrived()
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ArtImage(image: Image, modifier: Modifier, colorFilter: ColorFilter? = null) {
    val context = LocalPlatformContext.current
    val painter = remember(image, context) { image.asPainter(context) }
    Image(painter, null, modifier, contentScale = ContentScale.Crop, colorFilter = colorFilter)
}

internal interface BackdropThing {
    val key: Any?

    fun same(other: BackdropThing?): Boolean = this == other

    fun filledBy(other: BackdropThing?): BackdropThing = this
}

internal data class NamedThing(override val key: String) : BackdropThing

internal sealed interface BackdropLook {
    data object Gone : BackdropLook

    data object Waiting : BackdropLook

    data class Ready(val backdrop: Backdrop, val rank: Int = 0) : BackdropLook
}

internal data class BackdropOffer(val thing: BackdropThing?, val look: BackdropLook) {
    val key: Any? get() = thing?.key

    companion object {
        val Gone = BackdropOffer(null, BackdropLook.Gone)
    }
}

@Stable
internal class BackdropGroup {
    val shown = Animatable(1f)
    var leaving by mutableStateOf(false)
        private set

    suspend fun leave() {
        leaving = true
        shown.animateTo(0f, Motion.tileFaceIn)
    }

    suspend fun comeBack() {
        if (!leaving) return
        shown.animateTo(1f, Motion.tileFaceIn)
        leaving = false
    }
}

@Stable
internal class BackdropLayer(backdrop: Backdrop, val rank: Int, var thing: BackdropThing?, val group: BackdropGroup, val first: Boolean) {
    var backdrop by mutableStateOf(backdrop)
    val own = Animatable(if (first) 1f else 0f)
    var whole by mutableStateOf(first)
    var drawn by mutableStateOf(false)
    var arrived by mutableStateOf(false)
    val coversPlate: Boolean get() = whole && !group.leaving && (first || arrived)

    fun shows(other: Backdrop): Boolean {
        val mine = backdrop
        return if (mine is Backdrop.Clip && other is Backdrop.Clip) mine.clip == other.clip else mine == other
    }

    fun arrive() {
        drawn = true
        arrived = true
    }

    fun alphaIn(share: Float): Float = if (share == 0f) own.value else minOf(1f, own.value / share)

    suspend fun awaitDrawn() = snapshotFlow { drawn }.first { it }
}

@Stable
internal class BackdropStack(first: BackdropOffer, initial: Boolean) {
    val layers = mutableStateListOf<BackdropLayer>()
    private var thing: BackdropThing? = null
    private var taken by mutableStateOf<BackdropOffer?>(null)
    var target by mutableStateOf<BackdropLayer?>(null)
        private set
    private var placed = initial
    var bare by mutableStateOf(false)
        private set

    init {
        follow(first, opening = initial)
    }

    val settled: Boolean get() = target?.drawn != false
    val coversPlate: Boolean get() = layers.any { it.coversPlate }

    fun holds(other: BackdropThing?): Boolean = thing?.same(other) == true

    fun still(layer: BackdropLayer): Boolean = layers.size == 1 && layer.whole && !layer.group.leaving

    fun place() {
        if (placed) return
        placed = true
        bare = target?.drawn != true
    }

    fun take(offer: BackdropOffer) {
        if (offer != taken) follow(offer)
    }

    private fun follow(offer: BackdropOffer, opening: Boolean = false) {
        taken = offer
        val same = holds(offer.thing)
        val of = if (same) thing?.filledBy(offer.thing) else offer.thing
        thing = of
        when (val look = offer.look) {
            BackdropLook.Gone -> target = null
            BackdropLook.Waiting -> if (!same) target = null
            is BackdropLook.Ready -> if (!same || look.rank <= (target?.rank ?: look.rank)) show(look, of, opening)
        }
    }

    private fun show(look: BackdropLook.Ready, of: BackdropThing?, opening: Boolean) {
        val known = layers.lastOrNull { it.shows(look.backdrop) }
        layers.removeAll { !it.drawn && it !== known }
        val next = known ?: BackdropLayer(look.backdrop, look.rank, of, groupOf(of), first = opening).also(layers::add)
        next.backdrop = look.backdrop
        next.thing = of
        target = next
    }

    private fun groupOf(of: BackdropThing?) = layers.lastOrNull()?.takeIf { it.thing.isSame(of) && !it.group.leaving }?.group ?: BackdropGroup()

    fun fail(layer: BackdropLayer) {
        layers.remove(layer)
        if (target === layer) target = layers.lastOrNull { it.drawn && it.thing.isSame(layer.thing) }
    }

    suspend fun settle(next: BackdropLayer?, moves: () -> Boolean, hidden: () -> Boolean) {
        if (next == null) return leave(moves)
        if (next.first && still(next)) return
        val since = withFrameMillis { it }
        val others = layers.map { it.group }.distinct().filter { it !== next.group }
        val inTime = others.isEmpty() || untilFrame(since + ADMIT_MS) { next.awaitDrawn() } != null
        if (!inTime) {
            if (moves()) coroutineScope { others.forEach { launch { it.leave() } } }
            layers.retainAll { it.group === next.group }
        }
        next.awaitDrawn()
        if (hidden() || !moves()) {
            next.own.snapTo(1f)
        } else {
            if (!next.group.leaving) awaitFrame(since + Motion.ChangeHoldMs)
            raise(next)
        }
        next.whole = true
        snapshotFlow { next.arrived }.first { it }
        layers.retainAll { it === next }
    }

    private suspend fun raise(next: BackdropLayer) = coroutineScope {
        launch { next.group.comeBack() }
        launch { next.own.animateTo(1f, Motion.tileFaceIn) }
        layers.drop(layers.indexOf(next) + 1).forEach {
            it.whole = false
            launch { it.own.animateTo(0f, Motion.tileFaceIn) }
        }
    }

    private suspend fun leave(moves: () -> Boolean) {
        if (layers.isEmpty()) return
        if (moves()) {
            awaitFrame(withFrameMillis { it } + Motion.ChangeHoldMs)
            coroutineScope { layers.map { it.group }.distinct().forEach { launch { it.leave() } } }
        }
        layers.clear()
    }

    private fun BackdropThing?.isSame(other: BackdropThing?) = this?.same(other) == true
}

@Stable
internal class BackdropStacks {
    private val stacks = LinkedHashMap<Any?, BackdropStack>()
    private var opening = true
    private var strip: StripState<*>? = null

    fun orPlate(background: Background?): BackdropStacks? {
        if (background != null) return this
        stacks.clear()
        strip = null
        opening = false
        return null
    }

    fun ready(offer: BackdropOffer): Boolean {
        val shown = strip?.target?.let { stacks[it.key] } ?: return true
        val next = stacks[offer.key]
        if (shown.target == null || shown.holds(offer.thing)) return true
        return when (offer.look) {
            BackdropLook.Gone -> true
            BackdropLook.Waiting -> false
            is BackdropLook.Ready -> next === shown || next?.settled == true
        }
    }

    @Composable
    fun front(offered: BackdropOffer, admitted: BackdropOffer, strip: StripState<*>): BackdropFront {
        this.strip = strip
        val motion = rememberTileMoves()
        stackOf(admitted)
        if (offered.key != admitted.key) stackOf(offered)
        val moving = strip.busy() || motion.composedMoves()
        val placed = if (moving) strip.cells.map { it.key } else listOf(admitted.key)
        val keys = (placed + admitted.key + offered.key).distinct()
        SideEffect {
            placed.forEach { stacks[it]?.place() }
            stacks.keys.retainAll(keys.toSet())
        }
        return BackdropFront(
            this,
            keys.mapNotNull { key -> stacks[key]?.let { key to it } },
            alone = placed.size == 1,
            motion::moves,
            current = stacks[if (moving) strip.target.key else admitted.key],
            covers = stacks[placed.first()]?.coversPlate == true && placed.drop(1).none { stacks[it]?.bare == true },
        )
    }

    private fun stackOf(offer: BackdropOffer) = stacks.getOrPut(offer.key) { BackdropStack(offer, initial = opening) }.also { opening = false }.take(offer)

    fun shareOf(key: Any?): Float {
        val strip = strip ?: return 1f
        val at = strip.cells.indexOfLast { it.key == key }
        return when (at) {
            -1 -> 0f
            0 -> 1f
            else -> strip.arrivalOf(strip.cells[at])
        }
    }

    fun leftOf(key: Any?): Float {
        val strip = strip ?: return 1f
        val next = strip.cells.getOrNull(strip.cells.indexOfLast { it.key == key } + 1)?.takeIf { stacks[it.key]?.bare == true }
        return if (next == null) 1f else 1f - strip.arrivalOf(next)
    }

    private fun StripState<*>.arrivalOf(cell: StripCell<*>): Float = (1f - (cell.n - offset.value)).coerceIn(0f, 1f)
}

internal class BackdropFront(
    private val shares: BackdropStacks,
    private val stacks: List<Pair<Any?, BackdropStack>>,
    private val alone: Boolean,
    private val moves: () -> Boolean,
    current: BackdropStack?,
    covers: Boolean,
) {
    val shown = current?.target != null
    val overPlate = !covers
    val drawn = shown && (covers || current?.target?.drawn == true)
    val scrimApart = alone && current?.target?.let { it.first && current.still(it) } == true

    @Composable
    @Suppress("ktlint:compose:modifier-missing-check")
    @NonRestartableComposable
    fun Pictures(scrim: Color, live: Boolean) {
        stacks.forEachIndexed { i, (key, stack) -> key(key) { StackPictures(key, stack, alone && i == 0, scrim, live) } }
    }

    @Composable
    private fun StackPictures(key: Any?, stack: BackdropStack, alone: Boolean, scrim: Color, live: Boolean) {
        val target = stack.target
        ShownTimeEffect(stack, target) { stack.settle(target, moves) { shares.shareOf(key) == 0f } }
        Box(Modifier.fadedUnless(alone) { shares.shareOf(key) * shares.leftOf(key) }) {
            stack.layers.groupBy { it.group }.forEach { (group, layers) ->
                key(group) {
                    Box(Modifier.fadedUnless(!group.leaving) { group.shown.value }) {
                        layers.forEach { layer ->
                            key(layer) {
                                val shade = if (layer === target && scrimApart) Color.Unspecified else scrim
                                val modifier = Modifier.fadedUnless(alone && stack.still(layer)) { layer.alphaIn(shares.shareOf(key)) }
                                LayerPicture(stack, layer, shade, live, modifier)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    @NonRestartableComposable
    @Suppress("ktlint:compose:modifier-without-default-check")
    private fun LayerPicture(stack: BackdropStack, layer: BackdropLayer, scrim: Color, live: Boolean, modifier: Modifier) {
        when (val backdrop = layer.backdrop) {
            is Backdrop.Picture -> Picture(
                backdrop.data,
                onError = { stack.fail(layer) },
                modifier,
                fadeAfterBlank = layer.first,
                scrim = scrim,
                onDraw = { layer.drawn = true },
                onArrive = layer::arrive,
            )
            is Backdrop.Blur -> {
                LaunchedEffect(layer) { layer.arrive() }
                clipPreview(backdrop.thumbhash)?.let { Image(it, null, modifier.shaded(scrim), contentScale = ContentScale.Crop) }
            }
            is Backdrop.Clip -> ClipBackdrop(backdrop, live, modifier.shaded(scrim), onDraw = layer::arrive)
        }
    }
}

private fun Modifier.fadedUnless(whole: Boolean, shown: () -> Float): Modifier = if (whole) fillMaxSize() else fillMaxSize().graphicsLayer { alpha = shown() }

private fun Modifier.shaded(scrim: Color): Modifier = if (!scrim.isSpecified) {
    this
} else {
    drawWithContent {
        drawContent()
        drawRect(scrim)
    }
}

@Composable
internal fun WidgetView.rememberBackdropOffer(photoFile: String?, clipFile: String?, sample: Boolean): BackdropOffer {
    val minute = minute()
    val photoUnavailable = LocalMediaFetch.current.photoUnavailable
    return remember(sample, this, photoFile, clipFile, photoUnavailable, minute) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (sample) widget.sampleOffer() else backdropOffer(photoFile, clipFile, photoUnavailable, minute.value)
        }
    }.value
}

@Composable
internal fun rememberBackdropFront(stacks: BackdropStacks, offered: BackdropOffer): BackdropFront {
    val admitted = rememberAdmitted(offered, { it.thing }, ready = stacks::ready)
    return stacks.front(offered, admitted, rememberStrip(admitted) { it.key })
}
