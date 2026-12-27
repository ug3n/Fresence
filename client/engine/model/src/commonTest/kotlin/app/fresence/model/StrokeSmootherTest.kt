package app.fresence.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StrokeSmootherTest {
    private fun fed(raw: List<Pair<Float, Float>>, lagMs: Float, everyMs: Long = 8): StrokeSmoother {
        val smoother = StrokeSmoother(lagMs)
        raw.forEachIndexed { i, (x, y) -> smoother.add(x, y, i * everyMs) }
        return smoother
    }

    private fun smoothed(raw: List<Pair<Float, Float>>, lagMs: Float): List<GridPoint> = fed(raw, lagMs).finish()

    private fun jittered(seed: Int): List<Pair<Float, Float>> {
        val random = Random(seed)
        return (0..60).map { 100f + it * 10 to 500f + (random.nextFloat() - 0.5f) * 14 }
    }

    private fun rounded(raw: List<Pair<Float, Float>>) = raw.map { (x, y) -> GridPoint(x.roundToInt(), y.roundToInt()) }

    private fun roughness(points: List<GridPoint>): Double = sqrt(points.sumOf { (it.y - 500.0) * (it.y - 500.0) } / points.size)

    @Test
    fun `jitter gets smaller while drawing and smaller again on release`() {
        for (seed in 1..20) {
            val raw = jittered(seed)
            val before = roughness(rounded(raw))
            for (lagMs in listOf(TOUCH_LAG_MS, MOUSE_LAG_MS)) {
                val live = roughness(fed(raw, lagMs).line)
                val released = roughness(smoothed(raw, lagMs).dropLast(4))
                assertTrue(live < 0.85 * before, "seed $seed, lag $lagMs: $live of $before while drawing")
                assertTrue(released < 0.6 * before, "seed $seed, lag $lagMs: $released of $before on release")
            }
            assertTrue(roughness(fed(raw, MOUSE_LAG_MS).line) < roughness(fed(raw, TOUCH_LAG_MS).line), "seed $seed: a mouse is smoothed less than a finger")
        }
    }

    @Test
    fun `the line trails the pointer equally at every event rate`() {
        val behind = listOf(16L, 8L, 4L, 2L).map { everyMs ->
            val raw = (0..320 step everyMs.toInt()).map { 100f + it to 500f }
            raw.last().first - fed(raw, TOUCH_LAG_MS, everyMs).line.last().x
        }
        assertTrue(behind.max() - behind.min() <= 8, "units behind the pointer at 60, 120, 240 and 480 Hz: $behind")
    }

    @Test
    fun `a slow wave keeps its place at every event rate`() {
        fun at(ms: Int) = 100f + ms to 500f + 80 * sin(2 * PI * ms / 320).toFloat()
        val dense = (0..640).map(::at)
        for (everyMs in listOf(16, 8, 4)) {
            val line = fed((0..640 step everyMs).map(::at), TOUCH_LAG_MS, everyMs.toLong()).finish()
            val away = dense.maxOf { (x, y) -> distanceToLine(x.toDouble(), y.toDouble(), line) }
            assertTrue(away <= 12, "$everyMs ms between events: $away units off the hand")
        }
    }

    @Test
    fun `a sharp corner stays within fifteen units at ten units a sample`() {
        val raw = (0..20).map { 100f + it * 10 to 100f } + (1..20).map { 300f to 100f + it * 10 }
        for (lagMs in listOf(TOUCH_LAG_MS, MOUSE_LAG_MS)) {
            val away = distanceToLine(300.0, 100.0, smoothed(raw, lagMs))
            assertTrue(away <= 15, "lag $lagMs cuts the corner by $away")
        }
    }

    @Test
    fun `the finished line ends at the last raw point`() {
        for (seed in 1..20) {
            val raw = jittered(seed)
            assertEquals(rounded(raw).last(), smoothed(raw, MOUSE_LAG_MS).last())
            assertEquals(rounded(raw).first(), smoothed(raw, MOUSE_LAG_MS).first())
        }
        assertEquals(listOf(GridPoint(10, 10), GridPoint(900, 40)), smoothed(listOf(10f to 10f, 900f to 40f), MOUSE_LAG_MS))
    }

    @Test
    fun `catching up with the pointer on a fast arc leaves no kink`() {
        val raw = (0..10).map { 200f + 300 * cos(it * PI / 20).toFloat() to 200f + 300 * sin(it * PI / 20).toFloat() }
        val line = smoothed(raw, MOUSE_LAG_MS)
        val sharpest = line.windowed(3).maxOf { (a, b, c) ->
            val turn = atan2((c.y - b.y).toDouble(), (c.x - b.x).toDouble()) - atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            abs(atan2(sin(turn), cos(turn))) * 180 / PI
        }
        assertTrue(sharpest <= 18, "turns $sharpest degrees, the input turns 9")
        assertEquals(rounded(raw).last(), line.last())
    }

    @Test
    fun `a pointer held still pulls the line to itself`() {
        val smoother = StrokeSmoother(MOUSE_LAG_MS)
        smoother.add(100f, 100f, 0)
        repeat(30) { smoother.add(400f, 100f, (it + 1) * 8L) }
        assertEquals(GridPoint(400, 100), smoother.line.last())
    }

    @Test
    fun `a tap stays a dot`() {
        assertEquals(listOf(GridPoint(300, 400)), smoothed(listOf(300.4f to 399.8f), TOUCH_LAG_MS))
        assertEquals(listOf(GridPoint(300, 400)), smoothed(List(5) { 300f to 400f }, MOUSE_LAG_MS))
    }

    @Test
    fun `the line stays on the stroke grid`() {
        val line = smoothed(listOf(-900f to 0f, 5000f to 5000f), TOUCH_LAG_MS)
        assertTrue(line.all { it.x in StrokeGrid && it.y in StrokeGrid }, "$line")
    }

    @Test
    fun `a smoothed jittery line packs no bigger than the raw one`() {
        var rawBytes = 0
        var touchBytes = 0
        var mouseBytes = 0
        for (seed in 1..20) {
            val raw = jittered(seed)
            rawBytes += packStrokes(listOf(Stroke(8, rounded(raw)))).size
            touchBytes += packStrokes(listOf(Stroke(8, smoothed(raw, TOUCH_LAG_MS)))).size
            mouseBytes += packStrokes(listOf(Stroke(8, smoothed(raw, MOUSE_LAG_MS)))).size
        }
        println("ink_packed_bytes raw=${rawBytes / 20} touch=${touchBytes / 20} mouse=${mouseBytes / 20}")
        assertTrue(touchBytes <= rawBytes, "touch $touchBytes, raw $rawBytes")
        assertTrue(mouseBytes <= rawBytes, "mouse $mouseBytes, raw $rawBytes")
    }

    private fun distanceToLine(x: Double, y: Double, line: List<GridPoint>): Double = line.zipWithNext().minOf { (a, b) ->
        val dx = (b.x - a.x).toDouble()
        val dy = (b.y - a.y).toDouble()
        val t = (((x - a.x) * dx + (y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        hypot(x - a.x - t * dx, y - a.y - t * dy)
    }
}
