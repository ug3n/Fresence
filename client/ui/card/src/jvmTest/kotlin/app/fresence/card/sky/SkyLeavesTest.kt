package app.fresence.card.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.WeatherCondition
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val SIDE = 176
private val Autumn = Instant.parse("2026-10-15T10:00:00Z")
private val Colors = SkyColors(Color.White, Color(0xFFB0C4FF), Color(0xFF3050B0), Color.Black, 0.4f)

class SkyLeavesTest {
    private fun sceneOf(
        wind: Double = 30.0,
        gust: Double? = null,
        dirDeg: Double = 270.0,
        condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_CLEAR,
        now: Instant = Autumn,
    ) = SkyScene(
        WeatherNow(
            place = "",
            tempC = 12.0,
            condition = condition,
            windKmh = wind,
            windDirDeg = dirDeg,
            gustKmh = gust,
            sunrise = now - 4.hours,
            sunset = now + 7.hours,
        ),
        now,
    )

    private val sprites = LeafSprites(inline = true)

    private fun inkOf(scene: SkyScene, t: Long, calm: (Offset) -> Float = { 1f }): Double {
        val specs = leafSpecs(scene)
        val bitmap = ImageBitmap(SIDE, SIDE)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(SIDE.toFloat(), SIDE.toFloat())) {
            drawLeafFall(specs, sprites, darkTheme = true, day = true, driftMs = t, calm = calm)
        }
        val pixels = bitmap.toPixelMap()
        var sum = 0.0
        for (y in 0 until SIDE) for (x in 0 until SIDE) sum += pixels[x, y].alpha
        return sum
    }

    private val times = List(12) { it * SKY_LOOP_MS / 12 + 333 }

    @Test
    fun noLeavesWhenTheHourIsNotLeafWeather() {
        val summer = sceneOf(now = Instant.parse("2026-07-15T10:00:00Z"))
        val calmAir = sceneOf(wind = 10.0)
        val raining = sceneOf(condition = WeatherCondition.WEATHER_CONDITION_RAIN)
        listOf(summer, calmAir, raining).forEach { scene ->
            assertTrue(leafSpecs(scene).isEmpty())
            times.forEach { t -> assertEquals(0.0, inkOf(scene, t), "no leaf ink at $t") }
        }
        assertTrue(leafSpecs(sceneOf()).isNotEmpty())
    }

    @Test
    fun leavesAreDrawnWhenTheHourIsLeafWeather() {
        val scene = sceneOf()
        assertTrue(times.any { inkOf(scene, it) > 0.0 })
    }

    @Test
    fun leavesTravelWithTheWind() {
        fun moved(dirDeg: Double): List<Float> {
            val scene = sceneOf(dirDeg = dirDeg)
            val travel = SkyTravel()
            fun posesAt(t: Long) = travel.at(t, scene).let { leafSpecs(scene).map { leaf -> leaf.poseAt(it.leaves, 0.1f, it.blown, it.lean) } }
            return posesAt(5000).zip(posesAt(5100)).mapNotNull { (a, b) -> (b.x - a.x).takeIf { abs(it) < 0.5f } }
        }
        val westerly = moved(270.0)
        val easterly = moved(90.0)
        assertTrue(westerly.isNotEmpty() && westerly.all { it > 0f }, "wind from the west carries leaves to the right: $westerly")
        assertTrue(easterly.isNotEmpty() && easterly.all { it < 0f }, "wind from the east carries leaves to the left: $easterly")
    }

    @Test
    fun aGustSurgePushesLeavesFasterThanTheSteadyWind() {
        val scene = sceneOf(wind = 30.0, gust = 60.0)
        val surges = assertNotNull(scene.gusts)
        val strongest = (0 until 4).maxBy { surges.strength(it) }
        val peak = (surges.startMs(strongest) + 700).toLong()
        val window = 300L
        val compared = leafSpecs(scene).count { leaf ->
            val steady = leaf.poseAt(peak + window, 0f).progress - leaf.poseAt(peak, 0f).progress
            val gusty = leaf.poseAt(surges.warp(peak + window), 0f).progress - leaf.poseAt(surges.warp(peak), 0f).progress
            val wrapped = steady < 0f || gusty < 0f
            if (!wrapped) assertTrue(gusty > steady * 1.3f, "gust ${leaf.depth} $gusty vs steady $steady")
            !wrapped
        }
        assertTrue(compared >= 5, "most leaves are compared, $compared")
    }

    @Test
    fun theFallLoopsWithTheSkyClock() {
        val scene = sceneOf(wind = 30.0, gust = 60.0)
        val surges = assertNotNull(scene.gusts)
        leafSpecs(scene).forEach { leaf ->
            times.forEach { t ->
                val now = leaf.poseAt(surges.warp(t), 0.1f)
                val later = leaf.poseAt(surges.warp(t + SKY_LOOP_MS), 0.1f)
                assertEquals(now.x, later.x, 0.01f)
                assertEquals(now.y, later.y, 0.01f)
                assertEquals(now.angleDeg % 360f, later.angleDeg % 360f, 0.5f)
            }
        }
    }

    @Test
    fun strongerWindCarriesLeavesAcrossFaster() {
        fun blown(wind: Double) = SkyTravel().at(SKY_LOOP_MS, sceneOf(wind = wind)).blown
        val calm = blown(25.0)
        val gale = blown(50.0)
        assertTrue(gale > calm, "gale $gale vs calm $calm travel")
    }

    @Test
    fun nearLeavesAreFasterAndLargerThanFarOnes() {
        val specs = leafSpecs(sceneOf())
        val far = specs.filter { it.depth == LeafDepth.FAR }
        val near = specs.filter { it.depth == LeafDepth.NEAR }
        assertTrue(far.isNotEmpty() && near.isNotEmpty())
        assertTrue(near.minOf { it.crossings } > far.maxOf { it.crossings })
        assertTrue(LeafDepth.NEAR.length > LeafDepth.MID.length && LeafDepth.MID.length > LeafDepth.FAR.length)
        assertTrue(LeafDepth.NEAR.alpha > LeafDepth.FAR.alpha)
    }

    @Test
    fun theLeavesStayOffTheTextBlocks() {
        val scene = sceneOf()
        times.forEach { t -> assertEquals(0.0, inkOf(scene, t) { 0f }, "no ink where the calm weight is zero at $t") }
    }

    @Test
    fun aTumblingLeafTurnsThroughEdgeOnAndShowsItsBack() {
        val leaf = leafSpecs(sceneOf()).first { it.tumbles }
        val poses = List(200) { leaf.poseAt(it * SKY_LOOP_MS / 200, 0.1f) }
        assertTrue(poses.any { it.back } && poses.any { !it.back }, "both faces show")
        assertTrue(poses.minOf { it.squash } < 0.35f, "still turns over")
        assertEquals(1f, poses.maxOf { it.squash }, 0.05f)
    }

    @Test
    fun aTumblerCaughtMidFlipDoesNotReadAsAThinStick() {
        leafSpecs(sceneOf()).filter { it.tumbles }.forEach { leaf ->
            val thinnest = List(2000) { leaf.poseAt(it * SKY_LOOP_MS / 2000, 0.1f) }.minOf { it.squash }
            assertTrue(thinnest >= 0.25f, "${leaf.depth} tumbler thins to $thinnest of its face")
        }
    }

    @Test
    fun aFlutteringLeafNeverShowsItsBackNorGoesEdgeOn() {
        val flutterers = leafSpecs(sceneOf()).filterNot { it.tumbles }
        assertTrue(flutterers.isNotEmpty())
        flutterers.forEach { leaf ->
            val poses = List(200) { leaf.poseAt(it * SKY_LOOP_MS / 200, 0.1f) }
            assertTrue(poses.none { it.back })
            assertTrue(poses.minOf { it.squash } > 0.4f)
        }
    }

    @Test
    fun theSceneMixesShapesAndAutumnColours() {
        val specs = leafSpecs(sceneOf())
        assertTrue(specs.map { it.shape }.toSet().size >= 3, "several silhouettes")
        assertTrue(specs.map { it.tone }.toSet().size >= 4, "several colours")
    }

    @Test
    fun everyShapeBakesToADifferentSilhouetteWithAStem() {
        val silhouettes = LeafShape.entries.map { shape ->
            val pixels = bakeLeafPixels(LeafKey(shape, 2, LeafDepth.NEAR, back = false, darkTheme = true))
            val (w, _) = leafSpriteSize(LeafDepth.NEAR)
            assertTrue(pixels.count { it ushr 24 > 200 } > 600, "$shape has a body")
            val stemRow = pixels.indices.filter { it % w < 10 && pixels[it] ushr 24 > 100 }
            assertTrue(stemRow.isNotEmpty(), "$shape has a stem past the base")
            pixels.map { it ushr 24 > 128 }
        }
        assertEquals(silhouettes.size, silhouettes.toSet().size)
    }

    @Test
    fun theUndersideIsPalerThanTheTopSide() {
        fun meanLuma(back: Boolean): Double {
            val pixels = bakeLeafPixels(LeafKey(LeafShape.BIRCH, 2, LeafDepth.NEAR, back, darkTheme = true))
            val solid = pixels.filter { it ushr 24 > 200 }
            return solid.map { (((it shr 16) and 255) + ((it shr 8) and 255) + (it and 255)) / 3.0 }.average()
        }
        assertNotEquals(meanLuma(back = false), meanLuma(back = true), 1.0)
    }

    @Test
    fun twoTilesInTheSameWindShowDifferentLeaves() {
        val scene = sceneOf()
        val plain = leafSpecs(scene)
        val first = leafSpecs(scene, seed = 1)
        val second = leafSpecs(scene, seed = 2)
        assertEquals(plain.map { it.phase }, leafSpecs(scene, seed = 0).map { it.phase })
        listOf(plain to first, first to second, plain to second).forEach { (a, b) ->
            val moved = a.indices.count {
                val at = a[it].poseAt(3000, 0.1f)
                val other = b[it].poseAt(3000, 0.1f)
                hypot(at.x - other.x, at.y - other.y) > 0.1f
            }
            assertTrue(moved >= 6, "most leaves sit elsewhere, $moved of ${a.size}")
            assertEquals(a.map { it.depth to it.crossings }, b.map { it.depth to it.crossings }, "the wind still sets the pace")
        }
    }

    @Test
    fun farAndMidLeavesStandOutFromALightTile() {
        val tileLuma = 0.93
        fun contrast(depth: LeafDepth): Double {
            val solid = bakeLeafPixels(LeafKey(LeafShape.OAK, 2, depth, back = false, darkTheme = false)).filter { it ushr 24 > 200 }
            val luma = solid.map { (0.2126 * ((it shr 16) and 255) + 0.7152 * ((it shr 8) and 255) + 0.0722 * (it and 255)) / 255 }.average()
            return tileLuma - (luma * depth.lightAlpha + tileLuma * (1 - depth.lightAlpha))
        }
        listOf(LeafDepth.FAR, LeafDepth.MID).forEach { depth -> assertTrue(contrast(depth) >= 0.3, "$depth contrast ${contrast(depth)}") }
    }

    @Test
    fun nearLeavesAreSofterAtTheEdgeThanMidOnes() {
        fun softShare(depth: LeafDepth): Double {
            val pixels = bakeLeafPixels(LeafKey(LeafShape.OAK, 2, depth, back = false, darkTheme = true)).map { it ushr 24 }
            return pixels.count { it in 10..245 }.toDouble() / pixels.count { it > 10 }
        }
        assertTrue(softShare(LeafDepth.NEAR) > softShare(LeafDepth.MID))
    }

    private fun withBaker(block: (CoroutineDispatcher, awaitBakes: () -> Unit) -> Unit) {
        val baker = Executors.newSingleThreadExecutor()
        try {
            block(baker.asCoroutineDispatcher()) { baker.submit {}.get(10, TimeUnit.SECONDS) }
        } finally {
            baker.shutdownNow()
        }
    }

    @Test
    fun theFirstLeafFrameDoesNotBakeOnTheCallerThread() = withBaker { bakeOn, awaitBakes ->
        val caller = Thread.currentThread()
        val bakers = ConcurrentLinkedQueue<Thread>()
        val async = LeafSprites(pixelsOf = { key ->
            bakers += Thread.currentThread()
            bakeLeafPixels(key)
        }, bakeOn = bakeOn)
        val key = LeafKey(LeafShape.OAK, 2, LeafDepth.NEAR, back = false, darkTheme = true)
        assertNull(async.get(key), "the first get hands nothing back")
        awaitBakes()
        assertNotNull(async.get(key))
        assertTrue(bakers.isNotEmpty() && bakers.none { it === caller }, "the bake ran off the caller thread: $bakers")
        assertEquals(1, async.bakes)
        repeat(20) { async.get(key) }
        assertEquals(1, async.bakes, "a key already requested is not baked again")
    }

    @Test
    fun aLeafWhoseSpriteIsNotReadyIsSkippedUntilTheBakeFinishes() = withBaker { bakeOn, awaitBakes ->
        val scene = sceneOf()
        val async = LeafSprites(bakeOn = bakeOn)
        fun ink(): Double {
            val bitmap = ImageBitmap(SIDE, SIDE)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(SIDE.toFloat(), SIDE.toFloat())) {
                drawLeafFall(leafSpecs(scene), async, darkTheme = true, day = true, driftMs = times[0], calm = { 1f })
            }
            val pixels = bitmap.toPixelMap()
            return (0 until SIDE).sumOf { y -> (0 until SIDE).sumOf { x -> pixels[x, y].alpha.toDouble() } }
        }
        assertEquals(0.0, ink(), "no leaf is drawn before its sprite exists")
        awaitBakes()
        assertTrue(ink() > 0.0, "the leaves show once their sprites are baked")
    }

    @Test
    fun spritesAreBakedOnceAndReused() {
        val key = LeafKey(LeafShape.MAPLE, 1, LeafDepth.MID, back = true, darkTheme = false)
        val first = sprites.get(key)
        val baked = sprites.bakes
        repeat(50) { assertSame(first, sprites.get(key)) }
        assertEquals(baked, sprites.bakes, "fifty more gets of one key bake nothing")
        val scene = sceneOf()
        times.forEach { inkOf(scene, it) }
        val afterWarmUp = sprites.bakes
        times.forEach { inkOf(scene, it) }
        assertEquals(afterWarmUp, sprites.bakes, "a second pass over the loop bakes nothing")
    }
}
