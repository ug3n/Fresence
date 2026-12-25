package app.fresence.client.refresh

import app.fresence.client.flights.FlightTables
import app.fresence.model.FlightPhase
import fresence.content.v1.Date
import fresence.content.v1.Flight
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val KM_PER_DEGREE = 111.195

private val tables = FlightTables.Bundled
private val svo = checkNotNull(tables.airport("SVO"))
private val led = checkNotNull(tables.airport("LED"))
private val date = Date(year = 2027, month = 3, day = 4)
private val dateStart = checkNotNull(FlightTimeline.dateStart(date, svo))

private fun northOfLed(km: Double, altitudeM: Float, speedKmh: Float, onGround: Boolean = false, longitudeShift: Double = 0.0) = Flight(
    callsign = "AFL1234",
    lat_deg = (led.latitude + km / KM_PER_DEGREE).toFloat(),
    lon_deg = (led.longitude + longitudeShift).toFloat(),
    altitude_m = altitudeM,
    ground_speed_kmh = speedKmh,
    track_deg = 180f,
    on_ground = onGround,
)

private fun statusAt(flight: Flight?, seen: Instant, now: Instant) = FlightTimeline.status(flight?.let { Sighting(it, seen) }, led, dateStart, now)

class FlightTimelineTest {
    private val noon = dateStart + 12.hours

    @Test
    fun dateStartIsMidnightInTheOriginsZone() {
        assertEquals(Instant.parse("2027-03-03T21:00:00Z"), dateStart)
    }

    @Test
    fun windowRunsFrom3HoursBeforeTo36HoursAfterTheDateStart() {
        val window = FlightTimeline.window(dateStart)
        assertEquals(dateStart - 3.hours, window.start)
        assertEquals(dateStart + 36.hours, window.endInclusive)
    }

    @Test
    fun scheduledBeforeTheAircraftIsSeen() {
        val status = statusAt(null, noon, noon)
        assertEquals(FlightPhase.Scheduled, status.phase)
        assertNull(status.eta)
        assertNull(status.lastSeen)
    }

    @Test
    fun cruiseShowsInTheAirWithAnEtaOfDistanceOverGroundSpeed() {
        val status = statusAt(northOfLed(600.0, 11_000f, 800f), noon, noon)
        assertEquals(FlightPhase.InAir, status.phase)
        val eta = assertNotNull(status.eta)
        assertTrue(eta in 44.minutes..46.minutes, "$eta")
        assertEquals(noon, status.lastSeen)
    }

    @Test
    fun belowThreeThousandMetresWithin100KmIsLanding() {
        assertEquals(FlightPhase.Landing, statusAt(northOfLed(60.0, 2_500f, 300f), noon, noon).phase)
        assertEquals(FlightPhase.InAir, statusAt(northOfLed(60.0, 3_500f, 300f), noon, noon).phase)
        assertEquals(FlightPhase.InAir, statusAt(northOfLed(150.0, 2_500f, 300f), noon, noon).phase)
    }

    @Test
    fun onTheGroundWithin30KmIsLanded() {
        assertEquals(FlightPhase.Landed, statusAt(northOfLed(5.0, 0f, 10f, onGround = true), noon, noon).phase)
    }

    @Test
    fun onTheGroundFarFromTheDestinationIsStillScheduled() {
        assertEquals(FlightPhase.Scheduled, statusAt(northOfLed(600.0, 0f, 20f, onGround = true), noon, noon).phase)
    }

    @Test
    fun unseenFor15MinutesWithin100KmIsLanded() {
        val flight = northOfLed(40.0, 1_200f, 250f)
        assertEquals(FlightPhase.Landing, statusAt(flight, noon, noon + 14.minutes).phase)
        assertEquals(FlightPhase.Landed, statusAt(flight, noon, noon + 15.minutes).phase)
    }

    @Test
    fun lostOverTheOceanKeepsTheLastPositionWithoutLanded() {
        val flight = northOfLed(1_500.0, 11_000f, 800f)
        val status = statusAt(flight, noon, noon + 40.minutes)
        assertEquals(FlightPhase.LostSignal, status.phase)
        assertEquals(noon, status.lastSeen)
        assertNull(status.eta)
    }

    @Test
    fun hiddenTwelveHoursAfterLanded() {
        val flight = northOfLed(5.0, 0f, 10f, onGround = true)
        val seen = dateStart + 22.hours
        assertEquals(FlightPhase.Landed, statusAt(flight, seen, seen + 11.hours + 59.minutes).phase)
        assertEquals(FlightPhase.Hidden, statusAt(flight, seen, seen + 12.hours).phase)
    }

    @Test
    fun hiddenThirtySixHoursAfterTheDateStartEvenWithoutASighting() {
        assertEquals(FlightPhase.Scheduled, statusAt(null, noon, dateStart + 35.hours).phase)
        assertEquals(FlightPhase.Hidden, statusAt(null, noon, dateStart + 36.hours).phase)
    }

    @Test
    fun aGroundSpeedUnder50KmhGivesNoEta() {
        val status = statusAt(northOfLed(600.0, 11_000f, 20f), noon, noon)
        assertNull(status.eta, "too slow for an estimate")
    }
}

private val tile = checkNotNull(flightWidget(date).flight)

class FlightPollingTest {
    private val noon = dateStart + 12.hours

    @Test
    fun theOwnerPollsInsideTheWindowAndNotBeforeOrAfterIt() = runTest {
        val polling = FlightPolling(tables)

        assertFalse(polling.active(tile, null, dateStart - 4.hours))
        assertTrue(polling.active(tile, null, dateStart - 2.hours))
        assertTrue(polling.active(tile, null, noon))
        assertFalse(polling.active(tile, null, dateStart + 37.hours))
        assertFalse(polling.active(null, null, noon))
    }

    @Test
    fun theOwnerKeepsPollingWhileTheAircraftIsInTheAir() = runTest {
        val polling = FlightPolling(tables)
        val seen = Sighting(northOfLed(600.0, 11_000f, 800f), noon)

        assertTrue(polling.active(tile, seen, noon + 5.minutes))
    }

    @Test
    fun theOwnerStopsAtLandingAndStaysStoppedAfterTheLandedSightingExpires() = runTest {
        val polling = FlightPolling(tables)
        val landed = Sighting(northOfLed(0.0, 0f, 5f, onGround = true), noon)

        assertFalse(polling.active(tile, landed, noon + 5.minutes))
        assertFalse(polling.active(tile, null, noon + 2.hours))
        assertFalse(polling.active(tile, null, noon + 20.hours))
    }

    @Test
    fun aDifferentFlightPollsAgainAfterALanding() = runTest {
        val polling = FlightPolling(tables)
        val landed = Sighting(northOfLed(0.0, 0f, 5f, onGround = true), noon)
        assertFalse(polling.active(tile, landed, noon + 5.minutes))

        val next = tile.copy(date = Date(year = 2027, month = 3, day = 5))

        assertTrue(polling.active(next, null, noon + 13.hours))
    }
}
