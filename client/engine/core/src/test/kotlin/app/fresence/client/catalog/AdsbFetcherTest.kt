package app.fresence.client.catalog

import app.fresence.client.FakeHost
import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.refresh.refreshFixture
import app.fresence.model.ClientError
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CALLSIGN_PATH = "/api/v2/callsign/AFL1234"

class AdsbFetcherTest {
    private val host = FakeHost()

    @AfterTest
    fun stop() = host.close()

    private fun TestScope.fetcher() = AdsbFetcher(OkHttpClient(), "test", RecordingLogger(), TestClock(testScheduler), "${host.url}/api/v2/callsign")

    @Test
    fun aRecordedAnswerMapsToAFlightInMetresAndKilometresPerHour() = runTest {
        host.serve(CALLSIGN_PATH, refreshFixture("adsbfi_callsign_afl1234.json"))

        val element = assertNotNull(fetcher().fetch("afl1234"))

        assertEquals("flight", element.id)
        val flight = assertNotNull(element.flight)
        assertEquals("AFL1234", flight.callsign)
        assertEquals(57.412345f, flight.lat_deg)
        assertEquals(33.918765f, flight.lon_deg)
        assertEquals(10_972.8f, flight.altitude_m, 0.5f)
        assertEquals(801.0f, flight.ground_speed_kmh, 0.5f)
        assertEquals(301.4f, flight.track_deg)
        assertEquals(false, flight.on_ground)
    }

    @Test
    fun anAircraftOnTheGroundHasNoAltitude() = runTest {
        host.serve(CALLSIGN_PATH, refreshFixture("adsbfi_callsign_ground.json"))

        val flight = assertNotNull(assertNotNull(fetcher().fetch("AFL1234")).flight)

        assertTrue(flight.on_ground)
        assertEquals(0f, flight.altitude_m)
    }

    @Test
    fun noAircraftOrAStalePositionIsNothing() = runTest {
        host.serve(CALLSIGN_PATH, refreshFixture("adsbfi_callsign_none.json"))
        assertNull(fetcher().fetch("AFL1234"))

        host.serve(CALLSIGN_PATH, refreshFixture("adsbfi_callsign_stale.json"))
        assertNull(fetcher().fetch("AFL1234"))
    }

    @Test
    fun aMalformedCallsignIsRefusedBeforeAnyRequest() = runTest {
        assertFailsWith<ClientError.Failed> { fetcher().fetch("../etc") }
        assertEquals(null, host.requests[CALLSIGN_PATH])
    }

    @Test
    fun aRateLimitAnswerIsALimitError() = runTest {
        host.statuses[CALLSIGN_PATH] = 429
        host.retryAfters[CALLSIGN_PATH] = "30"

        val failure = assertFailsWith<ClientError.Limit> { fetcher().fetch("AFL1234") }

        assertEquals(30, failure.retryAfter?.inWholeSeconds)
    }

    @Test
    fun aDeviceSendsAtMostOneRequestASecond() = runTest {
        host.serve(CALLSIGN_PATH, refreshFixture("adsbfi_callsign_none.json"))
        val fetcher = fetcher()

        val started = testScheduler.currentTime
        repeat(3) { fetcher.fetch("AFL1234") }

        assertTrue(testScheduler.currentTime - started >= 2_000, "three requests need at least two seconds: ${testScheduler.currentTime - started} ms")
        assertEquals(3, host.requests[CALLSIGN_PATH])
    }
}
