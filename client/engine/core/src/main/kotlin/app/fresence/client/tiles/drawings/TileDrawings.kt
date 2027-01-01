package app.fresence.client.tiles.drawings

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.packedArt
import app.fresence.model.HeldDrawing
import app.fresence.model.RoomId
import app.fresence.model.shownDrawing
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.protocol.TILE_FORMAT
import fresence.content.v1.Content
import fresence.content.v1.TileDrawing
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val LEAST_GAP = 1.seconds
private val GAP_SPREAD = 4.seconds
internal val LONGEST_SLEEP = 10.minutes

internal fun drawingGap(random: Random): Duration = LEAST_GAP + random.nextLong(GAP_SPREAD.inWholeMilliseconds).milliseconds

/** What a program drew for friends at all its sizes: by room for a tile friends act on, under no room for any other. */
internal data class DrawnTile(val lines: Map<RoomId?, Timeline>)

internal interface DrawingOffers {
    fun offer(tile: String, drawn: DrawnTile)

    fun drop(tile: String)
}

/** How far this device has read the account group's log and the room's. */
internal data class ReadPlace(val account: Long, val room: Long)

/** `held` is by tile, of all devices the account has or had, queued writes of this one counted. */
internal class DrawingRoom(
    val held: Map<String, List<HeldDrawing>>,
    val shown: Set<String>,
    val draws: (tile: String) -> Boolean,
    val hideOf: (tile: String) -> TileHide?,
)

internal interface DrawingRooms {
    val changes: Flow<Unit>

    /** Null until the account is read. */
    fun device(): ByteString?

    fun rooms(): Map<RoomId, DrawingRoom>

    suspend fun place(room: RoomId): ReadPlace?

    suspend fun write(room: RoomId, content: Content)
}

// Puts the drawings this device made into the rooms that show their tiles, and the withdrawals of tiles hidden from them,
// drawn here or not. Each device of the account does, so a write waits a random while and is judged again: the first one
// written keeps the others quiet.
internal class TileDrawings(
    private val env: CoreEnv,
    private val rooms: DrawingRooms,
    private val now: () -> Instant,
    private val random: Random = Random.Default,
    private val gap: () -> Duration = { drawingGap(random) },
) : DrawingOffers {
    private data class Key(val room: RoomId, val tile: String)

    private val offered = MutableStateFlow<Map<String, DrawnTile>>(emptyMap())
    private val waiting = MutableStateFlow<Set<Key>>(emptySet())
    private val again = MutableStateFlow(0)

    override fun offer(tile: String, drawn: DrawnTile) = offered.update { it + (tile to drawn) }

    override fun drop(tile: String) = offered.update { it - tile }

    suspend fun run(): Unit = coroutineScope {
        var timer: Job? = null
        merge(rooms.changes, offered.map { }, again.map { }).conflate().collect {
            timer?.cancel()
            val all = rooms.rooms()
            for ((id, room) in all) {
                val place = rooms.place(id) ?: continue
                for (tile in room.held.keys + offered.value.keys) {
                    val key = Key(id, tile)
                    if (dueIn(room, key, place) == null || key in waiting.getAndUpdate { it + key }) continue
                    launch { settle(key) }
                }
            }
            val end = all.values.flatMap { it.held.values }.mapNotNull { shownDrawing(it, now())?.drawing?.valid_until?.toInstant() }
                .filter { it > now() }.minOrNull() ?: return@collect
            timer = launch {
                delay(minOf(end - now(), LONGEST_SLEEP))
                again.update { it + 1 }
            }
        }
    }

    private suspend fun settle(key: Key) {
        val judged = catchNonCancel({ e ->
            env.log.warn("tile_drawing_failed", "tile" to key.tile, "room_id" to key.room.bytes.hex(), cause = e)
            false
        }) {
            // The place is read before the wait and the drawing after it, so all the log says up to there is in the drawing.
            val place = rooms.place(key.room)
            delay(gap())
            val content = place?.let { rooms.rooms()[key.room]?.let { room -> dueIn(room, key, it) } }
            if (content != null) rooms.write(key.room, content)
            true
        }
        waiting.update { it - key }
        if (judged) again.update { it + 1 }
    }

    private fun dueIn(room: DrawingRoom, key: Key, place: ReadPlace): Content? {
        val device = rooms.device()?.takeIf { room.draws(key.tile) } ?: return null
        val held = room.held[key.tile].orEmpty()
        val seen = TileInRoom(device, held, now())
        val hide = room.hideOf(key.tile)
        if (hide != null) {
            if (held.none { it.drawing != null }) return null
            return seen.withdrawalDue(key.tile, hide, place.account)?.let { Content(tile_withdrawal = it) }
        }
        if (key.tile !in room.shown) return null
        val next = nextDrawing(key, place) ?: return null
        return seen.renewalDue(next)?.let { Content(tile_renewal = it) } ?: seen.drawingDue(next)?.let { Content(tile_drawing = it) }
    }

    private fun nextDrawing(key: Key, place: ReadPlace): TileDrawing? {
        val drawn = offered.value[key.tile] ?: return null
        val ofRoom = drawn.lines[key.room]
        val line = ofRoom ?: drawn.lines[null] ?: return null
        return TileDrawing(
            tile = key.tile,
            seq = place.account,
            upto = if (ofRoom == null) 0 else place.room,
            format = TILE_FORMAT,
            rev = random.nextLong(),
            starts = line.starts.map { it.toWire() },
            valid_until = line.until.toWire(),
            art = packedArt(line.art, line.starts.size) ?: return null,
        )
    }
}
