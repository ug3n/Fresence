package app.fresence.card.scene

import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import fresence.content.v1.CanvasClip
import fresence.content.v1.CanvasGroup
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import android.graphics.Path as AndroidPath

private const val MATRIX_SIZE = 9
private const val GROUND_SHARE = 0.5f

/**
 * Where a command draws, in pixels of the tile whatever canvas it is recorded on: [matrix] leads there from the units of the command,
 * [seen] is the part that matters and [ground] the most that blurs and shadows may widen it to.
 */
internal class CanvasPlace(val matrix: Matrix, val seen: RectF, private val ground: RectF) {
    val values = FloatArray(MATRIX_SIZE).also(matrix::getValues)
    val stretch: Float = sqrt(abs(values[0] * values[4] - values[1] * values[3]))
    val inverse: Matrix? = Matrix().takeIf { stretch > 0f && matrix.invert(it) }
    val density: Float = max(hypot(values[0], values[3]), hypot(values[1], values[4]))

    fun placed(group: CanvasGroup) = with {
        preTranslate(group.dx, group.dy)
        preRotate(group.turn)
        preScale(group.scale_x ?: 1f, group.scale_y ?: 1f)
    }

    fun moved(dx: Float, dy: Float) = with { preTranslate(dx, dy) }

    private fun with(change: Matrix.() -> Unit) = CanvasPlace(Matrix(matrix).apply(change), seen, ground)

    fun clipped(clip: CanvasClip?, path: (CanvasClip) -> AndroidPath): CanvasPlace {
        if (clip == null || clip.out_) return this
        return CanvasPlace(matrix, covered(path(clip).box()), ground)
    }

    fun covered(box: RectF): RectF = RectF(box).also(matrix::mapRect).cut(seen)

    /** What has to be drawn for a blur of [reach] pixels and a shadow moved by [dx] and [dy] pixels to be whole. */
    fun widened(reach: Float, dx: Float, dy: Float): CanvasPlace {
        val wide = RectF(seen).apply {
            union(RectF(seen).apply { offset(-dx, -dy) })
            inset(-reach, -reach)
        }
        return CanvasPlace(matrix, wide.cut(ground), ground)
    }

    companion object {
        fun whole(matrix: Matrix, width: Int, height: Int): CanvasPlace {
            val seen = RectF(0f, 0f, width.toFloat(), height.toFloat())
            val spare = max(width, height) * GROUND_SHARE
            return CanvasPlace(matrix, seen, RectF(seen).apply { inset(-spare, -spare) })
        }
    }
}

internal fun RectF.cut(other: RectF): RectF = apply { if (!intersect(other)) setEmpty() }

internal fun RectF.outer(): Rect = Rect().also(::roundOut)

@Suppress("DEPRECATION")
internal fun AndroidPath.box(): RectF = RectF().also { computeBounds(it, true) }
