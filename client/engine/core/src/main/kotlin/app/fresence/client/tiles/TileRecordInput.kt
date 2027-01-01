package app.fresence.client.tiles

import app.fresence.client.delivery.HeldTile
import app.fresence.client.tiles.records.FriendAdd
import app.fresence.client.tiles.records.RecordRefusal
import app.fresence.client.tiles.records.TileRecordBook
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.foldedRecordId
import app.fresence.model.tiles.JournalSetup
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.journalSpecOf
import app.fresence.model.tiles.waitingTouches
import app.fresence.model.toInstant
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okio.ByteString
import kotlin.time.Instant

private const val LAST_MINUTE = 24 * 60 - 1

/** Writes a record for each `add` of a friend that waits in a room, before a state marks its touch folded. */
internal class FriendAdds(
    private val book: TileRecordBook,
    private val now: () -> Instant,
    private val zone: () -> TimeZone,
    private val people: (RoomId) -> Map<String, String>,
    private val newApi: () -> Boolean = TileApi::open,
) {
    /** False while a record cannot be made or kept: the touches have to wait. */
    suspend fun keep(room: RoomId, held: HeldTile): Boolean {
        val snapshot = held.snapshot ?: return true
        val view = held.view?.takeIf { it.rev == snapshot.rev } ?: return true
        val friends = waitingTouches(snapshot, held.touches).run.filter { it.author != held.owner.bytes }
        if (friends.isEmpty()) return true
        return TileEngine(held.tile, view.code, newApi = newApi()).use { engine ->
            val declared = (engine.describe(now().toEpochMilliseconds()) as? TileResult.Ok)?.value ?: return@use false
            if (!declared.shares) return@use true
            val adds = AddsOfFriends(engine, declared, snapshot, people(room))
            friends.all { added -> keep(room, held.tile, adds, added) }
        }
    }

    private suspend fun keep(room: RoomId, tile: String, adds: AddsOfFriends, added: OrderedTouch): Boolean {
        val fields = when (val made = adds.fields(added)) {
            is TileResult.Ok -> made.value ?: return true
            is TileResult.Failed -> return made.problem != TileProblem.Timeout
        }
        val touch = added.touch
        val at = touch.at?.toInstant() ?: return true
        val add = FriendAdd(room, AccountId(added.author), DeviceId(added.device), touch.round, touch.n)
        val refused = book.fold(tile, add, at, zone(), fields)
        if (refused == RecordRefusal.TILE_FULL || refused == RecordRefusal.ACCOUNT_FULL) return false
        if (refused == null) adds.hold(room, added, fields)
        return true
    }
}

/** What `add` makes of the touches of friends in their order, each seeing what was held before it. */
internal class AddsOfFriends(
    private val engine: TileEngine,
    private val declared: TileDeclaration,
    private val snapshot: TileSnapshot,
    private val people: Map<String, String>,
) {
    private val records = mutableListOf<TileRecord>()
    private val acts = mutableMapOf<ByteString, String>()

    /** `t.waiting` of the program. */
    fun waiting(): JsonArray = declared.recordEntries(records, acts)

    /** Null for a touch that makes no record. */
    suspend fun fields(added: OrderedTouch): TileResult<Map<String, FieldValue>?> {
        val touch = added.touch
        val at = touch.at?.toInstant()
        if (at == null || declared.acts[touch.act]?.let { it.friends && it.add && it.ask == null } != true) return TileResult.Ok(null)
        val tap = TileAct(
            touch.act,
            at.toEpochMilliseconds(),
            touch.number?.let(::JsonPrimitive) ?: touch.text?.let(::JsonPrimitive),
            who = added.author.hex(),
            zoneMinutes = snapshot.zone_minutes,
            shared = snapshot.shared.toJson(),
            waiting = waiting(),
            people = people,
        )
        val state = TileState(keys = snapshot.state, acted_at = snapshot.acted_at)
        return when (val returned = engine.added(state, tap)) {
            is TileResult.Ok -> TileResult.Ok(declared.recordFields(returned.value, asked = "", tapAdds = null))
            is TileResult.Failed -> returned
        }
    }

    fun hold(room: RoomId, added: OrderedTouch, fields: Map<String, FieldValue>) {
        val id = foldedRecordId(room.bytes, added.device, added.touch.round, added.touch.n)
        records += TileRecord(id = id, at = added.touch.at, by_ = added.author, fields = fields)
        acts[id] = added.touch.act
    }
}

/** `t.records` of the program: by `at`, without a field whose declared type the record does not have. */
internal fun TileDeclaration.recordEntries(records: List<TileRecord>, acts: Map<ByteString, String> = emptyMap()) = JsonArray(
    records.sortedBy { it.at?.toInstant() }.map { held ->
        buildJsonObject {
            held.fields.forEach { (name, value) ->
                if (record[name]?.takes(value) == true) value.toSettingJson()?.let { put(name, it) }
            }
            put("id", held.id.hex())
            put("at", held.at?.toInstant()?.toEpochMilliseconds() ?: 0L)
            if (held.by_.size > 0) put("by", held.by_.hex())
            acts[held.id]?.let { put("act", it) }
        }
    },
)

internal fun TileDeclaration.firstNumber() = record.entries.firstOrNull { it.value.type == "number" }

internal fun TileDeclaration.journalSetup(tapAdds: Double?, dayStarts: Int): JournalSetup? {
    val (_, field) = firstNumber()?.takeUnless { sendsData() } ?: return null
    return JournalSetup(tapAdds, field.value?.doubleOrNull, dayStarts, field.min, field.max)
}

/** The journal of the app edits the first number of a record; a program that declares none has no journal yet. */
internal fun TileDeclaration.journalSpec(tapAdds: Double?, records: List<TileRecord>): JournalSpec? {
    val (name, field) = firstNumber() ?: return null
    val latest = records.sortedByDescending { it.at?.toInstant() }.firstNotNullOfOrNull { it.fields[name]?.number }
    val default = tapAdds ?: field.value?.doubleOrNull ?: latest ?: field.min ?: 1.0
    return journalSpecOf(name, default, field.label ?: name, field.unit)
}

/** The start of the owner's day that holds [at]; a day starts [starts] minutes after midnight. */
internal fun dayStart(at: Instant, zone: TimeZone, starts: Int = 0): Instant {
    val date = at.toLocalDateTime(zone).date
    return startOf(date, zone, starts).takeIf { it <= at } ?: startOf(date.minus(1, DateTimeUnit.DAY), zone, starts)
}

internal fun nextDayStart(after: Instant, zone: TimeZone, starts: Int = 0): Instant {
    val date = after.toLocalDateTime(zone).date
    return startOf(date, zone, starts).takeIf { it > after } ?: startOf(date.plus(1, DateTimeUnit.DAY), zone, starts)
}

private fun startOf(date: LocalDate, zone: TimeZone, starts: Int): Instant {
    val minute = starts.coerceIn(0, LAST_MINUTE)
    return if (minute == 0) date.atStartOfDayIn(zone) else LocalDateTime(date, LocalTime.fromSecondOfDay(minute * 60)).toInstant(zone)
}
