package app.fresence.client.refresh

import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.MemberCard
import app.fresence.model.RefreshedFrom
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.resolveCard
import fresence.content.v1.Date
import fresence.content.v1.Device
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Widget
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private fun TestScope.values(log: RecordingLogger) = RefreshedValues(log, ServerClock(TestClock(testScheduler)))

private val bobCard = cardOf(airWidget).copy(devices = listOf(Device(device_id = bobDevice.bytes)))

private fun delivered(room: RoomId, owner: Element, vararg friends: Pair<AccountId, Element>) = mapOf(
    room to buildMap<AccountId, Map<DeviceId, Map<ElementId, Element>>> {
        put(bobId, mapOf(bobDevice to mapOf(ElementId("air") to owner)))
        friends.forEach { (account, element) -> put(account, mapOf(DeviceId(account.bytes) to mapOf(ElementId(element.id) to element))) }
    },
)

private fun cardsOf(room: RoomId, delivered: Map<RoomId, Map<AccountId, Map<DeviceId, Map<ElementId, Element>>>>) =
    mapOf(room to mapOf(bobId to MemberCard(bobCard, 1, delivered.getValue(room).getValue(bobId))))

private val flightDay = Date(year = 2027, month = 1, day = 15)
private val flightId = ElementId("flight")

private fun flightCards(widget: Widget, vararg sightings: Pair<ElementId, Element>): Pair<CardsByRoom, RoomElements> {
    val elements = mapOf(roomA to mapOf(bobId to mapOf(bobDevice to sightings.toMap())))
    val card = cardOf(widget).copy(devices = listOf(Device(device_id = bobDevice.bytes)))
    return mapOf(roomA to mapOf(bobId to MemberCard(card, 1, emptyMap()))) to elements
}

private fun RefreshedValues.flightsOf(widget: Widget, sighting: Element?): Map<ElementId, FlightView> {
    val (cards, elements) = flightCards(widget, *listOfNotNull(sighting?.let { flightId to it }).toTypedArray())
    return apply(cards, elements).getValue(roomA).getValue(bobId).flights
}

private const val HALF_WAY_LAT = 57.9f
private const val HALF_WAY_LON = 33.8f

class RefreshedValuesTest {
    @Test
    fun aFlightTileNotYetSeenIsScheduled() = runTest {
        val flights = values(RecordingLogger()).flightsOf(flightWidget(flightDay), null)

        assertEquals(FlightView(FlightPhase.Scheduled, null, null, 0f), flights.getValue(flightId))
    }

    @Test
    fun aFlightHalfWayAlongTheRouteIsInTheAirWithAnEtaAndHalfTheProgress() = runTest {
        val seen = TestEpoch - 2.minutes
        val sighting = flightSighting(seen, HALF_WAY_LAT, HALF_WAY_LON, 11_000f, 800f)

        val view = values(RecordingLogger()).flightsOf(flightWidget(flightDay), sighting).getValue(flightId)

        assertEquals(FlightPhase.InAir, view.phase)
        assertEquals(seen, view.lastSeen)
        assertTrue(checkNotNull(view.eta) in 15.minutes..30.minutes, "${view.eta}")
        assertTrue(view.progress in 0.4f..0.6f, "${view.progress}")
    }

    @Test
    fun aLowFlightNearTheDestinationIsLandingAlmostAllTheWayThere() = runTest {
        val sighting = flightSighting(TestEpoch - 1.minutes, 59.5f, 30.8f, 1_500f, 280f)

        val view = values(RecordingLogger()).flightsOf(flightWidget(flightDay), sighting).getValue(flightId)

        assertEquals(FlightPhase.Landing, view.phase)
        assertTrue(view.progress > 0.9f, "${view.progress}")
    }

    @Test
    fun aLandedFlightHasFullProgress() = runTest {
        val sighting = flightSighting(TestEpoch - 10.minutes, 59.80f, 30.26f, 0f, 5f, onGround = true)

        val view = values(RecordingLogger()).flightsOf(flightWidget(flightDay), sighting).getValue(flightId)

        assertEquals(FlightView(FlightPhase.Landed, null, TestEpoch - 10.minutes, 1f), view)
    }

    @Test
    fun aFlightNotHeardFor20MinutesIsLostSignalAtTheLastPositionsShare() = runTest {
        val sighting = flightSighting(TestEpoch - 20.minutes, HALF_WAY_LAT, HALF_WAY_LON, 11_000f, 800f)

        val view = values(RecordingLogger()).flightsOf(flightWidget(flightDay), sighting).getValue(flightId)

        assertEquals(FlightPhase.LostSignal, view.phase)
        assertTrue(view.progress in 0.4f..0.6f, "${view.progress}")
    }

    @Test
    fun aFlightPastItsDateWindowIsHidden() = runTest {
        val longAgo = Date(year = 2027, month = 1, day = 12)

        val view = values(RecordingLogger()).flightsOf(flightWidget(longAgo), null).getValue(flightId)

        assertEquals(FlightPhase.Hidden, view.phase)
    }

    @Test
    fun aTileWithoutADateOrWithAnUnknownAirportGetsNoView() = runTest {
        val values = values(RecordingLogger())
        val tile = checkNotNull(flightWidget(flightDay).flight)

        assertEquals(emptyMap(), values.flightsOf(Widget(flight = tile.copy(date = null)), null))
        assertEquals(emptyMap(), values.flightsOf(Widget(flight = tile.copy(destination = "ZZZ")), null))
        assertEquals(emptyMap(), values.flightsOf(Widget(flight = tile.copy(origin = "")), null))
    }

    @Test
    fun theViewIsKeyedByTheTilesElementId() = runTest {
        val tile = checkNotNull(flightWidget(flightDay).flight)
        val trip = Widget(flight = tile.copy(ref = ElementRef(element = "trip")))
        val sighting = flightSighting(TestEpoch, HALF_WAY_LAT, HALF_WAY_LON, 11_000f, 800f).copy(id = "trip")
        val (cards, elements) = flightCards(trip, ElementId("trip") to sighting)

        val flights = values(RecordingLogger()).apply(cards, elements).getValue(roomA).getValue(bobId).flights

        assertEquals(setOf(ElementId("trip")), flights.keys)
        assertEquals(FlightPhase.InAir, flights.getValue(ElementId("trip")).phase)
    }

    @Test
    fun aFriendsNewerSightingDrivesTheOwnersView() = runTest {
        val (cards, owned) = flightCards(flightWidget(flightDay), flightId to flightSighting(TestEpoch - 25.minutes, 56.5f, 36.0f, 11_000f, 800f))
        val fetched = refreshedFlight(TestEpoch - 1.minutes, 59.5f, 30.8f, 1_500f, 280f)
        val friends = owned.getValue(roomA) + (aliceId to mapOf(DeviceId(aliceId.bytes) to mapOf(ElementId(fetched.id) to fetched)))

        val card = values(RecordingLogger()).apply(cards, mapOf(roomA to friends)).getValue(roomA).getValue(bobId)

        val view = card.flights.getValue(flightId)
        assertEquals(aliceId, card.refreshed.getValue(flightId).account)
        assertEquals(FlightPhase.Landing, view.phase)
        assertEquals(TestEpoch - 1.minutes, view.lastSeen)
        assertTrue(view.progress > 0.9f, "${view.progress}")
    }

    @Test
    fun theViewChangesAsTheSightingAges() = runTest {
        val (cards, elements) = flightCards(flightWidget(flightDay), flightId to flightSighting(TestEpoch, HALF_WAY_LAT, HALF_WAY_LON, 11_000f, 800f))
        val values = values(RecordingLogger())
        fun phase() = values.apply(cards, elements)[roomA]?.get(bobId)?.flights?.get(flightId)?.phase

        assertEquals(FlightPhase.InAir, phase())
        advanceTimeBy(16.minutes)
        assertEquals(FlightPhase.LostSignal, phase())
    }

    @Test
    fun aFriendsNewerValueReplacesTheOwnersAndNamesTheFriend() = runTest {
        val values = values(RecordingLogger())
        val owner = airElement(TestEpoch - 2.hours, aqi = 40)
        val all = delivered(roomA, owner, aliceId to refreshedAirElement(TestEpoch - 1.minutes))

        val card = values.apply(cardsOf(roomA, all), all).getValue(roomA).getValue(bobId)

        assertEquals(RefreshedFrom(aliceId, TestEpoch - 1.minutes), card.refreshed[ElementId("air")])
        val view = resolveCard(card.card, setOf(bobDevice), card.elements, TestEpoch)
        val shown = assertIs<WidgetState.Shown>(view.row.single().state)
        assertEquals(80, shown.elements.getValue("air").element.air?.us_aqi)
        assertEquals(TestEpoch - 1.minutes, shown.elements.getValue("air").observedAt)
    }

    @Test
    fun theOwnersValueStaysWhenItIsTheFreshest() = runTest {
        val values = values(RecordingLogger())
        val owner = airElement(TestEpoch - 1.minutes, aqi = 40)
        val all = delivered(roomA, owner, aliceId to refreshedAirElement(TestEpoch - 3.hours))

        val card = values.apply(cardsOf(roomA, all), all).getValue(roomA).getValue(bobId)

        assertNull(card.refreshed[ElementId("air")])
        assertEquals(40, card.elements.getValue(bobDevice).getValue(ElementId("air")).air?.us_aqi)
    }

    @Test
    fun aValueFromAClockAnHourAheadIsDroppedOnceAndLoggedWithSourceAndCheck() = runTest {
        val log = RecordingLogger()
        val values = values(log)
        val owner = airElement(TestEpoch - 3.hours, aqi = 40)
        val all = delivered(roomA, owner, markId to refreshedAirElement(TestEpoch + 1.hours))

        repeat(3) {
            val card = values.apply(cardsOf(roomA, all), all).getValue(roomA).getValue(bobId)
            assertNull(card.refreshed[ElementId("air")])
            assertEquals(40, card.elements.getValue(bobDevice).getValue(ElementId("air")).air?.us_aqi)
        }

        assertEquals(listOf(mapOf("source" to "air", "check" to RefreshChecks.FUTURE)), log.fields("warn:refresh_value_dropped"))
    }

    @Test
    fun aRefreshedValueForAnotherCellIsDropped() = runTest {
        val log = RecordingLogger()
        val owner = airElement(TestEpoch - 3.hours)
        val other = refreshedAirElement(TestEpoch).let { element ->
            element.copy(refreshed = element.refreshed?.copy(air = element.refreshed?.air?.copy(lat_e1 = 525, lon_e1 = 134)))
        }
        val all = delivered(roomA, owner, markId to other)

        val card = values(log).apply(cardsOf(roomA, all), all).getValue(roomA).getValue(bobId)

        assertNull(card.refreshed[ElementId("air")])
        assertEquals(listOf(RefreshChecks.INPUT), log.fields("warn:refresh_value_dropped").map { it["check"] })
    }

    @Test
    fun theValueIsJudgedAgainAsTimePassesWithoutAnyElementChanging() = runTest {
        val log = RecordingLogger()
        val owner = airElement(TestEpoch - 3.hours, aqi = 40)
        val all = delivered(roomA, owner, markId to refreshedAirElement(TestEpoch + 1.hours))
        val values = values(log)
        fun from() = values.apply(cardsOf(roomA, all), all)[roomA]?.get(bobId)?.refreshed?.get(ElementId("air"))?.account

        assertNull(from(), "an hour ahead of this clock")
        advanceTimeBy(30.minutes)
        assertNull(from())

        advanceTimeBy(30.minutes)
        assertEquals(markId, from(), "the clock has caught up with the fetch time")

        advanceTimeBy(6.hours + 1.minutes)
        assertNull(from(), "past the life of the value")
        assertEquals(1, log.fields("warn:refresh_value_dropped").size)
    }
}
