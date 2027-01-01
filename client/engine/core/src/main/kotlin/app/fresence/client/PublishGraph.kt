package app.fresence.client

import app.fresence.client.collect.Collector
import app.fresence.client.collect.OwnPublicSources
import app.fresence.client.delivery.ANSWER_KEY
import app.fresence.client.delivery.Written
import app.fresence.client.delivery.catchUp
import app.fresence.client.delivery.drawnKey
import app.fresence.client.delivery.publish.DeviceReadings
import app.fresence.client.delivery.publish.LastBatteries
import app.fresence.client.delivery.publish.PublishSignals
import app.fresence.client.delivery.publish.Publisher
import app.fresence.client.delivery.publish.standing
import app.fresence.client.delivery.publish.withLast
import app.fresence.client.delivery.stands
import app.fresence.client.delivery.tileKey
import app.fresence.client.flights.FlightTables
import app.fresence.client.identity.IdentityState
import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.integrations.Keyring
import app.fresence.client.media.ClipThumbnails
import app.fresence.client.media.ClipTrimmer
import app.fresence.client.media.Media
import app.fresence.client.media.PostArrivals
import app.fresence.client.refresh.RefreshMemory
import app.fresence.client.refresh.RefreshScheduler
import app.fresence.client.refresh.RefreshView
import app.fresence.client.refresh.RefreshWorld
import app.fresence.client.refresh.RefreshedValues
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rpc.BoundedText
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.derived
import app.fresence.client.stickers.ExchangeEnds
import app.fresence.client.stickers.ExchangeTimer
import app.fresence.client.tiles.MAX_PRINTED_BYTES
import app.fresence.client.tiles.OwnTileRooms
import app.fresence.client.tiles.OwnTiles
import app.fresence.client.tiles.TileApi
import app.fresence.client.tiles.drawings.OwnDrawingRooms
import app.fresence.client.tiles.withPictures
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.RoomId
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.local.v1.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal class PublishGraph(
    base: BaseGraph,
    group: GroupGraph,
    private val data: RoomDataGraph,
    collector: Collector?,
    starterCard: StateFlow<Card?>,
    ownCardBack: StateFlow<Boolean>,
    thumbnails: ClipThumbnails?,
    trimmer: ClipTrimmer?,
    photos: PhotoEncoder?,
    editConfig: suspend ((Config) -> Config) -> Unit,
) {
    private val env = base.env
    private val stores = base.stores
    private val platform = base.platform
    private val identity = group.identity
    private val rooms = group.rooms
    private val writer = group.writer
    private val shown = data.shown
    private val serverClock = data.serverClock

    val integrationKeys: IntegrationKeys = Keyring(
        env,
        { data.accountData.content.value },
        { provider -> base.providers[provider]?.callsPerMinute },
    )

    private val tileReads = MutableStateFlow<Set<String>>(emptySet())

    val publisher = Publisher(
        env, base.contentStore, writer, group.logs, shown, rooms.state, stores, serverClock,
        PublishSignals(rooms.loaded, rooms.synced, data.privacy, data.delivery.present, starterCard, ownCardBack, base.reconnect, tileReads),
        collector,
        data.pushed,
    )

    init {
        TileApi.builtAs(base.platform.version)
        // The first registration which matches a key wins.
        data.liveObjects.register({ it.content.repeats_done == null && group.isAccountGroup(it.group.toByteArray()) }) { _, w -> writer.repeat(w) }
        val feedKeys = listOf("avatar", "note/", ANSWER_KEY, "hidden")
        data.liveObjects.register({ w -> feedKeys.any { w.key.startsWith(it) } && standing(w) }) { _, w -> writer.repeat(w) }
        data.liveObjects.register({ tileKey(it.key) }) { _, w -> writer.repeat(w) }
        data.liveObjects.register({ it.key == "card" }, data.cards.turnedDown) { room, _ -> data.cards.publish(room) }
        data.liveObjects.register(::stillDrawn, publisher.turnedDown, publisher.stuck) { room, _ -> publisher.resend(room) }
    }

    private fun stillDrawn(w: Written): Boolean = drawnKey(w.key) && w.content.section?.standing(serverClock.now())?.isEmpty() != true

    private fun standing(w: Written): Boolean = rooms.state.value.rooms[RoomId(w.group)]?.policy?.let(w.content::stands) == true

    val refreshView = RefreshView()

    private val deviceReadings = DeviceReadings(env, shown, base.contentStore, writer, publisher)

    val readingsElsewhere: StateFlow<Map<DeviceId, Map<ElementId, Element>>> = deviceReadings.ofOthers
        .map { all -> all.entries.associate { (device, held) -> DeviceId(device) to held.mapKeys { ElementId(it.key) } } }
        .stateIn(env.scope, SharingStarted.Eagerly, emptyMap())

    val tileRooms = OwnTileRooms(
        shown, rooms.state, rooms.synced, data.privacy, base.contentStore, writer, group.logs::catchUp,
        { identity.crypto.cursor(it) }, data.cards::lastName, data.cards.state, data.addedDevice,
    )

    val tiles = OwnTiles(
        env, shown, stores.config.state, data.privacy, data.delivery.present, refreshView.state, serverClock, publisher, data.accountData, tileReads,
        platform.tileShell, BoundedText(base.publicHttp, platform.version, MAX_PRINTED_BYTES), editConfig,
        tileRooms,
        OwnDrawingRooms(
            shown,
            tileRooms.changes,
            tileRooms::shown,
            tileRooms::silent,
            tileRooms::draws,
            base.contentStore,
            writer,
            { identity.crypto.cursor(it) },
            serverClock::now,
        ),
        base.test.tileDrawingGap,
        data.intake.state,
        base.reconnect.count,
        deviceReadings,
        OwnTileJournal(data.tileRecords),
        data.tileInputs,
        data.tileRecords,
    )

    private val lastBatteries = LastBatteries(env, stores.sync, data.intake.state, shown, rooms.state, serverClock)

    val elements: StateFlow<RoomElements> =
        env.derived(data.intake.state, lastBatteries.state, publisher.own, publisher.posted, shown, tiles.friends.pictures, compute = ::elementsNow)

    fun elementsNow(): RoomElements = data.intake.state.value
        .withLast(lastBatteries.state.value)
        .withOwn(shown.value, publisher.own.value, publisher.posted.value)
        .withPictures(tiles.friends.pictures.value, (shown.value as? IdentityState.Ready)?.account)

    val media = Media(
        env, base.wrappedMediaHttp, base.origin, base.mediaService, base.session, identity, rooms.synced, rooms, publisher, stores.outbox,
        serverClock, base.random, data.intake.stored, base.test.wrapExchangePhotos(data.feed.view.map { it.exchangePhotos }),
        { data.feed.view.value.exchangePhotos }, data.feed::peeled, stores.dir, platform.mediaDir,
        trimmer, thumbnails, photos,
        reconnect = base.reconnect,
    )

    val exchangeEnds = ExchangeEnds(env, identity, rooms, data.feed, media, stores.outbox.state, serverClock)

    val exchangeTimer = ExchangeTimer(
        env, identity, rooms, data.feed, media, exchangeEnds, stores.outbox.state, stores.sync, base.random, serverClock, base.reconnect,
        base.test.exchangeLifeOnceSeen,
    )

    val posts = PostArrivals(
        env,
        media.state.map { it.items },
        shown.map { (it as? IdentityState.Ready)?.account },
        data.feed.syncedAt,
        stores.sync,
        serverClock,
    )

    val publicSources = OwnPublicSources(
        env, base.publicHttp, platform.version, base.test.weatherUrls, base.test.refresh, integrationKeys, base.test.publicSourceRandom, serverClock,
        accounts = shown.map { (it as? IdentityState.Ready)?.shown },
        account = { (shown.value as? IdentityState.Ready)?.shown },
        present = data.delivery.present,
        privacy = data.privacy,
        wanted = publisher.wanted,
        own = publisher.own,
        publish = publisher::submitPublic,
        held = publisher::observedPublic,
        reconnect = base.reconnect,
    )

    val refreshedValues = RefreshedValues(env.log, serverClock)

    private val refreshWorld: StateFlow<RefreshWorld> = env.derived(shown, rooms.state, data.cards.state, elements) {
        refreshWorldOf(shown.value, rooms.state.value, data.cards.state.value, elements.value)
    }

    val refreshScheduler = RefreshScheduler(
        env, serverClock, integrationKeys, refreshView.state, refreshWorld, data.privacy, publicSources.refreshFetchers,
        publisher, FlightTables.Bundled, RefreshMemory(stores.sync), base.reconnect, base.test.publicSourceRandom,
    )
}

private fun refreshWorldOf(id: IdentityState, roomsState: RoomsState, cardsState: Map<RoomId, Map<AccountId, MemberCard>>, delivered: RoomElements) =
    RefreshWorld(
        me = (id as? IdentityState.Ready)?.account,
        members = roomsState.rooms.mapValues { (_, entry) -> entry.policy?.members?.map { AccountId(it.account) }?.toSet().orEmpty() },
        cards = cardsState,
        elements = delivered,
    )

private fun RoomElements.withOwn(id: IdentityState, own: Map<RoomId, Map<ElementId, Element>>, posted: Map<String, Pair<Element, Set<RoomId>>>): RoomElements {
    val ready = id as? IdentityState.Ready ?: return this
    val observed = posted.values.groupBy { it.first.id }.mapValues { (_, copies) -> copies.maxOf { checkNotNull(it.first.observed_at) } }
    val merged = mapValues { (_, accounts) ->
        val devices = accounts[ready.account] ?: return@mapValues accounts
        accounts + (
            ready.account to devices.mapValues { (_, elements) ->
                elements.filterValues { element ->
                    val local = observed[element.id]
                    local == null || element.observed_at?.let { it > local } == true
                }
            }
            )
    }.toMutableMap()
    for ((room, byElement) in own) {
        val accounts = merged[room].orEmpty()
        val devices = accounts[ready.account].orEmpty()
        merged[room] = accounts + (ready.account to (devices + (ready.device to (devices[ready.device].orEmpty() + byElement))))
    }
    return merged
}
