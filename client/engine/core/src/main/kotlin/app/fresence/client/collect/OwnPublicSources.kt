package app.fresence.client.collect

import app.fresence.client.catalog.AdsbFetcher
import app.fresence.client.catalog.AirCell
import app.fresence.client.catalog.AirFetcher
import app.fresence.client.catalog.ChessFetcher
import app.fresence.client.catalog.WeatherFetcher
import app.fresence.client.catalog.WeatherUrls
import app.fresence.client.crypto.instantOf
import app.fresence.client.flights.FlightTables
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.refresh.FlightPolling
import app.fresence.client.refresh.RefreshFetchers
import app.fresence.client.refresh.RefreshSetup
import app.fresence.client.refresh.RefreshSources
import app.fresence.client.refresh.Sighting
import app.fresence.client.refresh.minutely
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.model.AccountContent
import app.fresence.model.ElementId
import app.fresence.model.IQAIR
import app.fresence.model.RoomId
import fresence.content.v1.Element
import fresence.content.v1.FlightTile
import fresence.content.v1.PersonSettings
import fresence.content.v1.WeatherPlace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.random.Random
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val AIR_SLOT = 1.hours
private val FLIGHT_SLOT = 5.minutes

fun isPublic(id: String): Boolean = OwnPublicSources.has(id)

// This device's own values that anyone could ask the public internet for. Another one is one entry of SOURCES and
// its fetcher in client/catalog; the keys of SOURCES are also what isPublic answers.
internal class OwnPublicSources(
    private val env: CoreEnv,
    http: OkHttpClient,
    version: String,
    weatherUrls: WeatherUrls,
    setup: RefreshSetup,
    private val keys: IntegrationKeys,
    private val random: Random,
    private val serverClock: ServerClock,
    private val accounts: Flow<AccountContent?>,
    private val account: () -> AccountContent?,
    private val present: Flow<Boolean>,
    private val privacy: Flow<Privacy>,
    private val wanted: Flow<Set<String>>,
    private val own: Flow<Map<RoomId, Map<ElementId, Element>>>,
    private val publish: (Element) -> Unit,
    private val held: suspend (String) -> Instant?,
    private val reconnect: Reconnect,
) {
    private class Run(val source: PublicSource, val active: Flow<Boolean>, val input: Flow<Any?>)

    private val weather = WeatherFetcher(http, version, env.log, env.clock, weatherUrls)
    private val chess = ChessFetcher(http, version, env.log)
    private val air = AirFetcher(http, version, env.log, keys, setup.iqairUrl)
    private val flights = AdsbFetcher(http, version, env.log, env.clock, setup.adsbUrl)

    // The friend refresh asks through the same instances, so their request limits hold for the device.
    val refreshFetchers = RefreshFetchers({ cell -> air.fetch(cell) }, { callsign -> flights.fetch(callsign) })

    private val runs = SOURCES.map { (id, open) -> open(id) }

    suspend fun searchPlaces(query: String): List<WeatherPlace> = weather.search(query, Locale.getDefault().language)

    fun start() {
        for (run in runs) {
            env.scope.launch(env.dispatchers.default) { run.source.run(run.active, run.input) }
        }
    }

    private fun <T> bySetting(id: String, input: (PersonSettings) -> T, ready: (T) -> Boolean, fetch: suspend (T) -> Element): Run {
        fun inputOf(content: AccountContent?): T = input(content?.settings ?: PersonSettings())
        val content = accounts.distinctUntilChanged()
        val active = combine(present, privacy, content, wanted) { here, hides, shown, wantedIds ->
            val referenced = shown?.let { Elements.referenced(it, id) } == true || id in wantedIds
            here && !hides.incognito && referenced && ready(inputOf(shown))
        }
        val source = PublicSource(env, id, { fetch(inputOf(account())) }, publish, held, reconnect, random)
        return Run(source, active, content.map(::inputOf).distinctUntilChanged())
    }

    private fun ownAir(id: String): Run {
        val content = accounts.distinctUntilChanged()
        val active = combine(present, privacy, content, minutely) { here, hides, shown, _ ->
            here && !hides.incognito && shown != null && Elements.referenced(shown, id) && keys.has(IQAIR)
        }
        val source = PublicSource(env, id, ::fetchOwnAir, publish, held, reconnect, random, AIR_SLOT)
        return Run(source, active, content.map { it?.settings?.weather_place }.distinctUntilChanged())
    }

    private suspend fun fetchOwnAir(): Element {
        val place = account()?.settings?.weather_place
        val at = weather.locate(place)
        val element = air.fetch(AirCell.of(at.latitude, at.longitude))
        return if (place != null) element else element.copy(air = element.air?.copy(city = ""))
    }

    private fun ownFlight(id: String): Run {
        val content = accounts.distinctUntilChanged()
        val seen = own.map(::ownSighting).distinctUntilChanged()
        val polling = FlightPolling(FlightTables.Bundled)
        val active = combine(present, privacy, content, seen, minutely) { here, hides, shown, sighting, _ ->
            val tile = shown?.let(::flightTileOf)
            polling.active(tile, sighting, serverClock.now()) && here && !hides.incognito
        }
        val source = PublicSource(env, id, ::fetchOwnFlight, publish, held, reconnect, random, FLIGHT_SLOT)
        return Run(source, active, content.map { it?.let(::flightTileOf)?.callsign.orEmpty() }.distinctUntilChanged())
    }

    private suspend fun fetchOwnFlight(): Element? = account()?.let(::flightTileOf)?.let { flights.fetch(it.callsign) }

    companion object {
        private val SOURCES = linkedMapOf<String, OwnPublicSources.(String) -> Run>(
            "weather" to { id -> bySetting(id, { it.weather_place }, { true }) { weather.fetch(it) } },
            "chess" to { id -> bySetting(id, { it.chess_user }, String::isNotBlank) { chess.fetch(it) } },
            RefreshSources.AIR to OwnPublicSources::ownAir,
            RefreshSources.FLIGHT to OwnPublicSources::ownFlight,
        )

        fun has(id: String): Boolean = id in SOURCES
    }
}

private fun ownSighting(own: Map<RoomId, Map<ElementId, Element>>): Sighting? = own.values.mapNotNull { it[ElementId("flight")] }
    .mapNotNull { element -> element.flight?.let { flight -> element.observed_at?.let { Sighting(flight, instantOf(it)) } } }
    .maxByOrNull { it.at }

private fun flightTileOf(content: AccountContent): FlightTile? = (listOfNotNull(content.main_card) + content.room_cards.values).firstNotNullOfOrNull { card ->
    card.layout?.let { it.row + it.detail }.orEmpty().firstNotNullOfOrNull { widget -> widget.flight?.takeIf { it.callsign.isNotBlank() } }
}
