package app.fresence.client.tiles

import app.fresence.client.delivery.HeldTile
import app.fresence.client.delivery.TileFolder
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AccountId
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.scene.FriendTile
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.TileReplay
import app.fresence.model.tiles.roundAfter
import app.fresence.model.tiles.waitingTouches
import app.fresence.protocol.TILE_SHARED_DATA_MAX_BYTES
import app.fresence.protocol.TILE_SHARED_MAX_BYTES
import com.squareup.wire.ProtoAdapter
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import fresence.content.v1.Tombstone
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Grows when `on` of a view could behave differently. */
internal const val TILE_RUNTIME = 1

private val FOLD_AGAIN = 1.minutes

/**
 * A tile with an act friends may tap leaves the device as a view and a state per room. A look never does: its data is of
 * one card, and only its drawings are kept from rooms with other rows, another label or color.
 */
internal fun TileDeclaration.isShared(): Boolean = lookOf == null && !holdsRequest && acts.values.any { it.friends }

/** The rooms get the data of the tile and its taps are touches; with share() they get what that returns and no more. */
internal fun TileDeclaration.sendsData(): Boolean = isShared() && !shares

internal fun dataFits(data: JsonObject): Boolean = ProtoAdapter.STRUCT_MAP.encodedSize(data.toStruct()) <= TILE_SHARED_DATA_MAX_BYTES

internal fun sharedFits(shared: JsonObject): Boolean = ProtoAdapter.STRUCT_MAP.encodedSize(shared.toStruct()) <= TILE_SHARED_MAX_BYTES

/** What share() gives for a room from the records held at the time of the call; null when it gives nothing to send. */
internal fun interface RoomShare {
    suspend fun of(room: RoomId): JsonObject?
}

/** What this device draws a shared tile from; nothing of its source part. */
internal data class SharedProgram(
    val code: String,
    val knobs: JsonObject,
    val data: JsonObject?,
    val living: Boolean? = null,
    val tone: String = "",
    val zoneMinutes: Int,
    val share: RoomShare? = null,
)

/** The touch a tap made, for an undo. */
class TileTapped(val room: RoomId, val n: Long)

/** The rooms of the account as its tiles see them. */
internal interface TileRooms {
    /** Something a room holds, or which rooms there are, may have changed. */
    val changes: Flow<Unit>

    /** Each room of the account with the tiles its card shows there; a hidden room shows none. */
    fun shown(): Map<RoomId, Set<String>>

    /** The tiles the account has, on a card or not. */
    fun kept(): Set<String>

    /** The tiles this device may write to rooms; one just added waits for the data from before its Add. */
    fun draws(): (tile: String) -> Boolean = { true }

    /** Nothing new may leave the device: the account is not read yet, or incognito is on. */
    fun silent(): Boolean

    /** The tiles this account has a view of in the room, queued writes counted. */
    fun published(room: RoomId): Set<String>

    fun held(room: RoomId, tile: String, unwritten: TileTouches? = null, owner: AccountId? = null): HeldTile?

    /** What the devices of `owner` hold of the drawings in the room, by tile. */
    fun drawings(room: RoomId, owner: AccountId): Map<String, List<HeldDrawing>> = emptyMap()

    /** The tiles the cards of other members name, each with the devices a card names for it. */
    fun cardTiles(): Map<FriendTile, Set<ByteString>> = emptyMap()

    /** Keys of the touches lists the room holds, queued writes counted. */
    fun touchesKeys(room: RoomId): Set<String>

    /** This account; null until it is read. */
    fun account(): AccountId?

    /** The names the room shows, by `who` of a tile of `owner`; null is this account. */
    fun people(room: RoomId, owner: AccountId? = null): Map<String, String>

    /** Reads the room to its head; null when that is not possible now. */
    suspend fun head(room: RoomId): LogHead?

    /** A user edit: it goes out whenever it can. */
    suspend fun write(room: RoomId, content: Content)

    /** Content made from what the device holds: dropped when another device of the account wrote the object first. */
    suspend fun restate(room: RoomId, content: Content)

    /** Whether a write of the tile's view or state has not left yet. */
    fun unsent(room: RoomId, tile: String): Boolean
}

/** By the id an act gets as `who`, which is empty for the owner of the tile. */
internal fun namesByWho(members: List<AccountId>, owner: AccountId?, nameOf: (AccountId) -> String?): Map<String, String> =
    members.mapNotNull { member -> nameOf(member)?.let { (if (member == owner) "" else member.bytes.hex()) to it } }.toMap()

/** What one room knows of a tile that a drawing of it shows. */
internal data class RoomTile(val state: TileState? = null, val people: Map<String, String> = emptyMap(), val shared: JsonObject? = null)

/** What the runtime tells of the tiles it draws and learns of their rooms. */
internal interface TileSharing {
    fun offer(tile: String, program: SharedProgram?)

    fun drop(tile: String)

    /** The state of the tile in every room that shows it, with the touches that wait there. */
    fun states(tile: String): Flow<Map<RoomId, RoomTile>>
}

// The shared tiles of this account: publishes the view and the state of those this device draws, writes the owner's taps
// as touches and folds the waiting ones. All it knows of a room's state it reads from the room.
internal class SharedTiles(
    private val env: CoreEnv,
    private val rooms: TileRooms,
    private val now: () -> Instant,
    private val online: Flow<*>,
    private val remembered: suspend (tile: String) -> TileState?,
    private val keep: suspend (RoomId, HeldTile) -> Boolean = { _, _ -> true },
    private val replayOf: (tile: String, code: String) -> TileReplay,
) : TileSharing {
    private data class Key(val room: RoomId, val tile: String)

    private data class Said(val view: TileView, val data: Map<String, *>?, val shared: Map<String, *>?, val zoneMinutes: Int)

    // A tile this device draws; null when it is closed to friends.
    private val offered = MutableStateFlow<Map<String, SharedProgram?>>(emptyMap())
    private val queue = TouchQueue<Key>(env.clock::monotonic, rooms) { key, touches ->
        attempt(key.room, key.tile) { rooms.write(key.room, Content(tile_touches = touches)) }
    }

    // The touches of a room a fold was asked for and that still wait.
    private val asked = MutableStateFlow<Map<RoomId, Set<Pair<String, Long>>>>(emptyMap())

    private val engines = MutableStateFlow<Map<String, Pair<String, TileReplay>>>(emptyMap())

    // What this device last published from its own program, so that it writes over another device only with news of its own.
    private val said = mutableMapOf<Key, Said>()

    // What the last pass saw. Only a tile seen leaving is taken back: a room may be read before the account that placed it.
    private var keptBefore = emptySet<String>()
    private var shownBefore = emptyMap<RoomId, Set<String>>()

    private val folder = TileFolder(
        monotonic = env.clock::monotonic,
        readHead = rooms::head,
        own = { room -> rooms.published(room).filter(rooms.draws()).mapNotNull { rooms.held(room, it) } },
        replay = ::replay,
        write = rooms::restate,
        keep = keep,
        seal = ::sealed,
    )

    private val changed: Flow<Unit> = merge(rooms.changes, offered.map { }, queue.changes).onStart { emit(Unit) }

    override fun offer(tile: String, program: SharedProgram?) = offered.update { it + (tile to program) }

    override fun drop(tile: String) = offered.update { it - tile }

    /** The state of the tile in every room that shows it, with the touches that wait there. */
    override fun states(tile: String): Flow<Map<RoomId, RoomTile>> = changed.conflate()
        .map {
            rooms.shown().filterValues { tile in it }.keys.associateWith { room -> RoomTile(stateIn(room, tile) ?: TileState(), rooms.people(room)) }
        }
        .distinctUntilChanged()

    /** Outside a room the owner sees the state acted on last. */
    val newest: Flow<Map<String, TileState>> = changed.conflate()
        .map {
            rooms.shown().keys.flatMap { room -> rooms.published(room).mapNotNull { tile -> stateIn(room, tile)?.let { tile to it } } }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, states) -> states.maxBy { it.actedAt() } }
        }
        .distinctUntilChanged()

    /** Whether a tap on the tile is a touch; otherwise the account keeps its state. */
    fun holds(tile: String): Boolean = offered.value[tile]?.share == null && rooms.shown().let { shown ->
        shown.keys.any { tile in rooms.published(it) } || offered.value[tile] != null && shown.values.any { tile in it }
    }

    /** Null when the room has no state of the tile yet, takes no more touches, or nothing may leave the device. */
    suspend fun act(tile: String, act: String, value: JsonPrimitive?, room: RoomId? = null): TileResult<TileTurn>? {
        if (rooms.silent()) return null
        val key = Key(room ?: newestRoom(tile) ?: return null, tile)
        val number = value?.takeUnless { it.isString }?.doubleOrNull
        val text = value?.takeIf { number == null }?.content
        while (true) {
            val before = queue[key]
            val held = rooms.held(key.room, tile, before) ?: return null
            val shown = held.shownBy() ?: return null
            val next = held.touched(act, now(), number, text) ?: return null
            if (!queue.replace(key, before, next)) continue
            val after = rooms.held(key.room, tile, next)?.shownBy() ?: shown
            return TileResult.Ok(TileTurn(shown, after, TileTapped(key.room, next.touches.last().n)))
        }
    }

    /** Takes back this touch and those after it, unless a state already covers them. */
    fun undo(tile: String, tapped: TileTapped) {
        val key = Key(tapped.room, tile)
        queue.update(key) { unwritten -> rooms.held(key.room, tile, unwritten)?.withdrawnFrom(tapped.n) }
    }

    suspend fun run(): Unit = coroutineScope {
        launch { queue.run() }
        launch {
            var since: Any? = null
            combine(changed, online) { _, at -> at }.conflate().collect { at ->
                if (at != since) asked.value = emptyMap()
                since = at
                pass()
                releaseEngines()
            }
        }
        // A fold the once-a-minute limit refused is asked for again.
        val retries = this
        launch {
            asked.collectLatest { rooms ->
                delay(FOLD_AGAIN)
                retries.launch { rooms.keys.forEach { fold(it) } }
            }
        }
    }

    /** Writes the taps still waiting for their turn. */
    suspend fun flush() = queue.flush()

    private suspend fun pass() {
        if (rooms.silent()) return
        val shown = rooms.shown()
        val kept = rooms.kept()
        val draws = rooms.draws()
        val withdrawn = keptBefore - kept + offered.value.filterValues { it == null }.keys
        for ((room, tiles) in shown) {
            for (tile in (rooms.published(room) intersect withdrawn).filter(draws)) attempt(room, tile) { withdraw(room, tile) }
            for (tile in (shownBefore[room].orEmpty() - tiles - withdrawn).filter(draws)) attempt(room, tile) { withholdData(room, tile) }
            for (tile in tiles.filter(draws)) {
                val program = offered.value[tile] ?: continue
                attempt(room, tile) { publish(room, tile, program) }
            }
            val waiting = rooms.published(room).filter(draws).flatMapTo(HashSet()) { tile -> waitingIn(room, tile).map { tile to it } }
            if (waiting.isEmpty()) {
                asked.update { it - room }
            } else if (asked.value[room] != waiting) {
                asked.update { it + (room to waiting) }
                fold(room)
            }
        }
        // A tile seen leaving while this device may not write it is taken back once it may.
        keptBefore = kept + keptBefore.filterNot(draws)
        shownBefore = shown.mapValues { (room, tiles) -> tiles + shownBefore[room].orEmpty().filterNot(draws) }
    }

    private fun waitingIn(room: RoomId, tile: String): List<Long> {
        val held = rooms.held(room, tile) ?: return emptyList()
        val snapshot = held.snapshot ?: return emptyList()
        return waitingTouches(snapshot, held.touches).run.map { it.touch.n }
    }

    private suspend fun fold(room: RoomId) {
        if (!rooms.silent()) attempt(room, "") { folder.fold(room) }
    }

    private suspend fun publish(room: RoomId, tile: String, program: SharedProgram) {
        val knobs = program.knobs.sortedByKey()
        val view = TileView(
            tile = tile,
            code = program.code,
            knobs = knobs.toStruct(),
            rev = revOf(program.code, knobs),
            runtime = TILE_RUNTIME,
            tone = program.tone,
            living = program.living,
        )
        val data = program.data?.toStruct()
        val key = Key(room, tile)
        var held = readToWrite(room, tile) ?: return
        if (program.share != null) held = friendsFolded(room, held) ?: return
        val shared = program.share?.let { it.of(room)?.toStruct() ?: return }
        val mine = Said(view, data, shared, program.zoneMinutes)
        val news = said[key] != mine
        val old = held.view
        if (old == null || news && old != view) {
            if (old != null && (old.rev != view.rev || old.runtime != view.runtime)) fold(room, held)
            rooms.restate(room, Content(tile_view = view))
            held = rooms.held(room, tile) ?: return
        }
        stateDue(held, mine, news)?.let { rooms.restate(room, Content(tile_snapshot = it)) }
        if (!rooms.unsent(room, tile)) said[key] = mine
    }

    // A state made from a room this device has not read would outrank the one there.
    private suspend fun readToWrite(room: RoomId, tile: String): HeldTile? {
        val held = rooms.held(room, tile) ?: return null
        if (held.view != null && held.snapshot != null) return held
        rooms.head(room) ?: return null
        return rooms.held(room, tile)
    }

    /** The state the room should hold beside `view`; null when the one there will do. */
    private suspend fun stateDue(held: HeldTile, mine: Said, news: Boolean): TileSnapshot? {
        val (view, data, shared, zone) = mine
        val snapshot = held.snapshot
        return when {
            snapshot == null -> {
                val own = remembered(view.tile)
                TileSnapshot(
                    tile = view.tile,
                    rev = view.rev,
                    round = roundAfter(null, now()),
                    state = own?.keys,
                    data_ = data,
                    shared = shared,
                    zone_minutes = zone,
                    acted_at = own?.acted_at,
                )
            }
            held.view?.rev != view.rev -> null
            snapshot.rev != view.rev || news && (snapshot.data_ != data || snapshot.shared != shared || snapshot.zone_minutes != zone) ->
                snapshot.copy(rev = view.rev, data_ = data, shared = shared, zone_minutes = zone)
            else -> null
        }
    }

    // The touches made on the old view are run by it.
    private suspend fun fold(room: RoomId, held: HeldTile): Boolean {
        val head = rooms.head(room) ?: return false
        val read = rooms.held(room, held.tile) ?: return false
        if (!keep(room, read)) return false
        val folded = read.folded(head, replay(read)) ?: return false
        val next = sealed(room, read, folded) ?: return false
        rooms.restate(room, Content(tile_snapshot = next))
        return true
    }

    // At a friend an act is in `shared` or waits as a touch, so one write carries the new `shared` and marks the touch.
    private suspend fun sealed(room: RoomId, held: HeldTile, folded: TileSnapshot): TileSnapshot? {
        val share = offered.value[held.tile]?.share ?: return folded.takeIf { it.shared == null }
        if (waitingTouches(folded, held.touches).run.any { it.author != held.owner.bytes }) return null
        return folded.copy(shared = share.of(room)?.toStruct() ?: return null)
    }

    /** [held] with no touch of a friend waiting; null while one cannot be folded. */
    private suspend fun friendsFolded(room: RoomId, held: HeldTile): HeldTile? {
        val state = held.snapshot ?: return held
        if (waitingTouches(state, held.touches).run.none { it.author != held.owner.bytes }) return held
        return if (fold(room, held)) rooms.held(room, held.tile) else null
    }

    private suspend fun withdraw(room: RoomId, tile: String) {
        rooms.write(room, Content(tombstone = Tombstone(removed = Content(tile_snapshot = TileSnapshot(tile = tile)))))
        rooms.write(room, Content(tombstone = Tombstone(removed = Content(tile_view = TileView(tile = tile)))))
        said -= Key(room, tile)
    }

    // A pet off the card keeps its life; what the owner's sources gave leaves the room.
    private suspend fun withholdData(room: RoomId, tile: String) {
        said -= Key(room, tile)
        val snapshot = rooms.held(room, tile)?.snapshot ?: return
        if (snapshot.data_ != null || snapshot.shared != null) {
            rooms.write(room, Content(tile_snapshot = snapshot.copy(data_ = null, shared = null)))
        }
    }

    private suspend fun attempt(room: RoomId, tile: String, block: suspend () -> Unit) {
        catchNonCancel({ e -> env.log.warn("tile_share_failed", "tile" to tile, "room_id" to room.bytes.hex(), cause = e) }) { block() }
    }

    private fun replay(held: HeldTile): TileReplay {
        val code = held.view?.code.orEmpty()
        var replaced: TileReplay? = null
        val next = engines.updateAndGet { all ->
            val current = all[held.tile]
            replaced = current?.takeIf { it.first != code }?.second
            if (current?.first == code) all else all + (held.tile to (code to replayOf(held.tile, code)))
        }
        replaced?.release()
        return next.getValue(held.tile).second
    }

    // An engine lives while the account has the tile and a room holds this account's view of its code.
    private fun releaseEngines() {
        if (engines.value.isEmpty()) return
        val kept = rooms.kept()
        val views = rooms.shown().keys.flatMap { room -> rooms.published(room).mapNotNull { rooms.held(room, it) } }
            .mapTo(HashSet()) { it.tile to it.view?.code.orEmpty() }
        val gone = engines.value.filter { (tile, engine) -> tile !in kept || tile to engine.first !in views }
        engines.update { all -> all.filterNot { (tile, engine) -> gone[tile] === engine } }
        gone.values.forEach { it.second.release() }
    }

    private fun TileReplay.release() {
        (this as? AutoCloseable)?.close()
    }

    private suspend fun HeldTile.shownBy(): TileState? = shown(replay(this))

    private suspend fun stateIn(room: RoomId, tile: String): TileState? = rooms.held(room, tile, queue[Key(room, tile)])?.shownBy()

    private suspend fun newestRoom(tile: String): RoomId? = rooms.shown()
        .filter { (room, tiles) -> tile in tiles && tile in rooms.published(room) }.keys
        .mapNotNull { room -> stateIn(room, tile)?.let { room to it.actedAt() } }
        .maxByOrNull { it.second }?.first

    private fun TileState.actedAt(): Long = acted_at?.toEpochMilli() ?: 0L
}

private fun revOf(code: String, knobs: JsonObject): Long = hashOf("${code.length}:$code$knobs")

/** Names the state a scene was rendered from; the owner and a viewer compute it alike. */
internal fun TileState.stateHash(): Long = hashOf("${acted_at?.toEpochMilli() ?: 0L}:${keys.toJson().sortedByKey()}")

private fun hashOf(text: String): Long = Buffer().write(text.encodeUtf8().sha256()).readLong()
