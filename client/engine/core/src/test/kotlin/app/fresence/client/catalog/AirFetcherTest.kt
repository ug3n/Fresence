package app.fresence.client.catalog

import app.fresence.client.FakeHost
import app.fresence.client.RecordingLogger
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.integrations.KeyAnswer
import app.fresence.client.refresh.refreshFixture
import app.fresence.model.ClientError
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val KEY = "iqair-secret-key-123"
private const val NEAREST_CITY = "/v2/nearest_city"

private class KeyHolder(private val present: Boolean = true) : IntegrationKeys {
    val answers = mutableListOf<KeyAnswer<*>>()
    var calls = 0

    override fun has(provider: String): Boolean = present

    override suspend fun <T : Any> call(provider: String, request: suspend (key: String) -> KeyAnswer<T>): T? {
        calls++
        val answer = request(KEY)
        answers += answer
        return (answer as? KeyAnswer.Ok)?.value
    }
}

class AirFetcherTest {
    private val host = FakeHost()
    private val log = RecordingLogger()
    private val keys = KeyHolder()

    @AfterTest
    fun stop() = host.close()

    private fun fetcher(holder: IntegrationKeys = keys) = AirFetcher(OkHttpClient(), "test", log, holder, "${host.url}$NEAREST_CITY")

    @Test
    fun aRecordedNearestCityAnswerBecomesAnAirElementForTheCell() = runTest {
        host.serve(NEAREST_CITY, refreshFixture("iqair_nearest_city_moscow.json"))

        val element = fetcher().fetch(AirCell.of(55.7558, 37.6173))

        assertEquals("air", element.id)
        val air = assertNotNull(element.air)
        assertEquals(160, air.us_aqi)
        assertEquals("p2", air.main_pollutant)
        assertEquals("Moscow", air.city)
        assertEquals(558, air.lat_e1)
        assertEquals(376, air.lon_e1)
    }

    @Test
    fun noCoordinateFinerThanTheCellIsSent() = runTest {
        host.serve(NEAREST_CITY, refreshFixture("iqair_nearest_city_moscow.json"))

        fetcher().fetch(AirCell.of(55.755826, 37.617300))

        val query = host.queries.getValue(NEAREST_CITY).split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals(setOf("lat", "lon", "key"), query.keys)
        assertEquals("55.8", query["lat"])
        assertEquals("37.6", query["lon"])
        assertEquals(KEY, query["key"])
    }

    @Test
    fun aPinnedPlaceIsRoundedTheSameWay() = runTest {
        host.serve(NEAREST_CITY, refreshFixture("iqair_nearest_city_moscow.json"))

        val element = fetcher().fetch(AirCell.of(52.52, 13.41))

        assertEquals("lat=52.5&lon=13.4&key=$KEY", host.queries.getValue(NEAREST_CITY))
        assertEquals(525, element.air?.lat_e1)
        assertEquals(134, element.air?.lon_e1)
    }

    @Test
    fun cellsRoundToTheNearestTenthAndStayInRange() {
        assertEquals(AirCell(558, 376), AirCell.of(55.7558, 37.6173))
        assertEquals(AirCell(-339, 1512), AirCell.of(-33.8688, 151.2093))
        assertEquals(AirCell(900, 1800), AirCell.of(90.4, 180.9))
        assertEquals("-33.9", AirCell.of(-33.8688, 151.2093).latitude)
    }

    @Test
    fun aTooManyRequestsAnswerIsRateLimited() = runTest {
        host.statuses[NEAREST_CITY] = 429

        assertFailsWith<ClientError.Failed> { fetcher().fetch(AirCell(558, 376)) }

        assertEquals(listOf<KeyAnswer<*>>(KeyAnswer.RateLimited), keys.answers)
    }

    @Test
    fun aRejectedKeyIsReportedAsRejected() = runTest {
        host.statuses[NEAREST_CITY] = 401

        assertFailsWith<ClientError.Failed> { fetcher().fetch(AirCell(558, 376)) }

        assertEquals(listOf<KeyAnswer<*>>(KeyAnswer.Rejected), keys.answers)
    }

    @Test
    fun aFailStatusBodyIsAFailureAndTheKeyIsNeverLogged() = runTest {
        host.serve(NEAREST_CITY, refreshFixture("iqair_call_limit_reached.json"))

        assertFailsWith<ClientError.Failed> { fetcher().fetch(AirCell(558, 376)) }

        assertTrue(keys.answers.single() is KeyAnswer.Failed)
        assertEquals(1, log.fields("error:catalog_air_answer_unreadable").size)
        assertFalse(log.events.any { KEY in it }, "no event carries the key")
        assertFalse(log.fields("error:catalog_air_answer_unreadable").any { fields -> fields.values.any { KEY in it.toString() } })
    }

    @Test
    fun noUsableKeyIsAFailureOfTheFetch() = runTest {
        val none = object : IntegrationKeys {
            override fun has(provider: String): Boolean = false

            override suspend fun <T : Any> call(provider: String, request: suspend (key: String) -> KeyAnswer<T>): T? = null
        }

        assertFailsWith<ClientError.Failed> { fetcher(none).fetch(AirCell(558, 376)) }

        assertEquals(null, host.requests[NEAREST_CITY])
    }
}
