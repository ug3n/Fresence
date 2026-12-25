package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyPainter
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val Noon = Instant.parse("2026-10-15T10:00:00Z")
private val Colors = SkyColors(Color.White, Color(0xFFB0C4FF), Color(0xFF3050B0), Color.Black, 0.4f)

class SkyNarrowTileTest {
    @Test
    fun aWideClearSkyNarrowerThanItsTextGapDrawsWithoutCrashing() {
        val moments = listOf(
            Noon - 5.hours to Noon + 7.hours,
            Noon + 2.hours to Noon + 12.hours,
            Noon - 10.minutes to Noon + 10.hours,
        )
        moments.forEach { (sunrise, sunset) ->
            val weather = WeatherNow("London", WeatherCondition.WEATHER_CONDITION_CLEAR, 12.0, sunrise = sunrise, sunset = sunset)
            val painter = SkyPainter(SkyScene(weather, Noon), wide = true, textShare = 0.62f)
            listOf(Size(20f, 10f), Size(1f, 88f), Size(40f, 1f)).forEach { size ->
                val bitmap = ImageBitmap(size.width.toInt(), size.height.toInt())
                CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(bitmap), size) {
                    with(painter) {
                        drawClear(Colors, 0L)
                        drawDuskGlare(Colors)
                    }
                }
            }
        }
    }
}
