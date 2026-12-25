package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyPainter
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WEATHER_TEXT_FRACTION
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.at
import fresence.content.v1.WeatherCondition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val Clock = Instant.parse("2026-10-15T10:00:00Z")
private const val FRAMES = 24
private const val FRAME_STEP_MS = 25L
private val Anchors = listOf(2_000L, 7_000L, 12_000L, 17_000L)
private const val COLUMN_WINDOW_PX = 12
private const val ROW_WINDOW_PX = 4
private const val MAX_TOP_STEP = 0.045f
private const val MAX_SHOWER_COLUMN_STEP = 0.12f
private val ShowerCells = setOf("showers", "showers-heavy", "snow-showers")
private const val LONG_SHARE_MIN = 0.7f

private class TileSize(val name: String, val width: Int, val height: Int, val wide: Boolean, val textShare: Float)

private val Sizes = listOf(
    TileSize("2x1", 176, 88, true, 0.62f),
    TileSize("2x2", 176, 176, false, WEATHER_TEXT_FRACTION),
    TileSize("4x1", 360, 88, true, 0.72f),
    TileSize("4x2", 360, 176, true, 0.72f),
)

private class Wet(val name: String, val condition: WeatherCondition, val mm: Double, val wind: Double = 10.0, val gust: Double? = null, val snow: Double = 0.0)

private val WetRows = listOf(
    Wet("drizzle", WeatherCondition.WEATHER_CONDITION_DRIZZLE, 1.0),
    Wet("rain", WeatherCondition.WEATHER_CONDITION_RAIN, 2.0),
    Wet("rain-heavy", WeatherCondition.WEATHER_CONDITION_RAIN, 10.0),
    Wet("showers", WeatherCondition.WEATHER_CONDITION_SHOWERS, 1.0),
    Wet("showers-heavy", WeatherCondition.WEATHER_CONDITION_SHOWERS, 10.0),
    Wet("thunder", WeatherCondition.WEATHER_CONDITION_THUNDER, 2.0),
    Wet("hail", WeatherCondition.WEATHER_CONDITION_HAIL, 2.0),
    Wet("freezing", WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, 4.0),
    Wet("sleet", WeatherCondition.WEATHER_CONDITION_SLEET, 4.0, snow = 1.4),
    Wet("snow", WeatherCondition.WEATHER_CONDITION_SNOW, 1.0, snow = 6.0),
    Wet("snow-showers", WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, 1.0, snow = 1.0),
    Wet("snow-grains", WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, 1.0, snow = 1.0),
    Wet("rain-gusts", WeatherCondition.WEATHER_CONDITION_RAIN, 2.0, wind = 45.0, gust = 80.0),
    Wet("snow-gusts", WeatherCondition.WEATHER_CONDITION_SNOW, 1.0, wind = 40.0, gust = 70.0, snow = 1.0),
)

private val DarkColors = SkyColors(Color.White, Color(0xFFB0C4FF), Color(0xFF3050B0), Color.Black, 0.4f)
private val LightColors = SkyColors(Color.Black, Color(0xFF3050B0), Color(0xFFB0C4FF), Color.Black, 0.4f)

class PrecipitationEdgeTest {
    private fun frame(size: TileSize, colors: SkyColors, painter: SkyPainter, t: Long): Array<FloatArray> {
        val bitmap = ImageBitmap(size.width, size.height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(size.width.toFloat(), size.height.toFloat())) {
            with(painter) { drawPrecipitation(colors, t) }
        }
        val pixels = bitmap.toPixelMap()
        return Array(size.height) { y -> FloatArray(size.width) { x -> pixels[x, y].alpha } }
    }

    private fun mean(frames: List<Array<FloatArray>>, size: TileSize): Array<FloatArray> =
        Array(size.height) { y -> FloatArray(size.width) { x -> frames.sumOf { it[y][x].toDouble() }.toFloat() / frames.size } }

    private fun worstWindowStep(profile: List<Float>, window: Int): Float {
        val smooth = profile.windowed(window) { it.average().toFloat() }
        return (window until smooth.size).maxOf { abs(smooth[it] - smooth[it - window]) }
    }

    private fun calmFreeColumns(size: TileSize): IntRange = if (size.wide && size.textShare >= LONG_SHARE_MIN) {
        (size.width * 3 / 10 + 16) until (size.width * 62 / 100 - 16)
    } else {
        0 until size.width
    }

    private fun columnStep(f: Array<FloatArray>, size: TileSize): Float {
        val rows = (size.height / 2) until (size.height * 3 / 4)
        val columns = calmFreeColumns(size).map { x -> rows.map { y -> f[y][x] }.average().toFloat() }
        return worstWindowStep(columns, COLUMN_WINDOW_PX)
    }

    private fun rowStep(f: Array<FloatArray>, size: TileSize): Float {
        val columns = calmFreeColumns(size)
        val rows = (0 until size.height * 3 / 4).map { y -> columns.map { x -> f[y][x] }.average().toFloat() }
        return worstWindowStep(rows, ROW_WINDOW_PX)
    }

    @Test
    fun precipitationHasNoHardEdge() {
        val cases = listOf("dark" to DarkColors, "light" to LightColors).flatMap { (theme, colors) ->
            WetRows.flatMap { row -> Sizes.map { size -> Triple(theme to colors, row, size) } }
        }
        val failures = cases.parallelStream().map { (themed, row, size) ->
            val (theme, colors) = themed
            val weather = WeatherNow(
                "London", row.condition, 5.0, precipMm = row.mm, windKmh = row.wind, windDirDeg = 270.0, gustKmh = row.gust, snowCm = row.snow,
                sunrise = Clock - 5.hours, sunset = Clock + 7.hours,
            )
            val painter = SkyPainter(SkyScene(weather, Clock), size.wide, size.textShare)
            val means = Anchors.map { at -> mean((0 until FRAMES).map { frame(size, colors, painter, at + it * FRAME_STEP_MS) }, size) }
            val column = means.maxOf { columnStep(it, size) }
            val horizontal = means.maxOf { rowStep(it, size) }
            buildList {
                if (row.name in ShowerCells && column > MAX_SHOWER_COLUMN_STEP) add("$theme ${row.name} ${size.name} column step %.3f".format(column))
                if (horizontal > MAX_TOP_STEP) add("$theme ${row.name} ${size.name} top step %.3f".format(horizontal))
            }
        }.toList().flatten()
        assertTrue(failures.isEmpty(), "hard precipitation edges: ${failures.size}\n" + failures.joinToString("\n"))
    }
}
