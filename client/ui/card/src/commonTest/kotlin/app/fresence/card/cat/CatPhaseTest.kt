package app.fresence.card.cat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class CatPhaseTest {
    private val scene = catScene(Stance(PEEK_SCALE), SeatWish.AnyTile(seats = 2)) {
        beat("peek", 100, CatStep.To("look")) {}
        beat("look", 100, CatStep.Leave) {}
        beat("squeeze", 100, CatStep.ToNextSeat("sly")) {}
        beat("duck", 100, CatStep.Gone) {}
        beat("sly", 100, CatStep.Gone) {}
        answer("squeeze", taps = 1)
        answer("duck", from = "squeeze")
    }
    private val start = CatPhase.Acting(scene, scene.first)

    private fun CatPhase.beat() = assertIs<CatPhase.Acting>(this).beat.id

    @Test
    fun aBeatLeadsToTheNextOne() {
        val look = start.on(CatEvent.BeatOver(nextSeatFree = false), 100)
        assertEquals("look", look.beat())
        assertEquals(100, assertIs<CatPhase.Acting>(look).since)
        assertEquals("leave", look.on(CatEvent.BeatOver(nextSeatFree = false), 200).beat())
    }

    @Test
    fun aRuleForOneBeatWinsOverARuleForAny() {
        val both = catScene(Stance(PEEK_SCALE), SeatWish.AnyTile(seats = 1)) {
            beat("peek", 100, CatStep.Leave) {}
            beat("any", 100, CatStep.Leave) {}
            beat("own", 100, CatStep.Leave) {}
            answer("any", taps = 1)
            answer("own", from = "peek")
        }
        assertEquals("own", CatPhase.Acting(both, both.first).on(CatEvent.Tapped, 10).beat())
    }

    @Test
    fun aTapWithNoRuleIsCountedAndTheBeatGoesOn() {
        val second = start.copy(taps = 1).on(CatEvent.Tapped, 50)
        assertEquals("peek", second.beat())
        assertEquals(0, assertIs<CatPhase.Acting>(second).since)
        assertEquals(2, second.taps)
    }

    @Test
    fun theNextSeatIsTakenOnlyWhenItIsFree() {
        val squeezed = start.on(CatEvent.Tapped, 10)
        val moved = assertIs<CatPhase.Acting>(squeezed.on(CatEvent.BeatOver(nextSeatFree = true), 110))
        assertEquals("sly" to 1, moved.beat.id to moved.seat)
        assertSame(CatPhase.Away, squeezed.on(CatEvent.BeatOver(nextSeatFree = false), 110))
    }

    @Test
    fun aCatOnItsWayDownAnswersNothing() {
        val leaving = start.on(CatEvent.NoLongerFits, 50)
        assertEquals(leaving, leaving.on(CatEvent.Tapped, 60))
        assertEquals(leaving, leaving.on(CatEvent.NoLongerFits, 60))
        assertSame(CatPhase.Away, leaving.on(CatEvent.BeatOver(nextSeatFree = true), 700))
    }

    @Test
    fun aSecondDisturbanceDoesNotStartTheQuickLeaveAgain() {
        val leaving = start.on(CatEvent.Disturbed, 50)
        assertEquals(50, assertIs<CatPhase.Leaving>(leaving).since)
        assertEquals(leaving, leaving.on(CatEvent.Disturbed, 90))
        assertEquals(leaving, leaving.on(CatEvent.Tapped, 90))
        assertSame(CatPhase.Away, leaving.on(CatEvent.Gone, 270))
    }

    @Test
    fun aCatThatIsAwayStaysAway() {
        val events = listOf(CatEvent.Tapped, CatEvent.BeatOver(true), CatEvent.NoLongerFits, CatEvent.Disturbed, CatEvent.Gone)
        events.forEach { assertSame(CatPhase.Away, CatPhase.Away.on(it, 0)) }
    }
}
