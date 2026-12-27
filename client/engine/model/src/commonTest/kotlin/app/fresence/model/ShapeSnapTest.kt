package app.fresence.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private typealias P = Pair<Double, Double>

class ShapeSnapTest {
    private fun turned(p: P, degrees: Double, about: P = 500.0 to 500.0): P {
        val a = degrees * PI / 180
        val x = p.first - about.first
        val y = p.second - about.second
        return about.first + x * cos(a) - y * sin(a) to about.second + x * sin(a) + y * cos(a)
    }

    private fun walk(corners: List<P>, step: Double = 8.0): List<P> = corners.zipWithNext().flatMap { (a, b) ->
        val count = max(1, (hypot(b.first - a.first, b.second - a.second) / step).roundToInt())
        (0 until count).map { a.first + (b.first - a.first) * it / count to a.second + (b.second - a.second) * it / count }
    } + corners.last()

    private fun curve(from: Double, to: Double, count: Int = 90, at: (Double) -> P): List<P> = (0..count).map { at(from + (to - from) * it / count) }

    private fun drawn(path: List<P>, jitter: Double, seed: Int): List<GridPoint> {
        val random = Random(seed)
        val smoother = StrokeSmoother(TOUCH_SMOOTHING)
        path.forEach { (x, y) ->
            smoother.add((x + (random.nextDouble() - 0.5) * 2 * jitter).toFloat(), (y + (random.nextDouble() - 0.5) * 2 * jitter).toFloat())
        }
        return smoother.finish()
    }

    private fun raw(path: List<P>, jitter: Double, seed: Int): List<GridPoint> {
        val random = Random(seed)
        return path.map { (x, y) ->
            GridPoint(
                (x + (random.nextDouble() - 0.5) * 2 * jitter).roundToInt(),
                (y + (random.nextDouble() - 0.5) * 2 * jitter).roundToInt(),
            )
        }
    }

    private fun both(path: List<P>, jitter: Double, seed: Int) = listOf(drawn(path, jitter, seed), raw(path, jitter, seed))

    private fun distance(p: GridPoint, at: P) = hypot(p.x - at.first, p.y - at.second)

    private fun assertSurvivesPacking(shape: List<GridPoint>) {
        assertEquals(listOf(Stroke(8, shape)), unpackStrokes(packStrokes(listOf(Stroke(8, shape)))))
    }

    // The curve the card draws through a stroke's points.
    private fun rendered(points: List<GridPoint>): List<P> {
        var from = points.first().x.toDouble() to points.first().y.toDouble()
        val out = mutableListOf(from)
        points.zipWithNext().dropLast(1).forEach { (control, next) ->
            val mid = (control.x + next.x) / 2.0 to (control.y + next.y) / 2.0
            out += curve(0.0, 1.0, 40) { t ->
                val u = 1 - t
                u * u * from.first + 2 * u * t * control.x + t * t * mid.first to
                    u * u * from.second + 2 * u * t * control.y + t * t * mid.second
            }
            from = mid
        }
        out += walk(listOf(from, points.last().x.toDouble() to points.last().y.toDouble()), 2.0)
        return out
    }

    private fun near(at: P, line: List<P>) = line.minOf { hypot(it.first - at.first, it.second - at.second) }

    @Test
    fun `a shaky straight line becomes its two ends`() {
        for (length in listOf(100.0, 400.0, 900.0)) {
            for (degrees in listOf(0.0, 37.0, 90.0, 135.0, 200.0, 315.0)) {
                for (seed in 1..5) {
                    val a = turned(500 - length / 2 to 500.0, degrees)
                    val b = turned(500 + length / 2 to 500.0, degrees)
                    for (stroke in both(walk(listOf(a, b)), 4.0, seed)) {
                        val shape = assertNotNull(snapShape(stroke), "length $length at $degrees seed $seed")
                        assertEquals(2, shape.size)
                        assertTrue(distance(shape.first(), a) <= 6 && distance(shape.last(), b) <= 6, "$shape, $a $b")
                    }
                }
            }
        }
    }

    @Test
    fun `a rough circle becomes a circle`() {
        for (radius in listOf(50.0, 150.0, 400.0)) {
            for (sweep in listOf(330.0, -360.0, 385.0)) {
                for (seed in 1..5) {
                    val start = seed * 71.0
                    val path = curve(start, start + sweep) { turned(500 + radius to 500.0, it) }
                    for (stroke in both(path, radius * 0.04, seed)) {
                        val what = "radius $radius sweep $sweep seed $seed"
                        val shape = assertNotNull(snapShape(stroke), what)
                        assertEquals(shape.first(), shape.last(), what)
                        val radii = shape.map { distance(it, 500.0 to 500.0) }
                        assertTrue(radii.all { abs(it - radius) <= radius * 0.08 + 2 }, "$what: ${radii.min()}..${radii.max()}")
                        assertSurvivesPackingLoosely(shape)
                    }
                }
            }
        }
    }

    private fun assertSurvivesPackingLoosely(shape: List<GridPoint>) {
        val kept = assertNotNull(unpackStrokes(packStrokes(listOf(Stroke(8, shape))))).single().points
        val line = rendered(kept)
        assertTrue(shape.all { near(it.x.toDouble() to it.y.toDouble(), line) <= 3 }, "$shape became $kept")
    }

    @Test
    fun `a rough ellipse keeps its axes and turn`() {
        for ((a, b) in listOf(300.0 to 150.0, 200.0 to 60.0, 90.0 to 55.0)) {
            for (degrees in listOf(0.0, 30.0, 90.0, 135.0)) {
                for (seed in 1..5) {
                    val path = curve(0.0, if (seed % 2 == 0) 355.0 else -370.0) {
                        turned(500 + a * cos(it * PI / 180) to 500 + b * sin(it * PI / 180), degrees)
                    }
                    for (stroke in both(path, b * 0.04, seed)) {
                        val what = "$a x $b at $degrees seed $seed"
                        val shape = assertNotNull(snapShape(stroke), what)
                        assertEquals(shape.first(), shape.last(), what)
                        val off = shape.maxOf { point -> near(point.x.toDouble() to point.y.toDouble(), path) }
                        assertTrue(off <= b * 0.1 + 4, "$what: $off away from what was meant")
                        assertSurvivesPackingLoosely(shape)
                    }
                }
            }
        }
    }

    @Test
    fun `a rough rectangle gets sharp corners that survive packing and drawing`() {
        for ((w, h) in listOf(300.0 to 300.0, 500.0 to 180.0, 120.0 to 80.0)) {
            for (degrees in listOf(0.0, 30.0, 45.0, 90.0, 160.0)) {
                for (seed in 1..5) {
                    val corners = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1)
                        .map { (i, j) -> turned(500 + i * w / 2 to 500 + j * h / 2, degrees) }
                    val midEdge = (corners[0].first + corners[1].first) / 2 to (corners[0].second + corners[1].second) / 2
                    val round = when {
                        seed % 2 == 0 -> listOf(midEdge) + corners.drop(1) + corners[0] + midEdge
                        else -> corners.reversed() + corners.last()
                    }
                    for (stroke in both(walk(round), h * 0.025, seed)) {
                        val what = "$w x $h at $degrees seed $seed"
                        val shape = assertNotNull(snapShape(stroke), what)
                        assertEquals(shape.first(), shape.last(), what)
                        assertSurvivesPacking(shape)
                        val line = rendered(shape)
                        val tolerance = h * 0.05 + 6
                        assertTrue(corners.all { near(it, line) <= tolerance }, "$what: corners ${corners.map { near(it, line) }}")
                        val outline = walk(corners + corners.first(), 2.0)
                        assertTrue(line.all { near(it, outline) <= tolerance }, "$what: strays ${line.maxOf { near(it, outline) }}")
                    }
                }
            }
        }
    }

    @Test
    fun `a shape drawn almost level is levelled`() {
        val corners = listOf(300.0 to 400.0, 700.0 to 400.0, 700.0 to 600.0, 300.0 to 600.0).map { turned(it, 4.0) }
        val shape = assertNotNull(snapShape(drawn(walk(corners + corners.first()), 3.0, 1)))
        val rows = shape.map { it.y }
        assertTrue(shape.count { abs(it.y - rows.min()) <= 1 } >= 2 && shape.count { abs(it.y - rows.max()) <= 1 } >= 2, "$shape")
    }

    private fun assertNeverSnaps(name: String, path: List<P>, jitter: Double = 3.0) {
        for (seed in 1..10) {
            for (stroke in both(path, jitter, seed)) assertNull(snapShape(stroke), "$name seed $seed")
        }
    }

    @Test
    fun `handwriting stays as drawn`() {
        assertNeverSnaps("loops", curve(0.0, 8 * PI, 200) { 200 + 18 * it - 30 * sin(it) to 500 - 40 * cos(it) })
        assertNeverSnaps("humps", curve(0.0, 6 * PI, 200) { 200 + 25 * it to 500 - 50 * abs(sin(it)) })
        assertNeverSnaps("flat word", curve(0.0, 10 * PI, 250) { 100 + 25 * it to 500 + 35 * sin(it) })
        assertNeverSnaps("letter s", walk(listOf(560.0 to 320.0, 440.0 to 300.0, 420.0 to 420.0, 580.0 to 520.0, 540.0 to 660.0, 400.0 to 620.0)))
        assertNeverSnaps("check mark", walk(listOf(300.0 to 500.0, 400.0 to 620.0, 700.0 to 300.0)))
    }

    @Test
    fun `a zigzag stays as drawn`() {
        assertNeverSnaps("wide", walk(List(8) { 150.0 + it * 90 to if (it % 2 == 0) 400.0 else 560.0 }))
        assertNeverSnaps("scratched over", walk(List(8) { (if (it % 2 == 0) 200.0 else 700.0) to 480.0 + it * 8 }))
    }

    @Test
    fun `a spiral and a figure eight stay as drawn`() {
        assertNeverSnaps("spiral", curve(0.0, 6 * PI, 200) { 500 + (20 + 14 * it) * cos(it) to 500 + (20 + 14 * it) * sin(it) })
        assertNeverSnaps("tight spiral", curve(0.0, 4 * PI, 200) { 500 + (150 + 6 * it) * cos(it) to 500 + (150 + 6 * it) * sin(it) })
        assertNeverSnaps("eight", curve(0.0, 2 * PI, 160) { 500 + 250 * sin(it) to 500 + 120 * sin(2 * it) })
    }

    @Test
    fun `a heart and other closed figures stay as drawn`() {
        for (size in listOf(6.0, 20.0)) {
            val heart = curve(0.0, 2 * PI, 160) {
                val s = sin(it)
                500 + size * 16 * s * s * s to 500 - size * (13 * cos(it) - 5 * cos(2 * it) - 2 * cos(3 * it) - cos(4 * it))
            }
            assertNeverSnaps("heart $size", heart)
        }
        for (sides in listOf(3, 5)) {
            assertNeverSnaps("polygon $sides", walk(List(sides + 1) { turned(750.0 to 500.0, it * 360.0 / sides - 90) }))
        }
        assertNeverSnaps("star", walk(List(11) { turned((if (it % 2 == 0) 800.0 else 610.0) to 500.0, it * 36.0 - 90) }))
        assertNeverSnaps("half moon", curve(0.0, PI) { 500 + 250 * cos(it) to 500 + 250 * sin(it) } + walk(listOf(250.0 to 500.0, 750.0 to 500.0)))
    }

    @Test
    fun `an open arc stays as drawn`() {
        for (sweep in listOf(60.0, 180.0, 270.0)) {
            assertNeverSnaps("arc $sweep", curve(0.0, sweep) { turned(750.0 to 500.0, it) })
        }
    }

    @Test
    fun `a dot and a tiny mark stay as drawn`() {
        assertNull(snapShape(listOf(GridPoint(10, 10))))
        assertNull(snapShape(emptyList()))
        assertNeverSnaps("tiny circle", curve(0.0, 2 * PI, 40) { 500 + 15 * cos(it) to 500 + 15 * sin(it) }, 1.0)
        assertNeverSnaps("tick", walk(listOf(500.0 to 500.0, 530.0 to 500.0)), 1.0)
    }

    @Test
    fun `a trembling hold at the end does not stop the snap`() {
        val line = walk(listOf(200.0 to 300.0, 700.0 to 450.0))
        val circle = curve(0.0, 360.0) { turned(650.0 to 500.0, it) }
        val rectangle = walk(listOf(300.0 to 300.0, 700.0 to 300.0, 700.0 to 550.0, 300.0 to 550.0, 300.0 to 300.0))
        for ((name, path) in listOf("line" to line, "circle" to circle, "rectangle" to rectangle)) {
            for (seed in 1..10) {
                val random = Random(seed)
                val hold = List(600) {
                    path.last().first + (random.nextDouble() - 0.5) * 16 to path.last().second + (random.nextDouble() - 0.5) * 16
                }
                for (stroke in both(path + hold, 3.0, seed)) {
                    val shape = assertNotNull(snapShape(stroke), "$name seed $seed")
                    val off = shape.maxOf { point -> near(point.x.toDouble() to point.y.toDouble(), walk(path, 2.0)) }
                    assertTrue(off <= 16, "$name seed $seed: $off away from what was meant")
                }
            }
        }
    }

    @Test
    fun `a shape at the edge stays on the stroke grid`() {
        val edge = StrokeGrid.last.toDouble()
        val corners = listOf(edge - 300 to edge - 200, edge to edge - 200, edge to edge, edge - 300 to edge)
        val shape = assertNotNull(snapShape(raw(walk(corners + corners.first()), 0.0, 1)))
        assertTrue(shape.all { it.x in StrokeGrid && it.y in StrokeGrid }, "$shape")
    }

    @Test
    fun `a snapped shape is cheap in a sticker`() {
        val circle = curve(0.0, 2 * PI, 200) { 500 + 450 * cos(it) to 500 + 450 * sin(it) }
        val rectangle = walk(listOf(50.0 to 50.0, 950.0 to 50.0, 950.0 to 950.0, 50.0 to 950.0, 50.0 to 50.0))
        for ((name, path) in listOf("circle" to circle, "rectangle" to rectangle)) {
            val stroke = drawn(path, 4.0, 1)
            val before = packStrokes(listOf(Stroke(8, stroke))).size
            val after = packStrokes(listOf(Stroke(8, assertNotNull(snapShape(stroke))))).size
            println("ink_shape_bytes $name drawn=$before snapped=$after")
            assertTrue(after <= 160, "$name: $after bytes")
        }
    }
}
