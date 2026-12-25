package app.fresence.card.tile

import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class LiveTilesTest {
    private val flight = Widget(flight = FlightTile(ref = ElementRef(element = "flight"), callsign = "AFL1234"))

    private fun live(phase: FlightPhase) = LiveValues(flights = mapOf("flight" to FlightView(phase, null, null, 0f)))

    @Test
    fun scheduledFlightShowsBeforeTheAircraftIsSeen() {
        assertEquals(Visibility.SHOWN, live(FlightPhase.Scheduled).visibility(WidgetView(flight, WidgetState.Absent, null)))
    }

    @Test
    fun finishedFlightHidesFromTheCard() {
        val shown = WidgetState.Shown(emptyMap(), null, offline = false)
        assertEquals(Visibility.HIDDEN, live(FlightPhase.Hidden).visibility(WidgetView(flight, shown, null)))
    }

    @Test
    fun flightWithoutAComputedPhaseFollowsTheMissingElementSetting() {
        assertNull(LiveValues().visibility(WidgetView(flight, WidgetState.Absent, null)))
    }

    @Test
    fun etaIsShownInFiveMinuteSteps() {
        assertEquals(80.minutes, roundedEta(82.minutes))
        assertEquals(45.minutes, roundedEta(44.minutes))
        assertEquals(5.minutes, roundedEta(0.minutes))
    }

    @Test
    fun aqiCategoriesFollowTheUsBreakpoints() {
        assertEquals(
            listOf(AirCategory.GOOD, AirCategory.MODERATE, AirCategory.SENSITIVE, AirCategory.UNHEALTHY, AirCategory.VERY_UNHEALTHY, AirCategory.HAZARDOUS),
            listOf(50, 51, 150, 160, 300, 301).map(AirCategory::of),
        )
    }
}
