package app.fresence.client.tiles

import app.fresence.client.delivery.publish.DeviceReadings
import app.fresence.client.delivery.publish.Publisher
import app.fresence.client.identity.AccountData
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.PrivacyFlow
import app.fresence.client.refresh.RefreshHost
import app.fresence.client.refresh.RefreshSight
import app.fresence.client.rpc.BoundedText
import app.fresence.client.rpc.BoundedTextFailure
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.derived
import app.fresence.client.runtime.launchOwned
import app.fresence.client.tiles.drawings.DrawingRooms
import app.fresence.client.tiles.drawings.TileDrawings
import app.fresence.client.tiles.records.TileRecordBook
import app.fresence.model.RoomId
import app.fresence.model.storedTile
import app.fresence.model.tileIds
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.TileJournal
import app.fresence.model.toWire
import fresence.content.v1.ElementRef
import fresence.content.v1.TileRecord
import fresence.content.v1.TileZone
import fresence.local.v1.Config
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString
import okio.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val FLUSH_WAIT = 2.seconds

// The custom tiles of the account on this device: the programs of its cards drawn into scenes, and the taps on them.
internal class OwnTiles(
    private val env: CoreEnv,
    shown: StateFlow<IdentityState>,
    config: StateFlow<Config>,
    privacy: PrivacyFlow,
    present: StateFlow<Boolean>,
    sight: StateFlow<RefreshSight>,
    serverClock: ServerClock,
    publisher: Publisher,
    accountData: AccountData,
    private val reads: MutableStateFlow<Set<String>>,
    shell: TileShell?,
    private val addresses: BoundedText,
    editConfig: suspend ((Config) -> Config) -> Unit,
    rooms: TileRooms,
    drawingRooms: DrawingRooms,
    drawingGap: () -> Duration,
    delivered: StateFlow<RoomElements>,
    online: Flow<*>,
    private val deviceReadings: DeviceReadings,
    private val journal: TileJournal,
    inputStore: TileInputStore,
    records: TileRecordBook,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])

    private val friendAdds = FriendAdds(records, serverClock::now, env.zone, { rooms.people(it) })

    private val shared =
        SharedTiles(env, rooms, serverClock::now, online, { memory.states.first()[it] }, friendAdds::keep) { tile, code ->
            TileEngine(tile, code, atOwner = true)
        }

    private val drawings = TileDrawings(env, drawingRooms, serverClock::now, gap = drawingGap)

    private val attention = env.derived(present, privacy) {
        when {
            privacy.value.incognito -> TileAttention.INCOGNITO
            present.value -> TileAttention.PRESENT
            else -> TileAttention.AWAY
        }
    }

    private val atHand = env.derived(attention, sight) {
        attention.value == TileAttention.PRESENT && sight.value.host == RefreshHost.Foreground
    }

    val friends = FriendTiles(env, rooms, delivered, atHand, serverClock::now, { tile, code -> TileEngine(tile, code) })

    private val content = env.derived(shown) { (shown.value as? IdentityState.Ready)?.content }

    private val memory = TileMemory(
        env,
        content,
        atHand,
        serverClock::now,
        { tile, state -> accountData.edit { it.copy(tile_states = it.tile_states + (tile to state)) } },
    )

    private val asks = TileAsks(
        { content.value?.storedTile(it)?.program()?.code },
        { memory.states.first()[it] },
        journal,
        serverClock::now,
        env.zone,
        dayStarts = { content.value?.tile_setups?.get(it)?.day_starts ?: 0 },
        tapAdds = { content.value?.tile_setups?.get(it)?.tap_adds },
        settings = { content.value?.tile_setups?.get(it)?.settings.orEmpty() },
        knobs = { content.value?.storedTile(it)?.program()?.knobs.toJson() },
    )

    init {
        env.launchOwned(jobs) { followOwnerZone(shown, serverClock::now, accountData) }
    }

    /** The journal of [tile] as its program declares it; null without a program that can be read here. */
    fun journalSpec(tile: String, records: Flow<List<TileRecord>>): Flow<JournalSpec?> {
        val placed = content.map { it?.storedTile(tile)?.program()?.code to it?.tile_setups?.get(tile) }.distinctUntilChanged()
        return combine(placed, records) { (_, setup), held ->
            val declared = asks.declaration(tile) ?: return@combine null
            declared.journalSpec(setup?.tap_adds, held)?.copy(setup = declared.journalSetup(setup?.tap_adds, setup?.day_starts ?: 0))
        }
    }

    // Written only as the owner comes to this device: on a change of the object, two devices left on would overwrite each
    // other without end.
    private suspend fun followOwnerZone(shown: StateFlow<IdentityState>, now: () -> Instant, account: AccountData) =
        combine(attention, content) { at, held -> at == TileAttention.PRESENT && !held?.tileIds.isNullOrEmpty() }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                val device = (shown.value as? IdentityState.Ready)?.device?.bytes ?: return@collect
                env.launchOwned(jobs) {
                    catchNonCancel({ e -> env.log.warn("tile_zone_not_saved", cause = e) }) {
                        val zone = env.zone().id
                        account.edit { held ->
                            if (held.tile_zone?.device == device && held.tile_zone?.zone == zone) {
                                held
                            } else {
                                held.copy(tile_zone = TileZone(zone = zone, device = device, used_at = now().toWire()))
                            }
                        }
                    }
                }
            }

    private suspend fun fetched(url: String, taken: Boolean): String = try {
        withContext(env.dispatchers.io) { addresses.fetch(url, taken) }
    } catch (e: BoundedTextFailure) {
        throw TileSourceFailure(e.message)
    }

    private suspend fun asked(address: TileAddress, taken: Boolean): String = try {
        withContext(env.dispatchers.io) { addresses.fetchOfHost(address.url, address.headers, taken) }
    } catch (e: BoundedTextFailure) {
        throw TileSourceFailure(e.message, e.status)
    } catch (e: IOException) {
        throw TileSourceFailure(e.message ?: "no answer")
    }

    private val runtime = TileRuntime(
        env,
        merge(shown.map { }, config.map { }).map { ownTiles(shown.value, config.value) }.distinctUntilChanged(),
        memory.states,
        publisher.readings,
        attention,
        shell,
        ::fetched,
        ::asked,
        publisher::submitScenes,
        sharing = shared,
        elsewhere = deviceReadings.ofOthers,
        looks = { accountReadings(shown, publisher.readings, delivered).lookInputs(it, serverClock::now) },
        serverNow = serverClock::now,
        forRooms = drawings,
        records = journal::records,
        inputStore = inputStore,
    )

    val status: StateFlow<Map<String, TileStatus>> get() = runtime.status

    val awaitedHosts get() = runtime.awaitedHosts

    private val awaitedDrawings = merge(rooms.changes, delivered.map { }).map {
        val me = shown.value as? IdentityState.Ready
        if (me == null || rooms.silent()) return@map emptyMap()
        val drawn = delivered.value.values.flatMap { it[me.account].orEmpty().entries }.flatMapTo(HashSet()) { (device, held) ->
            held.values.filter { it.scene != null }.map { ElementRef(element = it.id, device = device.bytes) }
        }
        me.content.awaitedDrawings(me.device.bytes, rooms.shown(), drawn)
    }.distinctUntilChanged()

    val bench = TileBench(
        env,
        content,
        { config.value.approvedLines(it) },
        { (shown.value as? IdentityState.Ready)?.device?.bytes },
        { accountData.edit(it) },
        shell = shell,
        newOnly = TileApi::open,
    )

    val cards by lazy { OwnCards(env, content, bench.cards, { accountData.edit(it) }) }

    val custom: CustomTileFacade by lazy {
        CustomTileFacade(
            env,
            content,
            config,
            { (shown.value as? IdentityState.Ready)?.device?.bytes },
            { (shown.value as? IdentityState.Ready)?.activeDevices().orEmpty() },
            hasShell = shell != null,
            bench,
            status,
            awaitedDrawings,
            combine(runtime.data, memory.states, shared.newest, runtime.inputsOfAllDevices, runtime.appReads) { drawn, kept, inRooms, readings, reads ->
                LiveTiles(drawn.mapValues { it.value.data }, kept + inRooms, drawn.mapValues { it.value.inputs }, readings, reads)
            },
            runtime::readingsFor,
            { tile, name, value, room -> tap(tile, name, value, room) },
            ::undo,
            ::takeBack,
            friends,
            { accountData.edit(it) },
            editConfig,
            cards = cards,
            ownCanvases = runtime.canvases,
            asks = asks,
            awaitedHosts = awaitedHosts,
        )
    }

    fun start() {
        env.launchOwned(jobs) { memory.warm() }
        env.launchOwned(jobs) { memory.run() }
        env.launchOwned(jobs) { shared.run() }
        env.launchOwned(jobs) { drawings.run() }
        env.launchOwned(jobs) { friends.run() }
        env.launchOwned(jobs) { runtime.reads.collect { reads.value = it } }
        env.launchOwned(jobs) { runtime.run() }
        env.launchOwned(jobs) { deviceReadings.run() }
    }

    /** `room` is where the tap was made; without one a shared tile takes the room acted on last. */
    suspend fun act(tile: String, name: String, value: JsonPrimitive? = null, room: RoomId? = null): TileResult<TileTurn>? = when {
        shared.holds(tile) -> shared.act(tile, name, value, room)
        else -> memory.act(tile, name, value)
    }

    private suspend fun tap(tile: String, name: String, value: JsonPrimitive?, room: RoomId?): OwnAct? =
        (if (shared.holds(tile)) null else asks.tap(tile, name, value))
            ?: (act(tile, name, value, room) as? TileResult.Ok)?.let { OwnAct.Turned(it.value) }

    private fun takeBack(tile: String, records: List<ByteString>) {
        env.launchOwned(jobs) {
            records.forEach { record ->
                catchNonCancel({ e -> env.log.warn("tile_record_not_taken_back", "tile" to tile, cause = e) }) {
                    journal.delete(tile, record, env.zone())?.let { env.log.warn("tile_record_not_taken_back", "tile" to tile, "reason" to it.name) }
                }
            }
        }
    }

    fun undo(tile: String, turn: TileTurn) {
        val tapped = turn.touch
        if (tapped == null) memory.undo(tile, turn) else shared.undo(tile, tapped)
    }

    suspend fun close() {
        jobs.cancel()
        withTimeoutOrNull(FLUSH_WAIT) {
            jobs.join()
            memory.flush()
            shared.flush()
            friends.flush()
        }
    }
}
