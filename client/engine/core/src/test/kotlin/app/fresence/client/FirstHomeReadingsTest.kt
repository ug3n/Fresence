package app.fresence.client

import app.fresence.client.catalog.WeatherUrls
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.store.Stores
import app.fresence.model.DeviceId
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import app.fresence.model.SessionState
import app.fresence.model.WidgetState
import app.fresence.model.resolveCard
import com.squareup.wire.GrpcCall
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Weather
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.CreateAccountRequest
import fresence.identity.v1.CreateAccountResponse
import fresence.identity.v1.GetRegistrationChallengeRequest
import fresence.identity.v1.GetRegistrationChallengeResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

class FirstHomeReadingsTest {
    @Test
    fun ownCardShowsClockAndBatteryBeforeTheAccountExists() = runTest {
        val env = testEnv()
        val key = aesKey()
        val stores = Stores.open(env, tempDir()) { key }
        val layout = Layout(
            row = listOf(Widget(weather = WeatherTile(ref = ElementRef(element = "weather")))),
            detail = listOf(
                Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone"))),
                Widget(place = Place(col = 2, cols = 2, rows = 1), battery = BatteryTile(devices = listOf(ByteString.EMPTY))),
            ),
        )
        val creating = CompletableDeferred<Unit>()
        val release = CompletableDeferred<CreateAccountResponse>()
        val collector = object : Collector {
            override val changes = emptyFlow<Unit>()

            override suspend fun collect(request: CollectRequest): Readings = Readings.of(
                Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)),
                Element(id = "battery", battery = Battery(level = 0.75f)),
            )

            override fun incognitoStarted(at: Instant) = Unit
        }
        val core = Core(
            env,
            stores,
            CorePlatform("android", "test", null, DeviceInfo(DeviceName("Phone"), DeviceKind.DEVICE_KIND_PHONE), "http://127.0.0.1:1", tempDir()),
            collector = collector,
            starterLayouts = { listOf(layout) },
            graph = CoreGraph(
                weatherUrls = WeatherUrls("http://127.0.0.1:1", emptyList(), "http://127.0.0.1:1"),
                wrapAccountService = { real ->
                    object : AccountServiceClient by real {
                        override fun GetRegistrationChallenge(): GrpcCall<GetRegistrationChallengeRequest, GetRegistrationChallengeResponse> =
                            GrpcCall { GetRegistrationChallengeResponse() }

                        override fun CreateAccount(): GrpcCall<CreateAccountRequest, CreateAccountResponse> {
                            val call = real.CreateAccount()
                            return object : GrpcCall<CreateAccountRequest, CreateAccountResponse> by call {
                                override suspend fun execute(request: CreateAccountRequest): CreateAccountResponse {
                                    creating.complete(Unit)
                                    return release.await()
                                }
                            }
                        }
                    }
                },
            ),
        )
        core.setPresent(true)
        core.start()
        val account = backgroundScope.launch { core.createAccount("Quiet Otter") }
        runCurrent()
        assertEquals(true, creating.isCompleted)
        assertEquals(SessionState.NoAccount, core.model.value.session)
        assertNull(core.model.value.me)
        val device = DeviceId(ByteString.EMPTY)
        val preview = Card(name = "Quiet Otter", layout = layout, devices = listOf(Device(device_id = device.bytes)))
        val shown = resolveCard(preview, setOf(device), core.model.value.roomlessReadings, env.clock.now())
        assertIs<WidgetState.Absent>(shown.row.single().state)
        val clock = assertIs<WidgetState.Shown>(shown.detail[0].state)
        val battery = assertIs<WidgetState.Shown>(shown.detail[1].state)
        assertEquals(21600, clock.elements.getValue("time_zone").element.time_zone?.utc_offset_s)
        assertEquals(0.75f, battery.elements.values.single().element.battery?.level)

        core.publisher.submitPublic(Element(id = "weather", weather = Weather(place = "Bishkek")))
        runCurrent()
        val fetched = resolveCard(preview, setOf(device), core.model.value.roomlessReadings, env.clock.now())
        assertIs<WidgetState.Shown>(fetched.row.single().state)
        val fetchedClock = assertIs<WidgetState.Shown>(fetched.detail[0].state)
        assertNull(clock.elements["weather"])
        assertEquals("Bishkek", fetchedClock.elements.getValue("weather").element.weather?.place)
        assertEquals(clock.elements.getValue("time_zone"), fetchedClock.elements.getValue("time_zone"))
        assertEquals(shown.detail[1], fetched.detail[1])
        account.cancel()
        core.close()
    }
}
