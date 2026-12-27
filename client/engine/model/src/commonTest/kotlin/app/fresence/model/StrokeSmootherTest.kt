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
    private fun smoothed(raw: List<Pair<Float, Float>>, smoothing: Float): List<GridPoint> {
        val smoother = StrokeSmoother(smoothing)
        raw.forEach { (x, y) -> smoother.add(x, y) }
        return smoother.finish()
    }

    private fun jittered(seed: Int): List<Pair<Float, Float>> {
        val random = Random(seed)
        return (0..60).map { 100f + it * 10 to 500f + (random.nextFloat() - 0.5f) * 14 }
    }

    private fun rounded(raw: List<Pair<Float, Float>>) = raw.map { (x, y) -> GridPoint(x.roundToInt(), y.roundToInt()) }

    private fun roughness(points: List<GridPoint>): Double = sqrt(points.sumOf { (it.y - 500.0) * (it.y - 500.0) } / points.size)

    @Test
    fun `jitter gets smaller and a mouse is smoothed harder than a finger`() {
        for (seed in 1..20) {
            val raw = jittered(seed)
            val before = roughness(rounded(raw))
            val touch = roughness(smoothed(raw, TOUCH_SMOOTHING).dropLast(4))
            val mouse = roughness(smoothed(raw, MOUSE_SMOOTHING).dropLast(4))
            assertTrue(touch < 0.8 * before, "seed $seed: touch $touch of $before")
            assertTrue(mouse < 0.7 * before, "seed $seed: mouse $mouse of $before")
            assertTrue(mouse < touch, "seed $seed: mouse $mouse, touch $touch")
        }
    }

    @Test
    fun `a sharp corner stays within fifteen units at ten units a sample`() {
        val raw = (0..20).map { 100f + it * 10 to 100f } + (1..20).map { 300f to 100f + it * 10 }
        for (smoothing in listOf(TOUCH_SMOOTHING, MOUSE_SMOOTHING)) {
            val away = distanceToLine(300.0, 100.0, smoothed(raw, smoothing))
            assertTrue(away <= 15, "smoothing $smoothing cuts the corner by $away")
        }
    }

    @Test
    fun `the finished line ends at the last raw point`() {
        for (seed in 1..20) {
            val raw = jittered(seed)
            assertEquals(rounded(raw).last(), smoothed(raw, MOUSE_SMOOTHING).last())
            assertEquals(rounded(raw).first(), smoothed(raw, MOUSE_SMOOTHING).first())
        }
        assertEquals(listOf(GridPoint(10, 10), GridPoint(900, 40)), smoothed(listOf(10f to 10f, 900f to 40f), MOUSE_SMOOTHING))
    }

    @Test
    fun `catching up with the pointer on a fast arc leaves no kink`() {
        val raw = (0..10).map { 200f + 300 * cos(it * PI / 20).toFloat() to 200f + 300 * sin(it * PI / 20).toFloat() }
        val line = smoothed(raw, MOUSE_SMOOTHING)
        val sharpest = line.windowed(3).maxOf { (a, b, c) ->
            val turn = atan2((c.y - b.y).toDouble(), (c.x - b.x).toDouble()) - atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            abs(atan2(sin(turn), cos(turn))) * 180 / PI
        }
        assertTrue(sharpest <= 18, "turns $sharpest degrees, the input turns 9")
        assertEquals(rounded(raw).last(), line.last())
    }

    @Test
    fun `a pointer held still pulls the line to itself`() {
        val smoother = StrokeSmoother(MOUSE_SMOOTHING)
        smoother.add(100f, 100f)
        repeat(30) { smoother.add(400f, 100f) }
        assertEquals(GridPoint(400, 100), smoother.line.last())
    }

    @Test
    fun `a tap stays a dot`() {
        assertEquals(listOf(GridPoint(300, 400)), smoothed(listOf(300.4f to 399.8f), TOUCH_SMOOTHING))
        assertEquals(listOf(GridPoint(300, 400)), smoothed(List(5) { 300f to 400f }, MOUSE_SMOOTHING))
    }

    @Test
    fun `the line stays on the stroke grid`() {
        val line = smoothed(listOf(-900f to 0f, 5000f to 5000f), TOUCH_SMOOTHING)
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
            touchBytes += packStrokes(listOf(Stroke(8, smoothed(raw, TOUCH_SMOOTHING)))).size
            mouseBytes += packStrokes(listOf(Stroke(8, smoothed(raw, MOUSE_SMOOTHING)))).size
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
