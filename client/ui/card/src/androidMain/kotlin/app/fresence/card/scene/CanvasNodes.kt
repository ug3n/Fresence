package app.fresence.card.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import fresence.content.v1.CanvasLens
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// BlurMaskFilter and RenderEffect take a radius and blur with sigma = radius * 0.57735 + 0.5.
private const val SIGMA_PER_RADIUS = 0.57735f
private const val SIGMA_FLOOR = 0.5f

private const val NODES_AREA_IN_TILES = 16f
private const val COARSE_NODE = 0.25f

private const val BENT = LENS_FORMULAS + """
uniform float3x3 toLocal;
uniform float2x2 toNode;

half4 main(float2 at) {
    float2 p = (toLocal * float3(at, 1.0)).xy - centre;
    float2 shift = shiftAt(p);
    return sampled(at + toNode * shift, toNode * spreadAt(p, shift));
}
"""

internal fun radiusOf(sigma: Float): Float = max(0f, (sigma - SIGMA_FLOOR) / SIGMA_PER_RADIUS)

internal fun blurOf(sigma: Float, edge: Shader.TileMode): RenderEffect? =
    radiusOf(sigma).takeIf { it > 0f }?.let { RenderEffect.createBlurEffect(it, it, edge) }

internal fun chain(first: RenderEffect?, then: RenderEffect?): RenderEffect? =
    if (first != null && then != null) RenderEffect.createChainEffect(then, first) else first ?: then

internal fun tune(saturate: Float, bright: Float): RenderEffect? {
    if (saturate == 1f && bright == 1f) return null
    val matrix = ColorMatrix().apply {
        setSaturation(saturate)
        postConcat(ColorMatrix().apply { setScale(bright, bright, bright, 1f) })
    }
    return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
}

/** For a node of [region] with [density] pixels in a pixel of the tile. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun bent(lens: CanvasLens, place: CanvasPlace, region: Rect, density: Float): RenderEffect {
    val toLocal = FloatArray(place.values.size)
    Matrix(checkNotNull(place.inverse)).apply {
        preTranslate(region.left.toFloat(), region.top.toFloat())
        preScale(1 / density, 1 / density)
    }.getValues(toLocal)
    val toTile = place.values
    val shader = RuntimeShader(BENT).apply {
        setFloatUniform("toLocal", FloatArray(toLocal.size) { toLocal[it % 3 * 3 + it / 3] })
        setFloatUniform("toNode", toTile[0] * density, toTile[3] * density, toTile[1] * density, toTile[4] * density)
        setFloatUniform("centre", lens.x + lens.w / 2, lens.y + lens.h / 2)
        setFloatUniform("halfSize", lens.w / 2, lens.h / 2)
        setFloatUniform("radius", min(lens.radius, min(lens.w, lens.h) / 2))
        setFloatUniform("depth", lens.depth)
        setFloatUniform("bend", lens.bend)
        setFloatUniform("dispersion", lens.dispersion)
    }
    return RenderEffect.createRuntimeShaderEffect(shader, "content")
}

internal inline fun Canvas.kept(draw: Canvas.() -> Unit) {
    val count = save()
    draw()
    restoreToCount(count)
}

internal fun onGpu(width: Int, height: Int, config: Bitmap.Config, draw: (Canvas) -> Unit): Bitmap {
    val picture = object : Picture() {
        override fun getWidth() = width
        override fun getHeight() = height
        override fun requiresHardwareAcceleration() = true
        override fun endRecording() = Unit
        override fun draw(canvas: Canvas) = draw(canvas)
    }
    return Bitmap.createBitmap(picture, width, height, config)
}

/** A picture of [region], in pixels of the tile; [fineness] pixels of the node are one of the tile. */
internal class Recorded(private val node: RenderNode, private val region: Rect, private val fineness: Float) {
    private val bitmap by lazy { onGpu(node.width, node.height, Bitmap.Config.ARGB_8888) { it.drawRenderNode(node) } }

    fun drawOn(canvas: Canvas, place: CanvasPlace) = canvas.kept {
        concat(checkNotNull(place.inverse))
        translate(region.left.toFloat(), region.top.toFloat())
        scale(1 / fineness, 1 / fineness)
        if (isHardwareAccelerated) drawRenderNode(node) else drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

/** The nodes of one list are in memory all at once: past the budget they are drawn coarser. */
internal class CanvasNodes(width: Int, height: Int) {
    private var left = NODES_AREA_IN_TILES * width * height

    private fun densityOf(region: Rect): Float {
        val area = region.width().toFloat() * region.height()
        val density = if (area <= left) 1f else COARSE_NODE
        left -= area * density * density
        return density
    }

    /** [content] draws in pixels of the tile. */
    fun record(region: Rect, effect: (density: Float) -> RenderEffect?, content: (Canvas) -> Unit): Recorded {
        val density = densityOf(region)
        val node = RenderNode("canvas-tile").apply {
            setPosition(0, 0, ceil(region.width() * density).toInt(), ceil(region.height() * density).toInt())
            setRenderEffect(effect(density))
        }
        val canvas = node.beginRecording()
        try {
            canvas.scale(density, density)
            canvas.translate(-region.left.toFloat(), -region.top.toFloat())
            content(canvas)
        } finally {
            node.endRecording()
        }
        return Recorded(node, region, density)
    }
}
