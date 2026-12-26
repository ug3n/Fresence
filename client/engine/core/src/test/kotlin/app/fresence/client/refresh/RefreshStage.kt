package app.fresence.client.refresh

import app.fresence.client.RecordingLogger
import app.fresence.client.TestEpoch
import app.fresence.client.TestHome
import app.fresence.client.catalog.AirCell
import app.fresence.client.crypto.wireOf
import app.fresence.client.flights.FlightTables
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.integrations.KeyAnswer
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.SyncStore
import app.fresence.client.testEnv
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.IQAIR
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Card
import fresence.content.v1.Date
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Layout
import fresence.content.v1.Refreshed
import fresence.content.v1.Weather
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

val bobId = AccountId("bob".encodeUtf8())
val aliceId = AccountId("alice".encodeUtf8())
val markId = AccountId("mark".encodeUtf8())
val roomA = RoomId("room-a".encodeUtf8())
val roomB = RoomId("room-b".encodeUtf8())
val bobDevice = DeviceId("bob-phone".encodeUtf8())

val airWidget = Widget(air = AirTile(ref = ElementRef(element = "air")))
val weatherWidget = Widget(weather = WeatherTile(ref = ElementRef(element = "weather")))

fun flightWidget(date: Date) = Widget(
    flight = FlightTile(
        ref = ElementRef(element = "flight"),
        flight_number = "SU1234",
        callsign = "AFL1234",
        date = date,
        origin = "SVO",
        destination = "LED",
    ),
)

fun cardOf(vararg widgets: Widget) = Card(layout = Layout(row = widgets.toList()))

fun airElement(observedAt: Instant, aqi: Int = 80, lat: Int = 558, lon: Int = 376) = Element(
    id = "air",
    observed_at = wireOf(observedAt),
    valid_for = com.squareup.wire.Duration.ofSeconds(6 * 3600L, 0),
    air = AirQuality(us_aqi = aqi, main_pollutant = "p2", lat_e1 = lat, lon_e1 = lon, city = "Moscow"),
)

fun refreshedAirElement(at: Instant, lat: Int = 558, lon: Int = 376) = Element(
    id = refreshedId(bobId, "air"),
    observed_at = wireOf(at),
    valid_for = com.squareup.wire.Duration.ofSeconds(6 * 3600L, 0),
    refreshed = Refreshed(owner_account = bobId.bytes, element = "air", fetched_at = wireOf(at), air = airElement(at, lat = lat, lon = lon).air),
)

fun refreshedFlight(at: Instant, lat: Float, lon: Float, altitude: Float, speed: Float) = Element(
    id = refreshedId(bobId, "flight"),
    observed_at = wireOf(at),
    valid_for = com.squareup.wire.Duration.ofSeconds(900, 0),
    refreshed = Refreshed(
        owner_account = bobId.bytes,
        element = "flight",
        fetched_at = wireOf(at),
        flight = flightSighting(at, lat, lon, altitude, speed).flight,
    ),
)

fun refreshFixture(name: String): String =
    checkNotNull(Stage::class.java.getResourceAsStream("/app/fresence/client/refresh/$name")) { "no fixture $name" }.use { it.readBytes().decodeToString() }

class ConstRandom(private val fraction: Double) : Random() {
    override fun nextBits(bitCount: Int): Int = (fraction * (1L shl bitCount)).toInt()
}

class StaticKeys(private val providers: Set<String>) : IntegrationKeys {
    override fun has(provider: String): Boolean = provider in providers

    override suspend fun <T : Any> call(provider: String, request: suspend (key: String) -> KeyAnswer<T>): T? = null
}

class StageState(
    val members: Map<RoomId, Set<AccountId>>,
    val cards: Map<RoomId, Map<AccountId, Card>>,
    val owned: Map<ElementId, Element>,
    val refreshed: Map<AccountId, Map<String, Pair<Element, Set<RoomId>>>>,
)

// Bob owns the card and his elements; the viewers are room members whose own refreshed elements reach the rooms they were put for.
class Stage(private val test: TestScope, cards: Map<RoomId, Card>, members: Map<RoomId, Set<AccountId>>, owned: Map<ElementId, Element>) {
    val state = MutableStateFlow(
        StageState(members, cards.mapValues { (_, card) -> mapOf(bobId to card) }, owned, emptyMap()),
    )

    fun viewer(
        me: AccountId,
        random: Random,
        keys: Set<String> = setOf(IQAIR),
        flight: suspend (String) -> Element? = { null },
        home: TestHome = TestHome(),
    ): Viewer = Viewer(test, this, me, random, StaticKeys(keys), flight, home)

    fun plant(by: AccountId, element: Element, rooms: Set<RoomId>) {
        state.update { s -> StageState(s.members, s.cards, s.owned, s.refreshed + (by to (s.refreshed[by].orEmpty() + (element.id to (element to rooms))))) }
    }

    fun expireEverything() {
        state.update { s -> StageState(s.members, s.cards, emptyMap(), emptyMap()) }
    }

    fun showCard(room: RoomId, card: Card) {
        state.update { s -> StageState(s.members, s.cards + (room to mapOf(bobId to card)), s.owned, s.refreshed) }
    }

    fun worldFor(me: AccountId): RefreshWorld {
        val now = state.value
        val cards = now.cards.mapValues { (_, byAccount) -> byAccount.mapValues { (_, card) -> MemberCard(card, 1, emptyMap()) } }
        val elements = now.cards.keys.associateWith { room ->
            buildMap<AccountId, Map<DeviceId, Map<ElementId, Element>>> {
                put(bobId, mapOf(bobDevice to now.owned))
                for ((account, held) in now.refreshed) {
                    val here = held.filterValues { (_, rooms) -> room in rooms }
                    if (here.isNotEmpty()) put(account, mapOf(DeviceId(account.bytes) to here.entries.associate { ElementId(it.key) to it.value.first }))
                }
            }
        }
        return RefreshWorld(me, now.members, cards, elements)
    }
}

class Viewer(
    test: TestScope,
    val stage: Stage,
    val me: AccountId,
    random: Random,
    keys: IntegrationKeys,
    flight: suspend (String) -> Element?,
    home: TestHome,
) {
    val log = RecordingLogger()
    private val base = test.testEnv(log)
    private val scope = CoroutineScope(test.backgroundScope.coroutineContext + SupervisorJob(test.backgroundScope.coroutineContext[Job]))
    val env: CoreEnv = CoreEnv(scope, base.dispatchers, base.clock, log)
    val sync = SyncStore(env, FileStateStore(File(home.dir, "sync.pb"), AesGcmCipher("fresence/sync/v1".encodeToByteArray()) { home.key }, log))
    val view = RefreshView()
    val reconnect = Reconnect()
    var airFailure: Exception? = null
    internal val privacy = MutableStateFlow(Privacy())
    val airFetches = mutableListOf<AirCell>()
    val flightFetches = mutableListOf<String>()
    private val heldIds = MutableStateFlow<Set<String>>(emptySet())

    val outbox = object : RefreshOutbox {
        override val held: StateFlow<Set<String>> get() = heldIds

        override fun put(element: Element, rooms: Set<RoomId>) {
            stage.plant(me, element, rooms)
            heldIds.update { it + element.id }
        }

        override fun retarget(audience: Map<String, Set<RoomId>>) {
            val current = stage.state.value.refreshed[me].orEmpty()
            val mine = current.mapNotNull { (id, held) ->
                val rooms = audience[id].orEmpty()
                if (rooms.isEmpty()) null else id to (held.first to rooms)
            }.toMap()
            if (mine == current) return
            stage.state.update { s -> StageState(s.members, s.cards, s.owned, s.refreshed + (me to mine)) }
            heldIds.value = mine.keys
        }
    }

    private val world = stage.state.map { stage.worldFor(me) }.stateIn(test.backgroundScope, SharingStarted.Eagerly, stage.worldFor(me))

    val scheduler = RefreshScheduler(
        env,
        ServerClock(env.clock),
        keys,
        view.state,
        world,
        privacy,
        RefreshFetchers(
            air = { cell ->
                airFetches += cell
                airFailure?.let { throw it }
                Element(id = "air", air = AirQuality(us_aqi = 120, main_pollutant = "p2", lat_e1 = cell.latE1, lon_e1 = cell.lonE1, city = "Moscow"))
            },
            flight = { callsign ->
                flightFetches += callsign
                flight(callsign)
            },
        ),
        outbox,
        FlightTables.Bundled,
        RefreshMemory(sync),
        reconnect,
        random,
    ).also { it.start() }

    suspend fun stop() {
        sync.flush()
        scope.cancel()
    }

    val published: Map<String, Pair<Element, Set<RoomId>>> get() = stage.state.value.refreshed[me].orEmpty()
}

val staleAir = TestEpoch - 2.hours

fun weatherElement(observedAt: Instant) = Element(
    id = "weather",
    observed_at = wireOf(observedAt),
    valid_for = com.squareup.wire.Duration.ofSeconds(2 * 24 * 3600L, 0),
    weather = Weather(place = "Moscow"),
)

fun flightSighting(observedAt: Instant, lat: Float, lon: Float, altitude: Float, speed: Float, onGround: Boolean = false) = Element(
    id = "flight",
    observed_at = wireOf(observedAt),
    valid_for = com.squareup.wire.Duration.ofSeconds(1800, 0),
    flight = Flight(
        callsign = "AFL1234",
        lat_deg = lat,
        lon_deg = lon,
        altitude_m = altitude,
        ground_speed_kmh = speed,
        track_deg = 300f,
        on_ground = onGround,
    ),
)
