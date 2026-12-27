package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import app.fresence.card.motion.PropPose
import app.fresence.card.motion.TileProp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val STEP = 10
private const val LONGEST_SCENE = LONGEST_VISIT_MS + 1_500
private const val TAP_EVERY = 50
private const val LONGEST_HIDDEN = 3_000
private const val AT_REST = 0.3f
private const val QUICK = 250

internal class Seats(private val count: Int) : CatPlace {
    override fun isFree(seat: Int) = seat < count

    override fun aim(seat: Int, at: Offset) = Offset(-40f, 20f)
}

private class Frame(val ms: Int, val beat: String, val seat: Int, val stance: Stance, val up: Float, val hidden: Boolean)

private class Watched(val scene: CatScene, val taps: Set<Int>, seats: Int = 2) {
    val visit = CatVisit(scene, Seats(seats))
    val frames = mutableListOf<Frame>()

    init {
        var ms = 0
        while (!visit.over && ms <= LONGEST_SCENE) {
            if (taps.any { it in ms until ms + STEP }) visit.tapped(null)
            visit.advance(STEP)
            ms += STEP
            val beat = (visit.phase as? CatPhase.Acting)?.beat?.id ?: "away"
            frames += Frame(ms, beat, visit.seat, visit.shot.stance, visit.shot.pose.up, visit.prop.alpha == 0f || visit.prop.zoom == 0f)
        }
    }

    fun broken(): List<String> = buildList {
        if (!visit.over) add("still out after $LONGEST_SCENE ms")
        frames.zipWithNext { a, b ->
            val moved = a.seat != b.seat || a.stance !== b.stance
            if (moved && maxOf(a.up, b.up) > EAR_TIPS - EARS_TALL) add("jumps to another seat or body at ${b.ms} ms, up ${a.up}")
        }
        val hidden = frames.fold(0 to 0) { (now, longest), frame -> if (frame.hidden) now + STEP to maxOf(longest, now + STEP) else 0 to longest }.second
        if (hidden > LONGEST_HIDDEN) add("the value is gone for $hidden ms")
        if (visit.over) addAll(unrest(visit))
    }
}

private fun unrest(visit: CatVisit): List<String> = buildList {
    if (abs(visit.shift) > AT_REST || abs(visit.tilt) > AT_REST) add("the tile rests at ${visit.shift}, ${visit.tilt}")
    if (visit.prop.let { it.zoom != 1f || it.alpha != 1f || it.turn != 0f || it.shift != Offset.Zero }) add("the value rests at ${visit.prop}")
    if (visit.shot.pose.up > EAR_TIPS - EARS_TALL) add("the cat is left ${visit.shot.pose.up} up")
}

private fun CatScene.brokenRules(): List<String> {
    val quiet = Watched(this, emptySet())
    val lasts = quiet.frames.size * STEP
    val oneTap = (0 until lasts step TAP_EVERY).map { setOf(it) }
    val manyTaps = listOf(500, 2_000, 5_000).map { from -> List(10) { from + it * 200 }.toSet() }
    val steady = listOf((0..LONGEST_VISIT_MS step 400).toSet())
    val watched = listOf(quiet) + (oneTap + manyTaps + steady).map { Watched(this, it) } + Watched(this, emptySet(), seats = 1)
    val unseen = beats.keys - watched.flatMap { run -> run.frames.map { it.beat } }.toSet()
    return watched.flatMap { it.broken() } + unseen.map { "$it is never played" }
}

private fun scene(script: CatScene.Script.() -> Unit) = catScene(Stance(PEEK_SCALE), SeatWish.AnyTile(seats = 2), script = script)

class CatScenesTest {
    @Test
    fun everySceneEndsCleanWhateverTheTaps() = CatAct.entries.forEach { act ->
        assertEquals(emptyList(), act.scene.brokenRules().distinct(), act.name)
    }

    @Test
    fun aCatPressedBesideAllTheTimePlaysItsSceneToTheSameEnd() = CatAct.entries.forEach { act ->
        val lasts = Watched(act.scene, emptySet()).frames.size * STEP
        val visit = CatVisit(act.scene, Seats(2))
        repeat(lasts / STEP) {
            if (it % (TAP_EVERY / STEP) == 0) visit.noticed(Offset(200f, 100f))
            visit.advance(STEP)
        }
        assertTrue(visit.over, "${act.name} is still out")
        assertEquals(emptyList(), unrest(visit), act.name)
    }

    @Test
    fun aDisturbedCatIsGoneInAQuarterOfASecondFromAnyMoment() = CatAct.entries.forEach { act ->
        val lasts = Watched(act.scene, emptySet()).frames.size * STEP
        for (at in 0 until lasts step TAP_EVERY) {
            val visit = CatVisit(act.scene, Seats(2))
            visit.advance(at)
            visit.disturbed()
            visit.advance(QUICK)
            assertTrue(visit.over, "${act.name} disturbed at $at ms is still out")
            assertEquals(emptyList(), unrest(visit), "${act.name} disturbed at $at ms")
        }
    }

    @Test
    fun aCatWhoseTileNoLongerFitsLeavesFromAnyMoment() = CatAct.entries.forEach { act ->
        val lasts = Watched(act.scene, emptySet()).frames.size * STEP
        for (at in 0 until lasts step TAP_EVERY) {
            val visit = CatVisit(act.scene, Seats(2))
            visit.advance(at)
            repeat(1_500 / STEP) {
                visit.noLongerFits()
                visit.advance(STEP)
            }
            assertTrue(visit.over, "${act.name} is still out, its tile was gone at $at ms")
            assertEquals(emptyList(), unrest(visit), "${act.name} lost its tile at $at ms")
        }
    }

    @Test
    fun theValueComesBackWhereItWas() {
        val visit = CatVisit(NumberScene, Seats(1))
        var hidden = false
        while (!visit.over) {
            visit.advance(STEP)
            hidden = hidden || visit.prop.alpha == 0f
        }
        assertTrue(hidden, "the value never fell")
        assertEquals(PropPose(), visit.prop)
    }

    @Test
    fun aSceneThatNeverEndsIsCutShort() {
        val endless = scene {
            beat("peek", 1_000, CatStep.To("look")) { at(0) { copy(up = CHIN_UP) } }
            beat("look", 1_000, CatStep.To("peek")) { at(0) { copy(up = EYES_UP) } }
        }
        val visit = CatVisit(endless, Seats(1))
        visit.advance(LONGEST_VISIT_MS - STEP)
        assertTrue(!visit.over)
        visit.advance(1_000)
        assertTrue(visit.over)
        assertEquals(emptyList(), unrest(visit))
    }

    private fun assertBroken(reason: String, scene: CatScene) {
        val broken = scene.brokenRules()
        assertTrue(broken.any { reason in it }, "expected \"$reason\", got ${broken.distinct()}")
    }

    @Test
    fun aSceneThatLeavesTheCatOutIsCaught() = assertBroken("the cat is left", scene { beat("peek", 1_000, CatStep.Gone) { at(0) { copy(up = CHIN_UP) } } })

    @Test
    fun aSceneThatMovesTheCatInSightIsCaught() = assertBroken(
        "jumps to another seat",
        scene {
            beat("peek", 1_000, CatStep.ToNextSeat("sly")) { at(0) { copy(up = CHIN_UP) } }
            beat("sly", 1_000, CatStep.Leave) { at(0) { copy(up = CHIN_UP) } }
        },
    )

    @Test
    fun aSceneThatKeepsTheValueIsCaught() = assertBroken(
        "the value is gone",
        scene { beat("peek", 6_000, CatStep.Leave) { prop(0, PropMove.FALL) } },
    )

    @Test
    fun aSceneThatForgetsTheValueIsCaught() = assertBroken(
        "the value rests",
        scene { beat("peek", 1_000, CatStep.Gone) { prop(0, PropMove.HANG) } },
    )

    @Test
    fun aSceneThatPushesTheTileLastIsCaught() = assertBroken(
        "the tile rests",
        scene { beat("peek", 1_000, CatStep.Gone) { push(920, 6f) } },
    )

    @Test
    fun aBeatThatNothingLeadsToIsCaught() = assertBroken(
        "sulk is never played",
        scene {
            beat("peek", 1_000, CatStep.Leave) {}
            beat("sulk", 1_000, CatStep.Leave) {}
        },
    )

    @Test
    fun aBeatThatIsNotThereIsRefused() {
        assertFailsWith<IllegalStateException> { scene { beat("peek", 1_000, CatStep.To("look")) {} } }
        assertFailsWith<IllegalStateException> {
            scene {
                beat("peek", 1_000, CatStep.Leave) {}
                answer("sulk", taps = 1)
            }
        }
    }

    @Test
    fun onlyTheNumberSceneAsksForAValue() {
        assertEquals(SeatWish.RightOf(TileProp.BIG_VALUE, gap = 16f), NumberScene.seat)
        assertEquals(listOf(NumberScene), CatAct.entries.map { it.scene }.filter { it.seat is SeatWish.RightOf })
    }
}
