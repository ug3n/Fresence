package app.fresence.desktop.api

import app.fresence.client.pushed.PushReply
import app.fresence.client.pushed.PushedValue
import app.fresence.client.pushed.PushedValueException
import app.fresence.client.runtime.Logger
import app.fresence.desktop.CommandFailure
import app.fresence.desktop.parseCommandOutput
import app.fresence.desktop.toElement
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.scene.KnobValue
import app.fresence.protocol.ApiDoctor
import app.fresence.protocol.ApiError
import app.fresence.protocol.ApiErrorCode
import app.fresence.protocol.ApiPushed
import app.fresence.protocol.ApiReply
import app.fresence.protocol.ApiResult
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.Value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val MERGE_CHANGES = 100.milliseconds
private val CLOCK_TICK = 1.seconds
private val DEFAULT_TTL = 24.hours
private val LONGEST_TTL = (100 * 365).days

internal interface PushedPort {
    suspend fun set(name: String, value: Value, lifetime: Duration): PushReply

    suspend fun clear(name: String)

    fun live(): List<PushedValue>

    fun reach(name: String): PushReply
}

// What the rooms are asked for on top of the data.
internal data class Read(val scenes: Boolean = false, val pictures: Boolean = false)

internal sealed interface ApiAnswer {
    data class Line(val json: String) : ApiAnswer

    data class Watch(val read: Read) : ApiAnswer
}

internal fun errorLine(code: ApiErrorCode, message: String): String = encode(ApiReply(err = ApiError(code, message)))

private fun encode(reply: ApiReply): String = ProtocolJson.encodeToString(ApiReply.serializer(), reply)

private class Refused(val code: ApiErrorCode, message: String) : Exception(message)

internal fun refuse(code: ApiErrorCode, message: String): Nothing = throw Refused(code, message)

private fun badRequest(message: String): Nothing = refuse(ApiErrorCode.BAD_REQUEST, message)

// Answers one request line. Pushed names and values are never logged.
internal class ApiRequests(
    private val model: StateFlow<AppModel>,
    private val pushed: PushedPort,
    private val tiles: TilePort,
    private val version: String,
    private val log: Logger,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val covers: CoverStore? = null,
    private val pictures: PictureStore? = null,
    private val doctor: () -> ApiDoctor = { refuse(ApiErrorCode.INTERNAL, "this app has no report") },
) {
    private val ticks = flow {
        while (true) {
            delay(CLOCK_TICK)
            emit(Unit)
        }
    }

    private val scenes = ApiScenes { covers?.path(it) }
    private val acts = ApiActs(model, tiles, scenes, log, clock)
    private val states = listOf(false, true)
        .flatMap { withScenes -> listOf(Read(withScenes), Read(withScenes, pictures = true)) }
        .associateWith { states(it, scope) }

    init {
        if (pictures != null) scope.launch { removeWithdrawn(pictures) }
    }

    // The state is also computed on a tick: values go stale, expire and leave incognito with time alone.
    private fun states(read: Read, scope: CoroutineScope) = flow {
        if (read.scenes) scenes.loadBuiltins()
        var first = true
        merge(model.map { }, tiles.view.map { }, tiles.canvases.map { }, ticks).conflate().collect {
            if (!first) delay(MERGE_CHANGES)
            first = false
            emit(state(read))
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    // A sealed card, incognito or an expired photo takes its picture away even while nobody asks for pictures.
    private suspend fun removeWithdrawn(pictures: PictureStore) = merge(model.map { }, ticks).conflate().collect {
        if (pictures.holds()) pictures.pass(draws = false, tiles.canvases.value) { apiRooms(model.value, clock.now(), pictures = it) }
    }

    fun switchedOff() {
        covers?.clear()
        pictures?.clear()
    }

    // Each collector gets the current state at once, then only states that differ from the last one it took.
    fun watched(read: Read): Flow<String> = states.getValue(read).filterNotNull()

    private fun state(read: Read): String {
        val drawn = scenes.takeIf { read.scenes }
        val own = tiles.view.value.tiles
        val rooms = pictures?.takeIf { read.pictures }?.pass(draws = true, tiles.canvases.value) {
            apiRooms(model.value, clock.now(), drawn, own, it)
        }
        return encode(ApiReply(ok = ApiResult(rooms = rooms ?: apiRooms(model.value, clock.now(), drawn, own))))
    }

    suspend fun answer(line: String): ApiAnswer = try {
        val (name, body) = request(line)
        run(name, body)
    } catch (e: Refused) {
        ApiAnswer.Line(errorLine(e.code, e.message.orEmpty()))
    } catch (e: PushedValueException) {
        val code = ApiErrorCode.valueOf(e.failure.name)
        ApiAnswer.Line(errorLine(code, e.message.orEmpty()))
    } catch (e: ClientError.Failed) {
        log.warn("local_api_failed", "reason" to e.reason, cause = e)
        ApiAnswer.Line(errorLine(ApiErrorCode.INTERNAL, "the app could not do that"))
    }

    private suspend fun run(name: String, body: JsonElement): ApiAnswer = when (name) {
        "watch" -> ApiAnswer.Watch(read(body))
        "get" -> ApiAnswer.Line(get(read(body)))
        "version" -> ApiAnswer.Line(encode(ApiReply(ok = ApiResult(version = version))).also { empty(body) })
        "doctor" -> ApiAnswer.Line(encode(ApiReply(ok = ApiResult(version = version, doctor = doctor()))).also { empty(body) })
        "set" -> ApiAnswer.Line(set(body))
        "clear" -> ApiAnswer.Line(clear(body))
        "values" -> ApiAnswer.Line(values(body))
        "act" -> ApiAnswer.Line(act(body))
        else -> badRequest("unknown request")
    }

    private suspend fun get(read: Read): String {
        if (read.scenes) scenes.loadBuiltins()
        return state(read)
    }

    private fun request(line: String): Pair<String, JsonElement> {
        val json = try {
            Json.parseToJsonElement(line)
        } catch (_: SerializationException) {
            badRequest("not JSON")
        }
        val entry = (json as? JsonObject)?.entries?.singleOrNull() ?: badRequest("a request is an object with one field")
        return entry.key to entry.value
    }

    private fun empty(body: JsonElement) {
        if ((body as? JsonObject)?.isEmpty() != true) badRequest("this request takes an empty object")
    }

    private fun read(body: JsonElement): Read {
        val fields = fields(body, setOf("scenes", "pictures"))
        return Read(scenes = flag(fields, "scenes"), pictures = flag(fields, "pictures"))
    }

    private fun flag(fields: JsonObject, key: String): Boolean {
        val given = fields[key] ?: return false
        return (given as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: badRequest("$key is true or false")
    }

    private fun fields(body: JsonElement, known: Set<String>): JsonObject {
        val fields = body as? JsonObject ?: badRequest("not an object")
        if (!known.containsAll(fields.keys)) badRequest("unknown field")
        return fields
    }

    private fun text(fields: JsonObject, key: String): String =
        (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: badRequest("$key is a string")

    private suspend fun set(body: JsonElement): String {
        val fields = fields(body, setOf("name", "value", "ttl_s"))
        val name = text(fields, "name")
        val value = value(fields["value"] ?: badRequest("no value"))
        val ttl = fields["ttl_s"]?.let { given ->
            val seconds = (given as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }
                ?: badRequest("ttl_s is a number of seconds")
            seconds.seconds.coerceAtMost(LONGEST_TTL)
        } ?: DEFAULT_TTL
        val reply = pushed.set(name, value, ttl)
        return encode(ApiReply(ok = ApiResult(onCard = reply.onCard, hidden = reply.hidden)))
    }

    private fun value(json: JsonElement): Value {
        if (json !is JsonObject) refuse(ApiErrorCode.INVALID_VALUE, "a value is an object")
        return try {
            parseCommandOutput(json.toString()).toElement()
        } catch (e: CommandFailure) {
            refuse(ApiErrorCode.INVALID_VALUE, "invalid value: ${e.message}")
        }
    }

    private suspend fun clear(body: JsonElement): String {
        pushed.clear(text(fields(body, setOf("name")), "name"))
        return encode(ApiReply(ok = ApiResult()))
    }

    private fun values(body: JsonElement): String {
        empty(body)
        val values = pushed.live().map { held ->
            val reach = pushed.reach(held.name)
            ApiPushed(name = held.name, value = held.value.toApi(), expiresAt = held.expiresAt, onCard = reach.onCard, hidden = reach.hidden)
        }
        return encode(ApiReply(ok = ApiResult(values = values)))
    }

    private suspend fun act(body: JsonElement): String {
        val fields = fields(body, setOf("room", "tile", "act", "value"))
        val value = fields["value"]?.let(::actValue)
        val tile = acts.run(text(fields, "room"), text(fields, "tile"), text(fields, "act"), value)
        return encode(ApiReply(ok = ApiResult(drawnElsewhere = true.takeIf { tile.drawnElsewhere })))
    }

    private fun actValue(json: JsonElement): KnobValue {
        val given = json as? JsonPrimitive
        if (given?.isString == true) return KnobValue.Word(given.content)
        return given?.doubleOrNull?.let(KnobValue::Amount) ?: badRequest("value is a number or a text")
    }
}
