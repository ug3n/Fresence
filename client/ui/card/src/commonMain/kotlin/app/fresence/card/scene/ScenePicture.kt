package app.fresence.card.scene

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import app.fresence.media.rememberPictureWait
import app.fresence.uikit.theme.Motion
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import kotlin.math.ceil
import kotlin.math.max

private const val DEFAULT_SIDE = 40f

internal class LivePicture {
    private class Layer(val file: String?, var painter: Painter?) {
        val coming = Lag()
        val shown: Float get() = (1f + coming.value).coerceIn(0f, 1f)
    }

    private val layers = mutableListOf<Layer>()
    private var met = false
    private var saturation = 1f
    private var filter: ColorFilter? = null

    fun aim(file: String?, painter: Painter?, animate: Boolean): Boolean {
        val fades = animate && met
        met = true
        val top = layers.lastOrNull()
        if (top != null && top.file == file && (top.painter == null) == (painter == null)) {
            top.painter = painter
            return false
        }
        if (!fades) layers.clear()
        if (painter == null && layers.isEmpty()) return false
        layers += Layer(file, painter).apply { if (fades) coming.add(-1f) }
        return fades
    }

    fun expect() {
        met = true
    }

    fun step(dt: Float): Boolean {
        layers.forEach { it.coming.step(dt, Motion.sceneTone, rest = 0.002f) }
        val covering = layers.indexOfLast { it.coming.resting }
        if (covering > 0) layers.subList(0, covering).clear()
        if (layers.firstOrNull()?.let { it.painter == null && it.coming.resting } == true) layers.removeAt(0)
        return layers.any { !it.coming.resting }
    }

    fun draw(scope: DrawScope, box: Size, alpha: Float, saturated: Float) = with(scope) {
        val filter = filterFor(saturated.coerceIn(0f, 1f))
        layers.forEachIndexed { index, layer ->
            val painter = layer.painter ?: return@forEachIndexed
            var seen = alpha * layer.shown
            for (above in index + 1 until layers.size) if (layers[above].painter == null) seen *= 1f - layers[above].shown
            if (seen > 0f) cropped(painter, box, seen, filter)
        }
    }

    private fun filterFor(next: Float): ColorFilter? {
        if (next != saturation) {
            saturation = next
            filter = if (next >= 1f) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(next) })
        }
        return filter
    }
}

private fun DrawScope.cropped(painter: Painter, box: Size, alpha: Float, filter: ColorFilter?) {
    val own = painter.intrinsicSize
    val drawn = if (own.isSpecified && own.width > 0f && own.height > 0f) own * max(box.width / own.width, box.height / own.height) else box
    clipRect(-box.width / 2, -box.height / 2, box.width / 2, box.height / 2) {
        translate(-drawn.width / 2, -drawn.height / 2) { with(painter) { draw(drawn, alpha, filter) } }
    }
}

/** The files of [scene] that have loaded, each with its painter, or with null when it cannot be loaded. A file still loading is absent. */
@Composable
internal fun rememberScenePictures(scene: Scene): Map<String, Painter?> {
    val sides = remember(scene) { scene.pictureSides() }
    if (sides.isEmpty()) return emptyMap()
    val density = LocalDensity.current.density
    val pictures = mutableMapOf<String, Painter?>()
    for ((file, side) in sides) {
        key(file) {
            rememberPicture(file, ceil(side * density).toInt().coerceAtLeast(1))?.let { pictures[file] = it.painter }
        }
    }
    return pictures
}

/** A null [painter] is a file that cannot be loaded. */
private class Loaded(val painter: Painter?)

@Composable
private fun rememberPicture(file: String, px: Int): Loaded? {
    val context = LocalPlatformContext.current
    val loader = remember(context) { SingletonImageLoader.get(context) }
    var loaded by remember(loader) {
        mutableStateOf(loader.memoryCache?.get(MemoryCache.Key(file))?.image?.let { Loaded(it.asPainter(context)) })
    }
    val wait = rememberPictureWait(file)
    LaunchedEffect(loader) {
        if (loaded == null) {
            val request = ImageRequest.Builder(context).data(file).size(px, px).precision(Precision.INEXACT).build()
            loaded = Loaded((loader.execute(request) as? SuccessResult)?.image?.asPainter(context))
        }
        if (loaded?.painter == null) wait?.failed() else wait?.arrived()
    }
    return loaded
}

private fun Scene.pictureSides(): Map<String, Float> {
    val sides = mutableMapOf<String, Float>()
    fun walk(node: SceneNode) {
        node.file?.let { file ->
            val width = (node.nums["w"] as? Num.Rest)?.value ?: DEFAULT_SIDE
            val height = (node.nums["h"] as? Num.Rest)?.value ?: width
            sides[file] = maxOf(sides[file] ?: 0f, width, height)
        }
        node.children.forEach(::walk)
    }
    nodes.forEach(::walk)
    return sides
}
