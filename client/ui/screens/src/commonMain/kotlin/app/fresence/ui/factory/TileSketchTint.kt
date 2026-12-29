package app.fresence.ui.factory

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.fresence.model.scene.TileSketch
import app.fresence.model.scene.TileSketchShape
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

private const val SPREAD_MS = 1100
private const val TURN_MS = 700
private const val SWELL = 0.22f
private const val MOTTLE = 0.22f

/** The colours an agent told ahead of its tile, spreading from the middle over those it told before. */
internal class SketchTint {
    private var told: TileSketch? = null
    private var before: TileSketch? = null
    private var since = 0

    fun tell(sketch: TileSketch?, ms: Int) {
        if (sketch == told) return
        before = told
        told = sketch
        since = ms
    }

    /** `tone` is the colour of the block with nothing told, `heat` where the wave over the field has it. */
    fun over(tone: Color, u: Float, v: Float, heat: Float, ms: Int): Color {
        val next = told ?: return tone
        val last = before?.mottled(u, v, heat) ?: tone
        return lerp(last, next.mottled(u, v, heat), smooth(taken(u, v, ms)))
    }

    fun swell(u: Float, v: Float, ms: Int) = if (told == null) 1f else 1f + SWELL * sin(taken(u, v, ms) * PI.toFloat())

    private fun taken(u: Float, v: Float, ms: Int) = part(ms, since + (hypot(u - 0.5f, v - 0.5f) * SPREAD_MS).toInt(), TURN_MS)

    private fun TileSketch.mottled(u: Float, v: Float, heat: Float) = lerp(colourAt(u, v), lerp(Color(background), Color(accent), heat), MOTTLE)
}

internal fun TileSketch.colourAt(u: Float, v: Float) = Color(shapes.lastOrNull { it.holds(u, v) }?.color ?: background)

private fun TileSketchShape.holds(u: Float, v: Float) = if (circle) {
    hypot(u - x - width / 2, v - y - height / 2) <= minOf(width, height) / 2
} else {
    u in x..x + width && v in y..y + height
}
