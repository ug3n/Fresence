package app.fresence.card.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val FULL_WIND_KMPH = 80f
private const val BASE_LEVEL = 0.4f
private const val DECK_WIND_PUSH = 0.4f
private const val DECK_BASE_WIND_KMPH = 60f
private const val DECK_BASE_BOOST_CAP = 2.5f
private const val SHEET_STREAKS = 30
private const val SHEET_FLAKES = 26
private val SheetStreakWidth = 1.1.dp
private val SheetFlakeSize = 1.1.dp

internal fun windLevel(windKmph: Float): Float = if (windKmph < STRONG_WIND_KMPH) {
    0f
} else {
    lerp(BASE_LEVEL, 1f, ((windKmph - STRONG_WIND_KMPH) / (FULL_WIND_KMPH - STRONG_WIND_KMPH)).coerceIn(0f, 1f))
}

// How much faster the cloud deck slides than its calm-sky pace. Below the strong-wind threshold this is the
// plain wind speed term, above it a push that grows with the wind level.
internal fun deckWindBoost(windKmph: Float): Float =
    (1 + windKmph / DECK_BASE_WIND_KMPH).coerceAtMost(DECK_BASE_BOOST_CAP) * (1 + DECK_WIND_PUSH * windLevel(windKmph))

// The tear a baked cloud sprite carries: 0 below the strong-wind threshold, else the wind level, signed by
// the direction the wind blows (+1 to the right), bucketed so sprites are shared between nearby hours.
internal fun cloudTear(windKmph: Float, rightward: Boolean): Float {
    val level = windLevel(windKmph)
    if (level <= 0f) return 0f
    val bucketed = kotlin.math.round(level * TEAR_STEPS) / TEAR_STEPS
    return if (rightward) bucketed else -bucketed
}

internal const val TEAR_STEPS = 5f

private fun unitStreak(color: Color): Brush = Brush.linearGradient(listOf(Color.Transparent, color), Offset(0f, -1f), Offset.Zero)

// A gust curtain: on a surge of rain or snow a band of denser rain or blown flakes sweeps through, leaning
// with the surge. Everything else about wind lives in the cloud deck (speed, torn sprites) and in the
// round 15 tilt of the falling drops.
internal class SkyWind(private val scene: SkyScene, private val deck: BankDeck?) {
    private var streakColor: Color? = null
    private var streakBrush: Brush? = null

    private fun streaks(color: Color): Brush = streakBrush?.takeIf { streakColor == color } ?: unitStreak(color).also {
        streakColor = color
        streakBrush = it
    }

    fun DrawScope.draw(t: Long, color: Color?, calmAt: DrawScope.(Offset) -> Float) {
        val gusts = scene.gusts ?: return
        color ?: return
        val age = gusts.age(t)
        if (age !in 0f..1f) return
        val direction = if (scene.windTilt < 0) -1 else 1
        val surge = gusts.surgeAt(t)
        val envelope = sin(PI * age).toFloat() * gusts.strength(surge)
        val width = size.minDimension * 0.55f + size.width * 0.2f
        val top = (deck?.fallTop ?: 0f) * size.height
        val extent = size.height - top
        val travelled = lerp(-width * 0.5f, size.width + width * 0.5f, age)
        val center = Offset(if (direction > 0) travelled else size.width - travelled, top + extent / 2)
        val lean = -gustTilt(scene.windTilt, gusts.factor(t))
        val radians = lean * PI.toFloat() / 180
        val rainy = scene.showsRain || scene.showsDrizzle
        withTransform({
            translate(center.x, center.y)
            rotate(lean, Offset.Zero)
        }) {
            repeat(if (rainy) SHEET_STREAKS else SHEET_FLAKES) { i ->
                val local = Offset((hash(i + 200) - 0.5f) * width * (0.4f + 0.6f * hash(i + 201)), 0f)
                val fallMs = loopMs((if (rainy) 420f else 1600f) * (0.8f + 0.4f * hash(i + 202)))
                val progress = ((t + hash(i + 203) * fallMs) % fallMs) / fallMs
                val length = extent * 0.17f * (0.8f + 0.4f * hash(i + 204))
                val y = -extent / 2 + (extent + length) * progress
                val at = Offset(local.x, y)
                val world = center + Offset(at.x * cos(radians) - at.y * sin(radians), at.x * sin(radians) + at.y * cos(radians))
                val edge = (1 - (2 * abs(local.x) / width).let { it * it }).coerceAtLeast(0f)
                val shown = envelope * edge * (minOf(progress, 1 - progress) * 6f).coerceAtMost(1f) * calmAt(world)
                if (rainy) {
                    withTransform({
                        translate(at.x, at.y)
                        scale(1f, length, Offset.Zero)
                    }) { drawLine(streaks(color), Offset(0f, -1f), Offset.Zero, SheetStreakWidth.toPx(), StrokeCap.Butt, alpha = shown) }
                } else {
                    drawCircle(color, SheetFlakeSize.toPx() * (1f + hash(i + 205)), at, alpha = shown)
                }
            }
        }
    }
}
