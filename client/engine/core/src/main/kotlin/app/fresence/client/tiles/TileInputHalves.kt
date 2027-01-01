package app.fresence.client.tiles

import app.fresence.client.collect.DevicePower
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.tileInputKey
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.InputReading
import app.fresence.model.fits
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Content
import fresence.content.v1.DeviceKind
import fresence.content.v1.InputFailure
import fresence.content.v1.InputProblem
import fresence.content.v1.InputValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.TileInput as InputObject

private const val VALIDITY_PACES = 3
private val LEAST_VALIDITY = 30.minutes
private val LEAST_REPLACE_GAP = 1.minutes

// A delay does not count the time the machine slept.
private val AGE_CHECK = 1.minutes

/**
 * The input objects of the account group as this device has them; as it is here, nothing leaves the device. `device` is
 * this one, `online` a connection to the Fresence server, `sends` fires when a section is about to leave.
 */
internal class TileInputStore(
    val device: Flow<ByteString> = flowOf(ByteString.EMPTY),
    val objects: Flow<List<InputObject>> = flowOf(emptyList()),
    val online: Flow<Boolean> = flowOf(true),
    val sends: Flow<*> = emptyFlow<Unit>(),
    val write: suspend (InputObject) -> Unit = {},
    val power: Flow<DevicePower> = flowOf(DevicePower()),
    val phone: Boolean = false,
)

private val HANDHELD = setOf(DeviceKind.DEVICE_KIND_PHONE, DeviceKind.DEVICE_KIND_TABLET)

internal fun accountTileInputs(
    identity: StateFlow<IdentityState>,
    store: ContentStore,
    writer: ContentWriter,
    online: Flow<Boolean>,
    power: Flow<DevicePower>,
    kind: DeviceKind,
    log: Logger,
): TileInputStore {
    fun held(): List<InputObject> {
        val me = identity.value as? IdentityState.Ready ?: return emptyList()
        val group = accountGroupId(me.account)
        // The queue is read first: a row leaves it only after the log holds its write.
        val unsent = writer.queued(group).mapNotNull { it.tile_input }
        val logged = store.all(group.toByteString()).mapNotNull { it.content.tile_input }
        return (logged + unsent).associateBy(::tileInputKey).values.toList()
    }
    return TileInputStore(
        device = identity.mapNotNull { (it as? IdentityState.Ready)?.device?.bytes },
        objects = merge(store.changed.onSubscription { emit(ByteString.EMPTY) }, writer.queued, identity).map { held() }.distinctUntilChanged(),
        online = online,
        power = power,
        phone = kind in HANDHELD,
        sends = writer.queued.map { rows -> rows.mapNotNull { Content.ADAPTER.decode(it.content).section } }
            .distinctUntilChanged()
            .filter { it.isNotEmpty() },
        write = { input ->
            val me = identity.value as? IdentityState.Ready
            if (!input.fits()) {
                log.warn("tile_input_over_bound", "tile" to input.tile)
            } else if (me != null) {
                catchNonCancel({ e -> log.warn("tile_input_not_saved", cause = e) }) {
                    writer.queue(accountGroupId(me.account), Content(tile_input = input))
                }
            }
        },
    )
}

private fun InputReading.staleFrom(every: Duration): Instant? = value?.at?.toInstant()?.plus(validityOf(every))

/** What a program gets of the age of an input, `t.inputs.<name>`. */
internal fun InputReading.age(every: Duration, now: Instant): JsonObject = buildJsonObject {
    value?.at?.let { put("at", it.toInstant().toEpochMilliseconds()) }
    put("stale", staleFrom(every)?.let { now >= it } ?: false)
    failure?.takeIf { failed }?.let { failure ->
        val at = failure.at?.toInstant()?.toEpochMilliseconds()
        put(
            "failed",
            buildJsonObject {
                put("at", at)
                put("since", failure.since?.toInstant()?.toEpochMilliseconds() ?: at)
                put("status", failure.status)
            },
        )
    }
}

private val NEVER_READ = InputReading().age(Duration.ZERO, Instant.DISTANT_PAST)

/**
 * `t.inputs` of a drawing: a state for every input, `known` where there is one. Empty for an old program, and for one
 * that sends its data to rooms: friends get no ages, and the owner sees the picture they see.
 */
internal fun TileDeclaration.inputStates(known: JsonObject = JsonObject(emptyMap())): JsonObject =
    if (api == null || sendsData()) JsonObject(emptyMap()) else JsonObject(needs.keys.associateWith { known[it] ?: NEVER_READ })

/** `t.inputs` of a drawing no device read for, as if the addresses and lines in its data were read at `now`. */
internal fun TileDeclaration.inputsReadAt(now: Long, data: JsonObject?): JsonObject {
    val fresh = buildJsonObject {
        put("at", now)
        put("stale", false)
    }
    return inputStates(JsonObject((outsideNeeds intersect (data?.keys ?: keys)).associateWith { fresh }))
}

/** The state of an app reading no device has sent for longer than its validity. */
internal fun oldReading(now: Instant): JsonObject = buildJsonObject {
    put("at", (now - LEAST_VALIDITY * 2).toEpochMilliseconds())
    put("stale", true)
}

/** The state of an address or a line past its validity that does not answer any more. */
internal fun oldInput(now: Instant): JsonObject = buildJsonObject {
    val since = (now - LEAST_VALIDITY).toEpochMilliseconds()
    put("at", (now - LEAST_VALIDITY * 2).toEpochMilliseconds())
    put("stale", true)
    put(
        "failed",
        buildJsonObject {
            put("at", now.toEpochMilliseconds())
            put("since", since)
            put("status", 0)
        },
    )
}

/** Each set of readings, and again when a value of it gets past its validity. */
internal fun Flow<Map<InputKey, InputReading>>.againWhenStale(every: (InputKey) -> Duration?, now: () -> Instant): Flow<Map<InputKey, InputReading>> =
    transformLatest { readings ->
        emit(readings)
        while (true) {
            val at = now()
            val ahead = readings.mapNotNull { (key, reading) -> every(key)?.let(reading::staleFrom) }.filter { it > at }.minOrNull() ?: break
            while (now() < ahead) delay(minOf(ahead - now(), AGE_CHECK))
            emit(readings)
        }
    }

/** How long a value of an address or a line with this pace counts. */
internal fun validityOf(every: Duration): Duration = maxOf(every * VALIDITY_PACES, LEAST_VALIDITY)

/** What one read of an address or a line gave; `data` is a `google.protobuf.Value` as Wire holds it. */
internal sealed interface InputRead {
    class Value(val data: Any?) : InputRead

    class Failed(val problem: InputProblem, val status: Int = 0) : InputRead
}

/** The object of this device after a read at `now`. A failure keeps the value read for the same question. */
internal fun InputObject.after(read: InputRead, asked: Long, now: Instant): InputObject {
    val kept = takeIf { it.asked == asked }
    return when (read) {
        is InputRead.Value -> copy(asked = asked, value_ = InputValue(data_ = read.data, at = now.toWire()), failure = null)
        is InputRead.Failed -> {
            val failure = InputFailure(now.toWire(), read.status, read.problem, since = kept?.failure?.since ?: now.toWire())
            copy(asked = asked, value_ = kept?.value_, failure = failure)
        }
    }
}

/**
 * Whether this is to be written over `written`, the object the log or the queue of this device holds: on a change, and
 * to stamp the same again, at most once a minute. An address is stamped each pace, or another device would find an old
 * value and ask again; a line at half of its validity. Another question goes at once.
 */
internal fun InputObject.replaces(written: InputObject?, every: Duration, address: Boolean, now: Instant): Boolean {
    if (written == null || written.asked != asked) return true
    val at = written.stampedAt() ?: return true
    val age = now - at
    if (age < LEAST_REPLACE_GAP) return false
    return !saysAs(written) || age >= if (address) every else validityOf(every) / 2
}

private fun InputObject.stampedAt(): Instant? = listOfNotNull(value_?.at, failure?.at).maxOrNull()?.toInstant()

private fun InputObject.saysAs(other: InputObject) = value_?.data_ == other.value_?.data_ &&
    failure?.problem == other.failure?.problem && failure?.status == other.failure?.status
