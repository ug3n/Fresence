package app.fresence.card.tile

import app.fresence.card.sky.GLASS
import app.fresence.card.sky.GlobeFlakes
import app.fresence.card.sky.KICK
import app.fresence.card.sky.Mote
import app.fresence.card.sky.Snowstorm
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SnowstormTest {
    private val frame = 1 / 60f

    private fun Snowstorm.run(seconds: Float, each: (Snowstorm) -> Unit = {}) {
        repeat((seconds / frame).toInt()) {
            advance(frame)
            each(this)
        }
    }

    private fun Snowstorm.twoJerks(each: (Snowstorm) -> Unit = {}) {
        shake(0.8f, -0.6f)
        run(2.7f, each)
        shake(-0.9f, -0.45f)
        run(25f, each)
    }

    @Test
    fun snowSettlesAfterAShake() {
        val storm = Snowstorm()
        storm.shake(0.8f, -0.6f)
        assertTrue(storm.moving)

        storm.run(25f)

        assertFalse(storm.moving)
        assertTrue(storm.grains.isEmpty())
    }

    @Test
    fun minutesInTheBackgroundDoNotSettleTheSnow() {
        val storm = Snowstorm()
        storm.shake(0.8f, -0.6f)
        storm.run(0.5f)

        storm.advance(300f)

        assertTrue(storm.moving)
    }

    @Test
    fun driftComesBackWhole() {
        val storm = Snowstorm()

        storm.twoJerks()

        assertEquals(0, storm.dug)
        (-10..10).forEach { assertEquals(0f, storm.dig(it / 10f)) }
        storm.flakes.forEach {
            assertEquals(it.spot!!.x, it.x)
            assertEquals(it.spot.y, it.y)
        }
    }

    @Test
    fun nothingLeavesTheGlass() {
        val storm = Snowstorm()
        fun Mote.inside() = sqrt(x * x + y * y) + size / 2 <= GLASS + 1e-4f
        GlobeFlakes.forEach { assertTrue(sqrt(it.x * it.x + it.y * it.y) + it.size / 2 <= GLASS, "flake spot at ${it.x}, ${it.y} is cut by the glass") }

        storm.twoJerks { s -> (s.grains + s.flakes).forEach { assertTrue(it.inside(), "mote at ${it.x}, ${it.y} left the glass") } }
    }

    @Test
    fun secondJerkKeepsVelocities() {
        val storm = Snowstorm()
        storm.shake(0.8f, -0.6f)
        storm.run(1f)
        val flying = storm.grains.toList()
        val before = flying.map { it.vx to it.vy }

        storm.shake(-1f, 0f)

        assertTrue(flying.all { it in storm.grains })
        flying.zip(before).forEach { (grain, was) ->
            assertEquals(was.first - KICK * 0.6f, grain.vx, 1e-4f)
            assertEquals(was.second, grain.vy, 1e-4f)
        }
    }

    @Test
    fun aPhoneShakeFillsTheLiquidSlowlyInsteadOfThrowingCrumbs() {
        val storm = Snowstorm()
        var most = 0
        var top = 1f
        var fastest = 0f
        listOf(1f, -1f, 1f, -1f).forEach { dx ->
            storm.shake(dx, 0f)
            storm.run(0.19f)
        }
        storm.run(2.2f) { s ->
            most = maxOf(most, s.grains.size)
            top = minOf(top, s.grains.minOfOrNull { it.y } ?: top)
            val speeds = s.grains.map { sqrt(it.vx * it.vx + it.vy * it.vy) }.sorted()
            fastest = maxOf(fastest, speeds.getOrElse(speeds.size / 2) { 0f })
        }

        assertTrue(fastest < 1f, "median grain speed reached $fastest radii/s")
        assertTrue(top < -0.5f, "snow rose only to $top")
        assertTrue(storm.grains.size > most * 0.45f, "${storm.grains.size} of $most grains still float 3 s after the shake")
    }

    @Test
    fun aStormAtRestStaysStill() {
        val storm = Snowstorm()

        storm.run(1f)

        assertFalse(storm.moving)
        assertTrue(storm.grains.isEmpty())
    }
}
