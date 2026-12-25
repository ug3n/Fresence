package app.fresence.client.collect

import app.fresence.client.FakeHost
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.catalog.WeatherUrls
import app.fresence.client.joinAndWait
import app.fresence.client.runtime.SystemClock
import app.fresence.client.scenario
import app.fresence.model.ElementId
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.PersonSettings
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.ClassRule
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private const val HOURS_SERVED = 72
private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_DAY = 86_400L
private const val FORECAST = "/v1/forecast"

internal object FirstInTheSlot : Random() {
    override fun nextBits(bitCount: Int) = 0
}

private fun forecast(): String {
    val dayStart = SystemClock.now().epochSeconds / SECONDS_PER_DAY * SECONDS_PER_DAY - SECONDS_PER_DAY
    fun column(value: (Int) -> String) = List(HOURS_SERVED, value).joinToString(",", "[", "]")
    return """{
        "hourly": {
            "time": ${column { (dayStart + it * SECONDS_PER_HOUR).toString() }},
            "temperature_2m": ${column { "10.5" }},
            "weather_code": ${column { "3" }},
            "precipitation": ${column { "0.0" }},
            "cloud_cover": ${column { "100.0" }},
            "wind_speed_10m": ${column { "10" }},
            "wind_direction_10m": ${column { "180.0" }}
        },
        "daily": {
            "time": [$dayStart, ${dayStart + SECONDS_PER_DAY}, ${dayStart + 2 * SECONDS_PER_DAY}],
            "sunrise": [${dayStart + 21600}, ${dayStart + SECONDS_PER_DAY + 21700}, ${dayStart + 2 * SECONDS_PER_DAY + 21800}],
            "sunset": [${dayStart + 61200}, ${dayStart + SECONDS_PER_DAY + 61300}, null]
        }
    }"""
}

private fun FakeHost.city(name: String) = serve("/v1/search", """{"results": [{"name": "$name", "latitude": 52.52, "longitude": 13.41}]}""")

private fun FakeHost.urls() = WeatherUrls("$url/v1/search", listOf("$url/ip"), "$url$FORECAST")

private val weatherCard = Card(layout = Layout(row = listOf(Widget(weather = WeatherTile(ref = ElementRef(element = "weather"))))))

private suspend fun TestDevice.showWeatherOf(place: String) = editAccount(null) {
    it.copy(main_card = weatherCard, settings = (it.settings ?: PersonSettings()).copy(weather_place = place))
}

private suspend fun TestDevice.weatherPlaceSeenBy(friend: TestDevice, expected: String) {
    val me = awaitModel { it.me != null }.me!!
    withContext(Dispatchers.Default) {
        withTimeout(30.seconds) {
            friend.core.elements.first { all ->
                all.values.any { accounts -> accounts[me.account]?.get(me.device)?.get(ElementId("weather"))?.weather?.place == expected }
            }
        }
    }
}

private suspend fun TestDevice.awaitRoomlessWeatherOf(place: String) = awaitModel("the weather of $place in no room") { model ->
    model.roomlessReadings.values.any { it[ElementId("weather")]?.weather?.place == place }
}

class PublicSourceScenarioTest {
    @Test
    fun weatherReachesAFriendOnlyWhilePresentAndFollowsAChangedPlace() = scenario {
        val host = FakeHost().also {
            it.city("Berlin")
            it.serve(FORECAST, forecast())
        }
        val ann = harness.device("Ann", weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot).also { it.createAccount("Ann") }
        val room = ann.createRoom("Work")
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, 1, 1.days))

        ann.showWeatherOf("Berlin")
        assertNull(host.requests[FORECAST], "nothing is fetched while the user is away")

        ann.core.setPresent(true)
        ann.weatherPlaceSeenBy(bob, "Berlin")

        host.city("Paris")
        ann.showWeatherOf("Paris")
        ann.weatherPlaceSeenBy(bob, "Paris")
        assertEquals(2, host.requests[FORECAST], "the changed place is fetched at once, the unchanged slot is not asked again")
        host.close()
    }

    @Test
    fun aWeatherPlaceSetOfflineIsFetchedAndShownOnTheOwnCardAtOnce() = scenario {
        val host = FakeHost().also {
            it.city("Berlin")
            it.serve(FORECAST, forecast())
        }
        val ann = harness.device("Ann", weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot).also { it.createAccount("Ann") }
        ann.createRoom("Work")
        ann.core.setPresent(true)
        harness.setOffline(true)
        try {
            ann.showWeatherOf("Berlin")
            ann.weatherPlaceSeenBy(ann, "Berlin")
        } finally {
            harness.setOffline(false)
            host.close()
        }
    }

    @Test
    fun aRestartedDeviceKeepsItsLiveWeatherWithoutAskingAgain() = scenario {
        val host = FakeHost().also {
            it.city("Berlin")
            it.serve(FORECAST, forecast())
        }
        val ann = harness.device("Ann", weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot).also { it.createAccount("Ann") }
        val room = ann.createRoom("Work")
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, 1, 1.days))
        ann.showWeatherOf("Berlin")
        ann.core.setPresent(true)
        ann.weatherPlaceSeenBy(bob, "Berlin")
        ann.stop()
        host.city("Paris")

        val again = harness.device("Ann", home = ann.home, weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot)
        again.awaitModel { it.me != null && it.rooms.isNotEmpty() }
        again.core.setPresent(true)
        again.weatherPlaceSeenBy(again, "Berlin")
        assertEquals(1, host.requests[FORECAST], "the slot the live weather was observed in is not asked again")
        again.weatherPlaceSeenBy(bob, "Berlin")
        host.close()
    }

    @Test
    fun aDevicePresentFromItsColdStartWaitsForItsStoredWeatherInsteadOfAskingAgain() = scenario {
        val host = FakeHost().also {
            it.city("Berlin")
            it.serve(FORECAST, forecast())
        }
        val ann = harness.device("Ann", weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot).also { it.createAccount("Ann") }
        val room = ann.createRoom("Work")
        ann.showWeatherOf("Berlin")
        ann.core.setPresent(true)
        ann.weatherPlaceSeenBy(ann, "Berlin")
        ann.awaitPasses(pass = {}, probe = { ann.core.publisher.ownSections()[room]?.elements.orEmpty() }) { stored ->
            stored.any { it.id == "weather" }
        }
        ann.stop()
        host.city("Paris")

        val again = harness.device("Ann", start = false, home = ann.home, weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot)
        again.core.setPresent(true)
        again.core.start()
        again.weatherPlaceSeenBy(again, "Berlin")
        assertEquals(1, host.requests[FORECAST], "the stored weather answers, whatever loads first")
        host.close()
    }

    @Test
    fun aColdStartInNoRoomFetchesTheWeatherSinceNothingIsStored() = scenario {
        val host = FakeHost().also {
            it.city("Berlin")
            it.serve(FORECAST, forecast())
        }
        val ann = harness.device("Ann", weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot).also { it.createAccount("Ann") }
        ann.showWeatherOf("Berlin")
        ann.core.setPresent(true)
        ann.awaitRoomlessWeatherOf("Berlin")
        ann.stop()
        host.city("Paris")

        val again = harness.device("Ann", start = false, home = ann.home, weatherUrls = host.urls(), publicSourceRandom = FirstInTheSlot)
        again.core.setPresent(true)
        again.core.start()
        again.awaitRoomlessWeatherOf("Paris")
        host.close()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness()
    }
}
