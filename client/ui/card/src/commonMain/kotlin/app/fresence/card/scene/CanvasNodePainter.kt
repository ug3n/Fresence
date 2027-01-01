package app.fresence.card.scene

import androidx.compose.animation.core.animate
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import app.fresence.media.LocalMediaHost
import app.fresence.media.PictureWait
import app.fresence.media.RecentCache
import app.fresence.model.canvas.CanvasCost
import app.fresence.uikit.theme.Motion
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private const val SETTLE_MS = 100L

internal class CanvasHost(val pictures: CanvasPictures, val build: String)

/** The replayer of the platform and what another build of it is told apart by, null where nothing replays. */
internal expect fun canvasPlatform(context: PlatformContext): Pair<CanvasReplayer, String>?

// Kept under no context: an Activity that comes anew finds the pictures of the one before.
internal val canvasHosts = RecentCache<Unit, CanvasHost>(1)

internal fun processHost(context: PlatformContext): CanvasHost? = canvasHosts[Unit] ?: canvasPlatform(context)?.let { (replayer, build) ->
    CanvasHost(CanvasPictures(replayer, SingletonImageLoader.get(context).diskCache), build)
}?.also { canvasHosts[Unit] = it }

private class CanvasContent(val canvas: SceneCanvas, val outlines: List<Outline>, val colors: ColorScheme, size: CanvasCost?, val back: Boolean) {
    val refusal = size?.refusal?.let { CanvasPicture.Refused(it) }
    val sizeRibbons = size?.ribbons ?: 0f
}

/** [scale] is that of the place the canvas is drawn in, the picture may be a smaller one. */
private data class CanvasAsk(val content: CanvasContent, val scale: Float) {
    fun key(build: String, largestScale: Float) =
        CanvasKey(content.canvas, content.outlines, content.colors, min(scale, largestScale), build, content.sizeRibbons)
}

private class Replayed(val ask: CanvasAsk, val key: CanvasKey, val image: ImageBitmap)

/**
 * One canvas node. It draws the picture it has until the one for its new list, size or theme is there.
 * [CanvasPictures] counts what it draws: [front], and [under] in a fade.
 */
internal class CanvasPainter(private val host: CanvasHost?, private val firstPicture: PictureWait? = null) :
    Painter(),
    RememberObserver {
    private var content: CanvasContent? = null
    private var front: Replayed? = null
    private var under: Replayed? = null
    private var share by mutableFloatStateOf(1f)
    private val wanted = MutableStateFlow<CanvasAsk?>(null)
    private var arrived by mutableIntStateOf(0)
    private var refusal by mutableStateOf<Pair<CanvasContent, CanvasPicture.Refused>?>(null)
    private var alpha = 1f
    private var filter: ColorFilter? = null

    val refused: CanvasPicture.Refused?
        get() {
            val told = refusal
            val content = content ?: return null
            if (host == null) return CanvasPicture.Refused("no replayer on this platform")
            return content.refusal ?: told?.takeIf { it.first === content }?.second
        }

    override val intrinsicSize: Size get() = Size.Unspecified

    val pictured: Boolean get() = front != null

    fun show(scene: Scene, canvas: SceneCanvas, colors: ColorScheme, back: Boolean) {
        val next = CanvasContent(canvas, scene.outlines, colors, scene.canvasesCost, back)
        val now = content
        val same = now != null && now.canvas == canvas && now.outlines == scene.outlines && now.colors === colors &&
            now.refusal?.reason == next.refusal?.reason && now.sizeRibbons == next.sizeRibbons && now.back == back
        if (same) return
        content = next
        if (next.refusal == null) host?.pictures?.join(this, canvas) else letGo()
    }

    private fun letGo() {
        front = null
        under = null
        leave()
    }

    private fun leave() {
        firstPicture?.arrived()
        wanted.value = null
        host?.pictures?.leave(this)
    }

    override fun onRemembered() = Unit

    // The player draws a node on its way out with the painter it had, so the pictures stay with it.
    override fun onForgotten() = leave()

    override fun onAbandoned() = leave()

    suspend fun loadOnce() {
        val host = host ?: return
        val ask = wanted.value ?: return
        front = replay(host, ask, min(ask.scale, host.pictures.largestScale)) ?: return
        holdShown()
    }

    suspend fun load() {
        val host = host ?: return
        coroutineScope {
            var fade: Job? = null
            combine(wanted.filterNotNull(), host.pictures.largestScales) { ask, largest -> ask to min(ask.scale, largest) }
                .distinctUntilChanged()
                .collectLatest { (ask, scale) ->
                    holdShown()
                    // The bound has room for two pictures of a painter: the next one is not made before a fade is over.
                    fade?.join()
                    val next = replay(host, ask, scale)
                    if (ask != wanted.value) return@collectLatest
                    if (next != null) fade = take(next)
                    firstPicture?.arrived()
                }
        }
    }

    private suspend fun replay(host: CanvasHost, ask: CanvasAsk, scale: Float): Replayed? {
        suspend fun digest() = withContext(CanvasDispatchers.digest) { ask.key(host.build, scale) }
        val shown = front
        if (shown?.ask == ask && shown.key.scale == scale) return null
        // More canvases came: the room this one gives up is already counted as theirs.
        val yields = shown?.ask == ask && shown.key.scale > scale
        var key = if (shown == null || yields || shown.ask.content.canvas != ask.content.canvas) digest() else null
        // A size in motion or a theme that fades asks every frame: the last one is replayed.
        if (shown != null && !yields && (key == null || host.pictures.kept(key) == null)) delay(SETTLE_MS)
        if (key == null) key = digest()
        val refused = host.pictures.refusal(key, painter = this) ?: return host.pictures.kept(key)?.let { Replayed(ask, key, it.image) }
        refusal = ask.content to refused
        return null
    }

    private fun CoroutineScope.take(next: Replayed): Job? {
        val fades = front?.let { !next.ask.content.looksAs(it.ask.content) } ?: false
        under = front.takeIf { fades }
        front = next
        share = if (fades) 0f else 1f
        arrived++
        holdShown()
        if (!fades) return null
        return launch {
            animate(0f, 1f, animationSpec = Motion.crossfade()) { value, _ -> share = value }
            under = null
            // The recorded layer keeps the old picture until it is drawn again.
            arrived++
            holdShown()
        }
    }

    private fun holdShown() {
        host?.pictures?.hold(this, listOfNotNull(front?.key, under?.key))
    }

    private fun CanvasContent.looksAs(other: CanvasContent) = canvas == other.canvas && outlines == other.outlines && colors === other.colors

    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        filter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        arrived
        val host = host ?: return
        val content = content?.takeIf { it.refusal == null } ?: return
        val scale = size.width / content.canvas.w
        if (!(scale > 0f) || !scale.isFinite()) return
        val ask = CanvasAsk(content, scale)
        if (ask != wanted.value) ask(host, ask)
        val new = front?.image ?: return
        val old = under?.image
        val box = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (old == null) drawImage(new, dstSize = box, alpha = alpha, colorFilter = filter) else crossFade(old, new, box)
    }

    private fun ask(host: CanvasHost, ask: CanvasAsk) {
        // Only a first picture or another face is looked up here: the key hashes the list, too dear for every frame of a motion.
        val now = front
        if (now == null || now.ask.content.back != ask.content.back) {
            val key = ask.key(host.build, host.pictures.largestScale)
            host.pictures.kept(key, painter = this)?.let {
                front = Replayed(ask, key, it.image)
                under = null
                holdShown()
            }
        }
        if (front == null) firstPicture?.begin()
        wanted.value = ask
    }

    // Added up in a layer of their own: one picture over another would let the card through in the middle.
    private fun DrawScope.crossFade(old: ImageBitmap, new: ImageBitmap, box: IntSize) {
        val layer = Paint().also {
            it.alpha = alpha
            it.colorFilter = filter
        }
        drawContext.canvas.saveLayer(size.toRect(), layer)
        val arriving = share
        drawImage(old, dstSize = box, alpha = 1f - arriving)
        drawImage(new, dstSize = box, alpha = arriving, blendMode = BlendMode.Plus)
        drawContext.canvas.restore()
    }
}

/** A painter for every canvas of [scene], by the way of ids to its node. */
@Composable
internal fun rememberSceneCanvases(scene: Scene, colors: ColorScheme, back: Boolean = false): Map<String, CanvasPainter> {
    val canvases = remember(scene) { scene.canvases() }
    if (canvases.isEmpty()) return emptyMap()
    val context = LocalPlatformContext.current
    val host = remember(context) { processHost(context) }
    val still = LocalMediaHost.current?.still
    val painters = mutableMapOf<String, CanvasPainter>()
    for ((path, canvas) in canvases) {
        key(path) {
            val painter = remember(host, still) { CanvasPainter(host, still?.waitOnDraw()) }
            painter.show(scene, canvas, colors, back)
            LaunchedEffect(painter) { painter.load() }
            painters[path] = painter
        }
    }
    return painters
}

/** [player] of [scene] with its canvases and printed digits, for a picture that is not drawn again when a replay ends. */
internal class CellCanvases(texts: SceneTexts, scene: Scene, colors: ColorScheme, wallMs: Long, host: () -> CanvasHost?) : AutoCloseable {
    private val found by lazy(host)
    private val prints = mutableListOf<GlyphPrint>()
    val player = ScenePlayer(texts, newPrint = { found?.let { GlyphPrint(it) }?.also(prints::add) }).apply {
        show(scene, colors, wallMs, animate = false)
        step(0f, awake = true, wallMs = wallMs)
    }
    private val painters: Map<String, CanvasPainter> = scene.canvases().mapValues { (_, canvas) ->
        CanvasPainter(found).apply { show(scene, canvas, colors, back = false) }
    }

    init {
        if (painters.isNotEmpty()) player.hang(emptyMap(), animate = false, canvases = painters)
    }

    /** False after a drawing that left a canvas empty or digits in their face. */
    val whole: Boolean get() = painters.values.all { it.pictured } && prints.all { it.printed }

    /** The first [cell] tells each picture its size, the second one has them all. */
    suspend fun <T> replayed(cell: () -> T): T {
        cell()
        painters.values.forEach { it.loadOnce() }
        prints.forEach { it.loadOnce() }
        return cell()
    }

    override fun close() {
        painters.values.forEach { it.onForgotten() }
        player.onForgotten()
    }
}

private fun Scene.canvases(): Map<String, SceneCanvas> {
    val found = mutableMapOf<String, SceneCanvas>()
    fun walk(node: SceneNode, path: String) {
        node.canvas?.let { found[path] = it }
        node.children.forEach { walk(it, "$path/${it.id}") }
    }
    nodes.forEach { walk(it, it.id) }
    return found
}
