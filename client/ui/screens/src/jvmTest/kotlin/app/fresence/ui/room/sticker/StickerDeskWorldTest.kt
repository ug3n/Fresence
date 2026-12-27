package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STEP = 0.002f
private const val WIDTH = 1400f
private const val HEIGHT = 1600f
private const val FAST = 3000f

class StickerDeskWorldTest {
    private val d = 2.5f
    private val grid = PileGrid(WIDTH, HEIGHT, d)
    private var bumps = 0
    private val world = DeskWorld(d) { bumps++ }
    private val side = DESK_SIZE_DP * d

    private fun body(x: Float, y: Float) = DeskBody().also { it.place(Pose(Offset(x, y), side, 0f)) }

    private fun run(bodies: List<DeskBody>, seconds: Float, each: (Float) -> Unit = {}) {
        var t = 0f
        while (t < seconds) {
            world.step(bodies, grid, STEP)
            t += STEP
            each(t)
        }
    }

    @Test
    fun aMovingStickerHitsAnotherAndPushesItAlongTheLineOfCentres() {
        val hit = body(300f, 800f).also { it.vx = 500f * d }
        val target = body(300f + side * 0.92f + 10f, 800f)
        run(listOf(hit, target), 0.5f)
        assertTrue(target.x > 300f + side * 0.92f + 40f, "the hit sticker stayed at ${target.x}")
        assertTrue(abs(target.y - 800f) < 5f, "a head-on hit moved the target sideways to ${target.y}")
        assertTrue(bumps >= 1, "a fast hit made no tick")
        assertTrue(hit.x < target.x - side * 0.92f + 1f, "the stickers overlap: ${hit.x} ${target.x}")
    }

    @Test
    fun aGlancingHitSpinsBothStickers() {
        val hit = body(300f, 800f).also { it.vx = 600f * d }
        val target = body(300f + side * 0.92f - 8f, 800f + side * 0.5f)
        run(listOf(hit, target), 0.3f)
        assertTrue(abs(hit.w) > 0.01f && abs(target.w) > 0.01f, "no spin: ${hit.w} ${target.w}")
    }

    @Test
    fun aGentleTouchMakesNoTick() {
        val hit = body(300f, 800f).also { it.vx = 20f * d }
        val target = body(300f + side * 0.92f + 6f, 800f)
        run(listOf(hit, target), 0.5f)
        assertEquals(0, bumps)
    }

    @Test
    fun aStickerFlungAtAnyWallStaysOnTheScreenAndTicksOnTheWall() {
        val bounds = DeskBounds(grid, d)
        for ((vx, vy) in listOf(-FAST to 0f, FAST to 0f, 0f to -FAST, 0f to FAST, FAST to FAST, -FAST to -FAST)) {
            bumps = 0
            val b = body(WIDTH / 2f, HEIGHT / 2f).also {
                it.vx = vx
                it.vy = vy
            }
            run(listOf(b), 3f) {
                val r = b.radius
                assertTrue(b.x - r >= bounds.left - 0.01f && b.x + r <= bounds.right + 0.01f, "left the screen sideways at ${b.x} for ($vx, $vy)")
                assertTrue(b.y - r >= bounds.top - 0.01f && b.y + r <= bounds.bottom + 0.01f, "left the screen vertically at ${b.y} for ($vx, $vy)")
            }
            assertTrue(bumps >= 1, "no tick at the wall for ($vx, $vy)")
        }
    }

    @Test
    fun aReleasedStickerSlidesWithFrictionAndComesToAStop() {
        val b = body(WIDTH / 2f, HEIGHT / 2f).also { it.vx = 700f * d }
        val start = b.x
        run(listOf(b), 0.2f)
        assertTrue(b.x > start + 40f, "no slide")
        run(listOf(b), 6f)
        assertTrue(world.quiet(listOf(b)), "still moving after 6 s: ${b.vx} ${b.vy} ${b.w}")
    }

    @Test
    fun grabbingOffCentreSpinsTheStickerAndGrabbingTheCentreDoesNot() {
        fun pulled(offset: Float): Float {
            val b = body(WIDTH / 2f, HEIGHT / 2f)
            b.gx = offset
            b.dragging = true
            b.fx = b.x + offset
            b.fy = b.y
            run(listOf(b), 0.6f) { t -> b.fy = HEIGHT / 2f + 300f * d * t.coerceAtMost(0.3f) / 0.3f }
            return abs(b.rot)
        }
        assertTrue(pulled(side * 0.4f) > 0.3f, "an off-centre grab did not spin")
        assertTrue(pulled(0f) < 0.02f, "a centre grab spun")
    }

    @Test
    fun theScatterFliesToItsTargetWithoutOvershootWithinHalfASecond() {
        val b = body(WIDTH / 2f, 400f)
        b.size = 250f * d
        val target = Pose(Offset(200f, 1100f), side, 12f)
        b.flyTo(target, 0f)
        var overshoot = 0f
        var arrived = -1f
        run(listOf(b), 1f) { t ->
            overshoot = max(overshoot, max((b.y - target.centre.y).coerceAtLeast(0f), (target.centre.x - b.x).coerceAtLeast(0f)))
            if (arrived < 0f && !b.flying) arrived = t
        }
        assertTrue(arrived in 0.01f..0.6f, "arrived after $arrived s")
        assertTrue(overshoot < d, "overshot by $overshoot px")
        assertEquals(target.centre.x, b.x, 0.01f)
        assertEquals(side, b.size, 0.01f)
    }

    @Test
    fun theDeskPosesFitTheWallsForAnyCount() {
        val bounds = DeskBounds(grid, d)
        for (count in 1..14) {
            deskPoses(count, grid, d).forEach {
                val r = it.size * 0.46f
                assertTrue(it.centre.x - r >= bounds.left && it.centre.x + r <= bounds.right, "count $count: ${it.centre}")
                assertTrue(it.centre.y - r >= bounds.top && it.centre.y + r <= bounds.bottom, "count $count: ${it.centre}")
            }
        }
    }

    @Test
    fun aShakeSlidesEveryStickerAndLeavesThemOnTheScreen() {
        val bounds = DeskBounds(grid, d)
        val bodies = deskPoses(10, grid, d).map { pose -> DeskBody().also { it.place(pose) } }
        val before = bodies.map { Offset(it.x, it.y) }
        world.jolt(bodies, Offset(0f, 1f))
        run(bodies, 6f) {
            bodies.forEach { b ->
                assertTrue(b.x - b.radius >= bounds.left - 0.01f && b.x + b.radius <= bounds.right + 0.01f, "shaken off the side to ${b.x}")
                assertTrue(b.y - b.radius >= bounds.top - 0.01f && b.y + b.radius <= bounds.bottom + 0.01f, "shaken off the end to ${b.y}")
            }
        }
        val slid = bodies.zip(before) { b, from -> (Offset(b.x, b.y) - from).getDistance() }
        assertTrue(slid.count { it > 10f * d } >= bodies.size / 2, "the shake barely moved the stickers: $slid")
        assertTrue(world.quiet(bodies), "still moving 6 s after the shake")
    }

    @Test
    fun aShakeLeavesTheStickerUnderTheFingerAlone() {
        val held = body(WIDTH / 2f, HEIGHT / 2f).also {
            it.dragging = true
            it.fx = it.x
            it.fy = it.y
        }
        world.jolt(listOf(held), Offset(1f, 0f))
        assertEquals(0f, held.vx)
        assertEquals(0f, held.vy)
    }
}
