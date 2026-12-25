package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.sky.BankLayer
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyPainter
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.SpriteKey
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.bakeSprite
import app.fresence.card.sky.bankDeck
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val LineClock = Instant.parse("2026-10-15T10:00:00Z")
private val LineColors = SkyColors(Color.White, Color(0xFFB0C4FF), Color(0xFF3050B0), Color.Black, 0.4f)
private const val LINE_WIDTH = 360
private const val LINE_HEIGHT = 176
private const val BASE_ALPHA = 0.05f
private const val MIN_RAGGED_GAIN = 1.5f
private const val ABOVE_BAND = 0.15f
private const val MIN_ABOVE_ALPHA = 0.002f
private const val FRAMES = 24
private const val FRAME_STEP_MS = 250L

private class LineRow(val name: String, val condition: WeatherCondition, val mm: Double)

private val Rows = listOf(
    LineRow("rain", WeatherCondition.WEATHER_CONDITION_RAIN, 2.0),
    LineRow("drizzle", WeatherCondition.WEATHER_CONDITION_DRIZZLE, 1.0),
    LineRow("thunder", WeatherCondition.WEATHER_CONDITION_THUNDER, 2.0),
)

class PrecipitationCloudLineTest {
    private fun painter(row: LineRow) = SkyPainter(
        SkyScene(
            WeatherNow(
                "London",
                row.condition,
                9.0,
                precipMm = row.mm,
                windKmh = 10.0,
                windDirDeg = 270.0,
                sunrise = LineClock - 5.hours,
                sunset = LineClock + 7.hours,
            ),
            LineClock,
        ),
        wide = true,
        textShare = 0.72f,
    )

    private fun baseSpread(layer: BankLayer): Float {
        val pixels = bakeSprite(SpriteKey(layer, 1.5f)).toPixelMap()
        val base = (0 until pixels.width).map { x -> (pixels.height - 1 downTo 0).firstOrNull { y -> pixels[x, y].alpha >= BASE_ALPHA } ?: 0 }.sorted()
        return (base[base.size * 9 / 10] - base[base.size / 10]).toFloat() / pixels.height
    }

    @Test
    fun aRainCloudBaseFadesAtADifferentHeightInEachColumn() {
        val failures = bankDeck(WeatherCondition.WEATHER_CONDITION_RAIN)!!.layers.mapNotNull { layer ->
            val flat = baseSpread(layer)
            val ragged = baseSpread(layer.copy(ragged = true))
            "near=${layer.near}: base spread %.3f against %.3f flat".format(ragged, flat).takeIf { ragged < flat * MIN_RAGGED_GAIN }
        }
        assertTrue(failures.isEmpty(), "the cloud base over precipitation runs along one line:\n" + failures.joinToString("\n"))
    }

    @Test
    fun precipitationAlsoFallsAboveTheCloudLine() {
        val failures = Rows.mapNotNull { row ->
            val painter = painter(row)
            val line = (bankDeck(row.condition)!!.fallTop * LINE_HEIGHT).toInt()
            val band = (line - (ABOVE_BAND * LINE_HEIGHT).toInt()).coerceAtLeast(0) until line
            val mean = (0 until FRAMES).map { i ->
                val bitmap = ImageBitmap(LINE_WIDTH, LINE_HEIGHT)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(LINE_WIDTH.toFloat(), LINE_HEIGHT.toFloat())) {
                    with(painter) { drawPrecipitation(LineColors, 2_000L + i * FRAME_STEP_MS) }
                }
                val pixels = bitmap.toPixelMap()
                band.sumOf { y -> (0 until LINE_WIDTH).sumOf { x -> pixels[x, y].alpha.toDouble() } } / (band.count() * LINE_WIDTH)
            }.average()
            "${row.name}: mean alpha %.4f above the cloud line".format(mean).takeIf { mean < MIN_ABOVE_ALPHA }
        }
        assertTrue(failures.isEmpty(), "precipitation starts at one line under the clouds:\n" + failures.joinToString("\n"))
    }
}
