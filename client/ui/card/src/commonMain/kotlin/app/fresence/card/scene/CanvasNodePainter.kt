package app.fresence.card.scene

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import app.fresence.media.RecentCache
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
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

private class CanvasContent(val canvas: SceneCanvas, val outlines: List<Outline>, val colors: ColorScheme, size: CanvasCost?) {
    val refusal = size?.refusal?.let { CanvasPicture.Refused(it) }
    val sizeRibbons = size?.ribbons ?: 0f
}

private data class CanvasAsk(val content: CanvasContent, val scale: Float) {
    fun key(build: String) = CanvasKey(content.canvas, content.outlines, content.colors, scale, build, content.sizeRibbons)
}

/** One canvas node. It draws the picture it has until the one for its new list, size or theme is there. */
internal class CanvasPainter(private val host: CanvasHost?) : Painter() {
    private var content: CanvasContent? = null
    private var asked: CanvasAsk? = null
    private var image: ImageBitmap? = null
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

    fun show(canvas: SceneCanvas, outlines: List<Outline>, colors: ColorScheme, size: CanvasCost?) {
        val next = CanvasContent(canvas, outlines, colors, size)
        val now = content
        val same = now != null && now.canvas == canvas && now.outlines == outlines && now.colors === colors &&
            now.refusal?.reason == next.refusal?.reason && now.sizeRibbons == next.sizeRibbons
        if (!same) content = next
    }

    suspend fun load() {
        val host = host ?: return
        wanted.collectLatest { ask ->
            if (ask == null) return@collectLatest
            // A size in motion or a theme that fades asks every frame: the last one is replayed.
            if (image != null) delay(SETTLE_MS)
            val key = withContext(CanvasDispatchers.digest) { ask.key(host.build) }
            when (val picture = host.pictures.picture(key)) {
                is CanvasPicture.Drawn -> {
                    image = picture.image
                    arrived++
                }

                is CanvasPicture.Refused -> refusal = ask.content to picture
            }
        }
    }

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
        if (ask != asked) {
            // Only another list is looked up here: the key hashes it, too dear for every frame of a motion.
            val other = image == null || asked?.content?.canvas != content.canvas
            asked = ask
            val kept = if (other) host.pictures.kept(ask.key(host.build)) else null
            if (kept != null) image = kept.image
            wanted.value = ask.takeIf { kept == null }
        }
        image?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = alpha, colorFilter = filter) }
    }
}

/** A painter for every canvas of [scene], by the way of ids to its node. */
@Composable
internal fun rememberSceneCanvases(scene: Scene, colors: ColorScheme): Map<String, CanvasPainter> {
    val canvases = remember(scene) { scene.canvases() }
    if (canvases.isEmpty()) return emptyMap()
    val context = LocalPlatformContext.current
    val host = remember(context) { processHost(context) }
    val painters = mutableMapOf<String, CanvasPainter>()
    for ((path, canvas) in canvases) {
        key(path) {
            val painter = remember(host) { CanvasPainter(host) }
            painter.show(canvas, scene.outlines, colors, scene.canvasesCost)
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
