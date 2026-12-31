package app.fresence.card.scene

import androidx.compose.animation.core.animate
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.fresence.media.RecentCache
import app.fresence.uikit.theme.Motion
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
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

private fun processHost(context: PlatformContext): CanvasHost? = canvasHosts[Unit] ?: canvasPlatform(context)?.let { (replayer, build) ->
    CanvasHost(CanvasPictures(replayer, SingletonImageLoader.get(context).diskCache), build)
}?.also { canvasHosts[Unit] = it }

private class CanvasContent(
    val canvas: SceneCanvas,
    val outlines: List<Outline>,
    val colors: ColorScheme,
    size: CanvasCost?,
    val back: Boolean,
    val largestScale: Float,
) {
    val refusal = size?.refusal?.let { CanvasPicture.Refused(it) }
    val sizeRibbons = size?.ribbons ?: 0f
}

private data class CanvasAsk(val content: CanvasContent, val scale: Float, val again: Int = 0) {
    fun key(build: String) = CanvasKey(content.canvas, content.outlines, content.colors, scale, build, content.sizeRibbons)
}

private class Replayed(val ask: CanvasAsk, val key: CanvasKey)

/**
 * One canvas node. It draws the picture it has until the one for its new list, size or theme is there.
 * It holds keys and no pictures, so that [CanvasPictures] alone decides what stays in memory.
 */
internal class CanvasPainter(private val host: CanvasHost?) : Painter() {
    private var content: CanvasContent? = null
    private var asked: CanvasAsk? = null
    private var front: Replayed? = null
    private var under: CanvasKey? = null
    private var share by mutableFloatStateOf(1f)
    private var waiting = false
    private var asksAgain = 0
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

    fun show(scene: Scene, canvas: SceneCanvas, colors: ColorScheme, back: Boolean, largestScale: Float) {
        val next = CanvasContent(canvas, scene.outlines, colors, scene.canvasesCost, back, largestScale)
        val now = content
        val same = now != null && now.canvas == canvas && now.outlines == scene.outlines && now.colors === colors &&
            now.refusal?.reason == next.refusal?.reason && now.sizeRibbons == next.sizeRibbons &&
            now.back == back && now.largestScale == largestScale
        if (!same) content = next
    }

    suspend fun load() {
        val host = host ?: return
        val replayed = MutableStateFlow<Replayed?>(null)
        coroutineScope {
            // Not collectLatest: a picture that comes during a fade waits for its end.
            launch { replayed.filterNotNull().collect { take(host.pictures, it) } }
            wanted.collectLatest { ask -> ask?.let { replay(host, it) }?.let { replayed.value = it } }
        }
    }

    private suspend fun replay(host: CanvasHost, ask: CanvasAsk): Replayed? {
        suspend fun digest() = withContext(CanvasDispatchers.digest) { ask.key(host.build) }
        val shown = front?.takeIf { host.pictures.kept(it.key) != null }
        var key = if (shown != null && shown.ask.content.canvas != ask.content.canvas) digest() else null
        // A size in motion or a theme that fades asks every frame: the last one is replayed.
        if (shown != null && (key == null || host.pictures.kept(key) == null)) delay(SETTLE_MS)
        if (key == null) key = digest()
        return when (val picture = host.pictures.picture(key)) {
            is CanvasPicture.Drawn -> Replayed(ask, key)

            is CanvasPicture.Refused -> {
                refusal = ask.content to picture
                null
            }
        }
    }

    private suspend fun take(pictures: CanvasPictures, next: Replayed) {
        if (next.ask.content.back != content?.back) return
        if (next.ask.copy(again = 0) == asked) waiting = false
        val now = front
        val fades = now != null && !next.ask.content.looksAs(now.ask.content) && pictures.kept(now.key) != null
        under = now?.key.takeIf { fades }
        front = next
        share = if (fades) 0f else 1f
        arrived++
        if (!fades) return
        animate(0f, 1f, animationSpec = Motion.crossfade()) { value, _ -> share = value }
        under = null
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
        val scale = min(size.width / content.canvas.w, content.largestScale)
        if (!(scale > 0f) || !scale.isFinite()) return
        val ask = CanvasAsk(content, scale)
        if (ask != asked) ask(host, ask)
        drawKept(host.pictures, ask)
    }

    private fun ask(host: CanvasHost, ask: CanvasAsk) {
        asked = ask
        // Only a first picture or another face is looked up here: the key hashes the list, too dear for every frame of a motion.
        val now = front
        val kept = if (now == null || now.ask.content.back != ask.content.back) {
            ask.key(host.build).takeIf { host.pictures.kept(it) != null }
        } else {
            null
        }
        if (kept != null) {
            front = Replayed(ask, kept)
            under = null
        }
        waiting = kept == null
        wanted.value = ask.takeIf { waiting }
    }

    private fun DrawScope.drawKept(pictures: CanvasPictures, ask: CanvasAsk) {
        val front = front ?: return
        // The old one first: of the two it is then the one to leave.
        val old = under?.let { pictures.kept(it) }?.image
        val new = pictures.kept(front.key)?.image
        if (new == null && !waiting) {
            waiting = true
            wanted.value = ask.copy(again = ++asksAgain)
        }
        val box = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (old != null && new != null) {
            crossFade(old, new, box)
        } else {
            (new ?: old)?.let { drawImage(it, dstSize = box, alpha = alpha, colorFilter = filter) }
        }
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
    val largestScale = host?.pictures?.largestScale(canvases.values) ?: 1f
    val painters = mutableMapOf<String, CanvasPainter>()
    for ((path, canvas) in canvases) {
        key(path) {
            val painter = remember(host) { CanvasPainter(host) }
            painter.show(scene, canvas, colors, back, largestScale)
            LaunchedEffect(painter) { painter.load() }
            painters[path] = painter
        }
    }
    return painters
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
