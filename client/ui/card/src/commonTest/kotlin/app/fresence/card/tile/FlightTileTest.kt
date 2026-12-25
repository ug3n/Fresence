package app.fresence.card.tile

import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import fresence.content.v1.FlightTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class FlightTileTest {
    private val now = Instant.parse("2026-11-10T12:00:00Z")

    private fun view(phase: FlightPhase, progress: Float = 0.5f, eta: kotlin.time.Duration? = 65.minutes, seen: Instant? = now) =
        FlightView(phase, eta, seen, progress)

    @Test
    fun theKnobWearsTheGlyphOfThePhase() {
        assertEquals(
            listOf("flight_takeoff", "flight", "flight_land", "check", "flight"),
            listOf(FlightPhase.Scheduled, FlightPhase.InAir, FlightPhase.Landing, FlightPhase.Landed, FlightPhase.LostSignal).map { it.glyph },
        )
    }

    @Test
    fun theKnobSitsAtTheStartWhileScheduledAndAtTheEndOnceLanded() {
        assertEquals(0f, view(FlightPhase.Scheduled, progress = 0.7f).markerAt())
        assertEquals(1f, view(FlightPhase.Landed, progress = 0.2f).markerAt())
    }

    @Test
    fun theKnobStaysOffTheEndsOfTheBarInTheAirAndShortOfItWhileLanding() {
        assertEquals(0.04f, view(FlightPhase.InAir, progress = 0f).markerAt())
        assertEquals(0.96f, view(FlightPhase.InAir, progress = 1f).markerAt())
        assertEquals(0.55f, view(FlightPhase.LostSignal, progress = 0.55f).markerAt())
        assertEquals(0.9f, view(FlightPhase.Landing, progress = 0.99f).markerAt())
    }

    @Test
    fun arrivalIsTheLastSeenTimePlusTheEstimateOnlyWhileTheFlightIsStillComing() {
        assertEquals(now + 65.minutes, view(FlightPhase.InAir).arrivesAt(now + 10.minutes))
        assertEquals(now - 20.minutes + 65.minutes, view(FlightPhase.InAir, seen = now - 20.minutes).arrivesAt(now))
        assertEquals(now + 5.minutes, view(FlightPhase.Landing, eta = 5.minutes).arrivesAt(now))
        assertEquals(now + 65.minutes, view(FlightPhase.InAir, seen = null).arrivesAt(now))
        assertNull(view(FlightPhase.InAir, eta = null).arrivesAt(now))
        listOf(FlightPhase.Scheduled, FlightPhase.Landed, FlightPhase.LostSignal, FlightPhase.Hidden).forEach {
            assertNull(view(it).arrivesAt(now), "$it")
        }
    }

    @Test
    fun anAirportNameLongerThanFourLettersMakesTheRouteLine() {
        assertFalse(FlightTile(origin = "SVO", destination = "LED").isNamed())
        assertFalse(FlightTile(origin = "UUEE", destination = "ULLI").isNamed())
        assertTrue(FlightTile(origin = "SVO", destination = "ULLI5").isNamed())
        assertTrue(FlightTile(origin = "Saint Petersburg", destination = "LED").isNamed())
    }
}
