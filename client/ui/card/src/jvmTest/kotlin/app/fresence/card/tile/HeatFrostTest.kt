package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.sky.BakeCache
import app.fresence.card.sky.HeatCache
import app.fresence.card.sky.SKY_LOOP_MS
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.diamondDustVisible
import app.fresence.card.sky.heatLevel
import app.fresence.card.sky.paintDust
import app.fresence.card.sky.paintHeat
import app.fresence.card.sky.rimeFeathers
import app.fresence.card.sky.rimeImage
import fresence.content.v1.WeatherCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class HeatFrostTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)
    private val unit = 2f
    private val side = 360f

    private fun weather(feelsC: Double, condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_CLEAR, tempC: Double = feelsC, day: Boolean = true) =
        WeatherNow(
            place = "",
            tempC = tempC,
            feelsC = feelsC,
            condition = condition,
            sunrise = if (day) now - 5.hours else now - 15.hours,
            sunset = if (day) now + 7.hours else now - 3.hours,
        )

    private fun colors(dark: Boolean) = if (dark) {
        SkyColors(Color.White, Color(0xFFB0C6FF), Color(0xFF445E91), Color.Black, 0f)
    } else {
        SkyColors(Color.Black, Color(0xFF445E91), Color(0xFFB0C6FF), Color.Black, 0f)
    }

    private fun render(w: Int = side.toInt(), h: Int = side.toInt(), draw: DrawScope.() -> Unit): IntArray {
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(unit), LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat()), draw)
        return IntArray(w * h).also { image.readPixels(it) }
    }

    private fun IntArray.opacity(): Double = sumOf { (it ushr 24).toDouble() } / 255.0

    private val open: (Offset) -> Float = { 1f }

    @Test
    fun rimeReachesFurtherInTheHarderTheFrost() {
        val reach = listOf(0.2f, 0.5f, 1f).map { level ->
            rimeFeathers(side, side, unit, level).strokes.maxOf { it.depth(side, side) }
        }
        assertTrue(reach[0] < reach[1] && reach[1] < reach[2], "reach by level $reach")
        val counts = listOf(0.2f, 1f).map { rimeFeathers(side, side, unit, it).strokes.size }
        assertTrue(counts[0] < counts[1], "more feathers at full frost $counts")
    }

    @Test
    fun rimeIsDenserInTheCornersThanAlongTheEdge() {
        val strokes = rimeFeathers(side, side, unit, 1f).strokes
        val zone = side * 0.2f
        fun inkIn(x: Float, y: Float) = strokes.sumOf { stroke ->
            (1 until stroke.size).sumOf { j ->
                val inside = stroke.xs[j] in x..(x + zone) && stroke.ys[j] in y..(y + zone)
                if (inside) hypot(stroke.xs[j] - stroke.xs[j - 1], stroke.ys[j] - stroke.ys[j - 1]).toDouble() else 0.0
            }
        }
        val corner = inkIn(0f, 0f)
        val middle = inkIn(side / 2 - zone / 2, 0f)
        assertTrue(corner > middle * 1.2, "corner $corner against edge middle $middle")
    }

    @Test
    fun rimeLeavesTheMiddleOfTheTileClear() {
        val pixels = render { drawImage(rimeImage(side.toInt(), side.toInt(), Density(unit), 1f, night = false, dark = true, calm = open)) }
        val w = side.toInt()
        val core = (w / 3 until 2 * w / 3).sumOf { y -> (w / 3 until 2 * w / 3).sumOf { x -> (pixels[y * w + x] ushr 24).toDouble() } } / 255.0
        assertEquals(0.0, core, 1.0, "no frost in the middle third")
        assertTrue(pixels.opacity() > 2000, "frost covers the border")
    }

    @Test
    fun heavierFrostCoversMoreOfTheTile() {
        val light = render { drawImage(rimeImage(side.toInt(), side.toInt(), Density(unit), 0.2f, night = false, dark = true, calm = open)) }.opacity()
        val heavy = render { drawImage(rimeImage(side.toInt(), side.toInt(), Density(unit), 1f, night = false, dark = true, calm = open)) }.opacity()
        assertTrue(heavy > light * 1.5, "full frost $heavy against first frost $light")
    }

    @Test
    fun rimeStaysOffTextZones() {
        val textBlock: (Offset) -> Float = { if (it.x < side / 2) 0f else 1f }
        val pixels = render { drawImage(rimeImage(side.toInt(), side.toInt(), Density(unit), 1f, night = false, dark = true, calm = textBlock)) }
        val w = side.toInt()
        fun ice(xs: IntRange) = (0 until w).sumOf { y -> xs.count { x -> (pixels[y * w + x] ushr 24) > 90 } }
        val left = ice(0 until w / 2 - 20)
        val right = ice(w / 2 + 20 until w)
        assertTrue(left < right * 0.35, "left $left right $right")
    }

    @Test
    fun nightRimeStaysBlueNotGrey() {
        val pixels = render { drawImage(rimeImage(side.toInt(), side.toInt(), Density(unit), 1f, night = true, dark = true, calm = open)) }
        val solid = pixels.filter { (it ushr 24) > 100 }
        assertTrue(solid.size > 500, "enough ice to judge ${solid.size}")
        val tint = solid.map { ((it and 0xFF) - ((it shr 16) and 0xFF)) / 255.0 }.average()
        assertTrue(tint > 0.08, "ice is bluer than red by $tint")
        val brightness = solid.map { (((it shr 16) and 0xFF) + ((it shr 8) and 0xFF) + (it and 0xFF)) / 765.0 }.average()
        assertTrue(brightness > 0.6, "ice stays bright on a dark night: $brightness")
    }

    @Test
    fun diamondDustOnlyInClearAirUnderMinusTwenty() {
        assertTrue(diamondDustVisible(weather(-21.0)))
        assertTrue(diamondDustVisible(weather(-30.0, WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, day = false)))
        assertFalse(diamondDustVisible(weather(-20.0)), "-20 is the edge, not under it")
        assertFalse(diamondDustVisible(weather(-25.0, WeatherCondition.WEATHER_CONDITION_CLOUDS)))
        assertFalse(diamondDustVisible(weather(-25.0, WeatherCondition.WEATHER_CONDITION_SNOW)))
        assertFalse(diamondDustVisible(weather(-25.0, WeatherCondition.WEATHER_CONDITION_FOG)))
        assertTrue(SkyScene(weather(-24.0), now).showsDust)
        assertFalse(SkyScene(weather(-12.0), now).showsDust)
    }

    @Test
    fun dustGlintsStayOffTextZones() {
        val textBlock: (Offset) -> Float = { 0f }
        val hidden = render { paintDust(colors(dark = true), night = false, t = 1500, sceneStart = 0f, calm = textBlock) }.opacity()
        val shown = render { paintDust(colors(dark = true), night = false, t = 1500, sceneStart = 0f, calm = open) }.opacity()
        assertEquals(0.0, hidden)
        assertTrue(shown > 0.0)
    }

    @Test
    fun heatShimmerLoopsWithoutASeam() {
        val cache = HeatCache()
        val head = render { paintHeat(colors(dark = true), 1f, night = false, t = 0, cache = cache, calm = open) }
        val tail = render { paintHeat(colors(dark = true), 1f, night = false, t = SKY_LOOP_MS, cache = HeatCache(), calm = open) }
        assertTrue(head.contentEquals(tail), "a frame at the loop end equals the first")
    }

    @Test
    fun heatGrowsWithTheLevel() {
        val first = render { paintHeat(colors(dark = true), heatLevel(weather(32.0)), night = false, t = 2500, cache = HeatCache(), calm = open) }.opacity()
        val full = render { paintHeat(colors(dark = true), heatLevel(weather(38.0)), night = false, t = 2500, cache = HeatCache(), calm = open) }.opacity()
        assertTrue(full > first * 1.4, "full heat $full against first heat $first")
    }

    @Test
    fun nightHeatIsWarmNotGrey() {
        val pixels = render { paintHeat(colors(dark = true), 1f, night = true, t = 2500, cache = HeatCache(), calm = open) }
        val glow = pixels.filter { (it ushr 24) > 40 }
        assertTrue(glow.size > 5000, "night heat has a glow ${glow.size}")
        val warm = glow.map { (((it shr 16) and 0xFF) - (it and 0xFF)) / 255.0 }.average()
        assertTrue(warm > 0.2, "red leads blue by $warm")
    }

    @Test
    fun heatLooksOnlyFromThirtyTwoFeelsLike() {
        assertFalse(SkyScene(weather(31.9), now).showsHaze)
        assertEquals(0f, SkyScene(weather(31.9), now).hazeLevel)
        assertTrue(SkyScene(weather(32.0), now).showsHaze)
        assertTrue(SkyScene(weather(36.0, day = false), now).showsHaze, "a hot clear night has its own variant")
        assertFalse(SkyScene(weather(36.0, WeatherCondition.WEATHER_CONDITION_RAIN), now).showsHaze)
    }

    @Test
    fun rimeGeometryIsStable() {
        val a = rimeFeathers(side, side, unit, 0.6f).strokes
        val b = rimeFeathers(side, side, unit, 0.6f).strokes
        assertEquals(a.size, b.size)
        assertTrue(a.indices.all { a[it].xs.contentEquals(b[it].xs) && a[it].ys.contentEquals(b[it].ys) })
    }

    @Test
    fun frostOfEveryLiveTileStaysWhenTheLiveSetFillsTheCache() {
        val limit = 4
        val cache = BakeCache<String>(limit, CoroutineScope(Dispatchers.Unconfined))
        var bakes = 0
        fun frame(keys: List<String>) = keys.map {
            cache.get(it) {
                bakes++
                ImageBitmap(2, 2)
            }
        }
        frame(listOf("old-1", "old-2"))
        val live = listOf("a", "b", "c", "d")
        repeat(3) { frame(live) }
        val settled = bakes
        repeat(20) { round ->
            val shown = frame(live)
            assertTrue(shown.all { it != null }, "round $round drew a tile without frost: ${shown.map { it != null }}")
        }
        assertEquals(settled, bakes, "a settled set is not rebaked")
    }
}
