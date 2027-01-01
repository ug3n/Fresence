package app.fresence.client.tiles.check

import app.fresence.client.tiles.MomentFault
import app.fresence.client.tiles.TileDeclaration
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TileLook
import app.fresence.client.tiles.TilePlace
import app.fresence.client.tiles.TileProblem
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.client.tiles.inputsReadAt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs

private const val SECOND_MS = 1_000L
private const val MINUTE_MS = 60 * SECOND_MS
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS
private const val MOMENTS_TRIED = 6
private const val SAME = 1e-4

/** Readings whose source says that a value of them runs. */
private val RUNNING = setOf("media", "game")
private val ABOUT_A_READING = setOf("name", "kind", "at", "stale")

/** Checks the times a program names and whether what runs in its data also runs in its drawing. */
internal class TileAhead(
    private val runner: TileRunner,
    private val declared: TileDeclaration,
    private val now: Long,
    private val found: (TileProblem, TilePlace) -> Unit,
    private val drawn: (TilePlace, JsonObject) -> Unit,
) {
    private var late = false

    suspend fun check(place: TilePlace, data: JsonObject?) {
        if (late) return
        val named = if (declared.api == null) emptyList() else runner.namedMoments(input(place, now, data)).orTold(place) ?: return
        faults(named).forEach { found(it, place) }
        val ahead = named.filterNotNull().filter { it > now }.sorted()
        if (data == null) return
        runningIn(data).forEach { standing(place, data, it, ahead) }
    }

    private fun faults(named: List<Long?>): List<TileLook.Moments> {
        val times = named.filterNotNull()
        return listOfNotNull(
            TileLook.Moments(MomentFault.NOT_FINITE).takeIf { times.size < named.size },
            TileLook.Moments(MomentFault.PAST).takeIf { times.any { it < now } },
            TileLook.Moments(MomentFault.OUT_OF_ORDER).takeIf { times.zipWithNext().any { (one, next) -> next < one } },
        )
    }

    // The app shows the drawing made at the last moment or midnight before a time, its spans run on to that time.
    private suspend fun standing(place: TilePlace, data: JsonObject, value: RunningValue, ahead: List<Long>) {
        val midnights = listOf(1, 2).map { (now / DAY_MS + it) * DAY_MS }
        val made = (ahead + midnights).sorted()
        val around = ahead.take(MOMENTS_TRIED).flatMap { listOf(it - SECOND_MS, it + SECOND_MS) }
        val named = listOf(now + MINUTE_MS, now + HOUR_MS) + around + midnights.map { it + SECOND_MS }
        val halfway = listOfNotNull(value.end?.let { now + (it - now) / 2 })
        val times = (named + halfway).filter { it > now && (value.end == null || it < value.end) }.distinct().sorted()
        val still = value.still(data)
        for (at in times) {
            val drawnAt = made.lastOrNull { it <= at } ?: now
            val shown = nodes(place, drawnAt, data, at) ?: return
            val real = nodes(place, at, value.advanced(data, at), at) ?: return
            val moved = differing(shown, real)
            if (moved.isEmpty()) continue
            val stillShown = nodes(place, drawnAt, still, at) ?: return
            val stillReal = nodes(place, at, still, at) ?: return
            val key = (moved - differing(stillShown, stillReal)).firstOrNull() ?: continue
            val node = checkNotNull(shown[key] ?: real[key])
            found(TileLook.Standing(node.called(key), value.name, value.app, "text" in node.body), place)
            return
        }
    }

    private fun input(place: TilePlace, at: Long, data: JsonObject?) = TileInput(
        place.size.cols,
        place.size.rows,
        at,
        data = data,
        living = false,
        inputs = declared.inputsReadAt(now, data),
    )

    private suspend fun nodes(place: TilePlace, drawnAt: Long, data: JsonObject, at: Long): Map<String, DrawnNode>? {
        val drawing = runner.printed(input(place, drawnAt, data)).orTold(place) ?: return null
        drawn(place, drawing)
        return flat(drawing.settled(at) as JsonObject)
    }

    private fun <T> TileResult<T>.orTold(place: TilePlace): T? = when (this) {
        is TileResult.Ok -> value

        is TileResult.Failed -> {
            if (problem == TileProblem.Timeout) late = true
            found(problem, place)
            null
        }
    }

    private fun runningIn(data: JsonObject): List<RunningValue> {
        val sources = if (declared.needs.isEmpty()) {
            declared.app.associateWith { it }
        } else {
            declared.needs.mapNotNull { (name, need) -> need.app?.let { name to it } }.toMap()
        }
        return sources.filterValues { it in RUNNING }.mapNotNull { (name, app) ->
            val items = data[name].items().filter { it.runsAt(app, now) }
            if (items.isEmpty()) return@mapNotNull null
            RunningValue(name, app, if (app == "media") items.maxOf { checkNotNull(it.trackEnd()) } else null)
        }
    }
}

private class RunningValue(val name: String, val app: String, val end: Long?) {
    fun advanced(data: JsonObject, at: Long) = changed(data) { item ->
        val positionAt = item.long("positionAt")
        val length = item.long("length")
        if (app != "media" || positionAt == null || length == null || !item.playing) return@changed item
        val position = minOf((item.long("position") ?: 0) + at - positionAt, length)
        JsonObject(item + ("position" to JsonPrimitive(position)) + ("positionAt" to JsonPrimitive(at)))
    }

    fun still(data: JsonObject) = changed(data) { item ->
        JsonObject(item.filterKeys { it in ABOUT_A_READING } + ("playing" to JsonPrimitive(false)))
    }

    private fun changed(data: JsonObject, change: (JsonObject) -> JsonObject): JsonObject {
        val value = data.getValue(name)
        val next = if (value is JsonArray) JsonArray(value.map { if (it is JsonObject) change(it) else it }) else change(value as JsonObject)
        return JsonObject(data + (name to next))
    }
}

private fun JsonElement?.items(): List<JsonObject> = when (this) {
    is JsonObject -> listOf(this)
    is JsonArray -> filterIsInstance<JsonObject>()
    else -> emptyList()
}

private val JsonObject.playing get() = (this["playing"] as? JsonPrimitive)?.booleanOrNull == true

private fun JsonObject.long(key: String): Long? {
    val number = (this[key] as? JsonPrimitive)?.takeUnless { it.isString } ?: return null
    return number.longOrNull ?: number.doubleOrNull?.toLong()
}

private fun JsonObject.trackEnd(): Long? {
    val positionAt = long("positionAt") ?: return null
    val length = long("length")?.takeIf { it > 0 } ?: return null
    return positionAt + length - (long("position") ?: 0)
}

private fun JsonObject.runsAt(app: String, now: Long): Boolean {
    if (!playing) return false
    if (app != "media") return long("since") != null
    val end = trackEnd() ?: return false
    return end > now
}

private class DrawnNode(val kind: String, val body: JsonObject) {
    fun called(key: String): String = if (body["id"] != null) key else kind
}

private fun flat(drawing: JsonObject): Map<String, DrawnNode> = buildMap {
    fun walk(nodes: JsonElement?, path: String) {
        (nodes as? JsonArray)?.forEachIndexed { index, node ->
            if (node !is JsonObject) return@forEachIndexed
            val place = "$path$index"
            val kind = (node["k"] as? JsonPrimitive)?.content.orEmpty()
            val id = (node["id"] as? JsonPrimitive)?.content
            put(id ?: "$kind $place", DrawnNode(kind, JsonObject(node - "children" - "tap")))
            walk(node["children"], "$place.")
        }
    }
    walk(drawing["nodes"], "")
    walk((drawing["back"] as? JsonObject)?.get("nodes"), "back ")
    drawing["plate"]?.let { put("plate", DrawnNode("plate", JsonObject(mapOf("fill" to it)))) }
}

private fun differing(one: Map<String, DrawnNode>, other: Map<String, DrawnNode>): Set<String> =
    (one.keys + other.keys).filterNotTo(LinkedHashSet()) { same(one[it]?.body, other[it]?.body) }

private fun same(one: JsonElement?, other: JsonElement?): Boolean = when {
    one is JsonObject && other is JsonObject -> one.keys == other.keys && one.all { (key, value) -> same(value, other[key]) }

    one is JsonArray && other is JsonArray -> one.size == other.size && one.indices.all { same(one[it], other[it]) }

    one is JsonPrimitive && other is JsonPrimitive && !one.isString && !other.isString -> {
        val number = one.doubleOrNull
        val next = other.doubleOrNull
        if (number == null || next == null) one == other else abs(number - next) <= SAME
    }

    else -> one == other
}

/** The drawing with every `between` replaced by its number at [at]. */
private fun JsonElement.settled(at: Long): JsonElement = when (this) {
    is JsonArray -> JsonArray(map { it.settled(at) })
    is JsonObject -> between(at) ?: JsonObject(mapValues { it.value.settled(at) })
    else -> this
}

private fun JsonObject.between(at: Long): JsonPrimitive? {
    fun number(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    val from = number("from") ?: return null
    val to = number("to") ?: return null
    val start = number("start") ?: return null
    val end = number("end") ?: return null
    val done = if (end <= start) 1.0 else ((at - start) / (end - start)).coerceIn(0.0, 1.0)
    return JsonPrimitive(from + (to - from) * done)
}
