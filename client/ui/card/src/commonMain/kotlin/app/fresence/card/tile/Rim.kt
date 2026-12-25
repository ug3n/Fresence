package app.fresence.card.tile

import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import kotlin.jvm.JvmInline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor

private const val RIM_BINS = 360
private const val RIM_SAMPLES = 4000
private const val FULL_TURN = 2 * PI

@JvmInline
internal value class UnitGrid(private val u: Float) {
    operator fun invoke(x: Float, y: Float) = Offset(x * u, y * u)
}

class Rim(val center: Offset, private val radii: FloatArray, val side: Float) {
    private fun radius(turns: Float): Float {
        val x = ((turns % 1f + 1f) % 1f) * RIM_BINS
        val i = x.toInt() % RIM_BINS
        val f = x - floor(x)
        return radii[i] * (1 - f) + radii[(i + 1) % RIM_BINS] * f
    }

    fun point(turns: Float, inset: Float): Offset = center + handTip(turns, radius(turns) - inset)

    fun arc(from: Float, sweep: Float, inset: Float): Path = Path().apply {
        val steps = maxOf(2, (abs(sweep) * RIM_BINS).toInt())
        repeat(steps + 1) { k ->
            val p = point(from + sweep * k / steps, inset)
            if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
    }
}

fun CacheDrawScope.rimOf(shape: Shape): Rim {
    val path = when (val outline = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Generic -> outline.path
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
    }
    val measure = PathMeasure().apply { setPath(path, true) }
    val radii = FloatArray(RIM_BINS)
    repeat(RIM_SAMPLES) { k ->
        val d = measure.getPosition(measure.length * k / RIM_SAMPLES) - size.center
        val turns = ((atan2(d.x, -d.y) / FULL_TURN).toFloat() + 1f) % 1f
        val bin = (turns * RIM_BINS).toInt() % RIM_BINS
        radii[bin] = maxOf(radii[bin], d.getDistance())
    }
    return Rim(size.center, radii, size.minDimension)
}
