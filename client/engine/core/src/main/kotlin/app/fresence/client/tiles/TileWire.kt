package app.fresence.client.tiles

import app.fresence.protocol.SCENE_MAX_NODES
import app.fresence.protocol.SCENE_VERSION
import fresence.content.v1.Ease
import fresence.content.v1.Loop
import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneGoo
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneLine
import fresence.content.v1.SceneLiquid
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePath
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Span
import fresence.content.v1.Tap
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull

/** The output of lib.js `__render` as the wire scene; null when it is not a scene. */
internal fun wireScene(json: String): Scene? {
    val root = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (e: SerializationException) {
        null
    } ?: return null
    return wireScene(root)
}

/** Without a [canvas] reader a canvas node is left out: its commands mean nothing without the outlines of the same render. */
internal fun wireScene(root: JsonObject, canvas: CanvasReader? = null): Scene {
    val nodes = Nodes(canvas)
    return Scene(
        version = SCENE_VERSION,
        width = root.float("w") ?: 0f,
        height = root.float("h") ?: 0f,
        plate = root.word("plate"),
        nodes = nodes.list(root["nodes"], ""),
        tap = tap(root["tap"]),
        back = (root["back"] as? JsonObject)?.let { SceneBack(plate = it.word("plate"), nodes = nodes.list(it["nodes"], "")) },
    )
}

// One node over the bound is enough for the check to refuse the scene, so no more are read.
private class Nodes(private val canvas: CanvasReader?) {
    private var left = SCENE_MAX_NODES + 1
    private val read = if (canvas == null) kinds else kinds + "canvas"

    fun list(sent: JsonElement?, parent: String): List<SceneNode> =
        (sent as? JsonArray).orEmpty().mapIndexedNotNull { index, item -> node(item, "$parent/$index") }

    // A patch names nodes by id, so one without its own gets the id the player would derive from its place.
    private fun node(sent: JsonElement?, path: String): SceneNode? {
        if (sent !is JsonObject || left == 0) return null
        val kind = sent.word("k")
        if (kind !in read) return null
        left--
        val id = sent.word("id").ifEmpty { "$path:$kind" }
        val node = SceneNode(
            id = id,
            x = sent.num("x"),
            y = sent.num("y"),
            alpha = sent.num("alpha"),
            rotate = sent.num("rotate"),
            scale = sent.num("scale"),
            fill = sent.word("fill"),
            fill2 = sent.word("fill2"),
            clip = node(sent["clip"], "$id/clip"),
            delay = sent.float("delay") ?: 0f,
            out_ = sent.word("out") == "true",
            tap = tap(sent["tap"]),
        )
        return when (kind) {
            "group" -> node.copy(group = SceneGroup(list(sent["children"], id)))
            "shape" -> node.copy(shape = sent.shape())
            "path" -> node.copy(path = ScenePath(sent.word("d")))
            "line" -> node.copy(line = sent.line())
            "goo" -> node.copy(goo = sent.goo())
            "liquid" -> node.copy(liquid = SceneLiquid(sent.num("level"), sent.num("amp"), sent.num("length"), sent.num("speed")))
            "text" -> node.copy(text = sent.text().copy(glyphs = if (canvas == null) "" else sent.word("glyphs")))
            "canvas" -> node.copy(canvas = canvas?.canvas(sent))
            else -> node.copy(icon = sent.text())
        }
    }

    private companion object {
        val kinds = setOf("group", "shape", "path", "line", "goo", "liquid", "text", "icon")
    }
}

private fun tap(sent: JsonElement?): Tap? {
    if (sent !is JsonObject) return null
    val value = sent["value"] as? JsonPrimitive
    return Tap(
        act = sent.word("act"),
        number = value?.takeUnless { it.isString }?.doubleOrNull,
        text = value?.takeIf { it.isString }?.content,
        friends = sent.word("friends") == "true",
        open_ = sent.word("open"),
    )
}

private fun JsonObject.shape() = SceneShape(
    shape = word("shape"),
    w = num("w"),
    h = num("h"),
    width = num("width"),
    stroke = word("stroke"),
    trim = nums("trim"),
    gradient = word("gradient"),
    angle = num("angle"),
)

private fun JsonObject.line() = SceneLine(
    points = (this["points"] as? JsonArray).orEmpty().map { num(it)?.rest() ?: Float.NaN },
    width = num("width"),
    width2 = num("width2"),
    floor = num("floor"),
    straight = word("smooth") == "false",
)

private fun JsonObject.goo() = SceneGoo(
    blobs = nums("blobs"),
    blend = num("blend"),
    floor = num("floor"),
    wave = num("wave"),
    speed = num("speed"),
    inset = num("inset"),
)

private fun JsonObject.text() = SceneText(
    text = word("text"),
    face = word("face"),
    size = num("size"),
    max_w = num("maxW"),
    align = word("align"),
    base = word("base"),
)

private fun Num.rest(): Float? = value_ ?: loop?.keys?.firstOrNull() ?: span?.from

private fun JsonObject.word(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.booleanOrNull != null }?.content.orEmpty()

private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull?.takeIf { it.isFinite() }

private fun JsonObject.num(key: String): Num? = num(this[key])

// A broken entry stays as an empty number, so that the entries after it keep their places.
private fun JsonObject.nums(key: String): List<Num> = (this[key] as? JsonArray).orEmpty().map { num(it) ?: Num() }

private fun num(sent: JsonElement?): Num? = when (sent) {
    is JsonPrimitive -> sent.takeUnless { it.isString }?.floatOrNull?.takeIf { it.isFinite() }?.let { Num(value_ = it) }
    is JsonObject -> loop(sent) ?: span(sent)
    else -> null
}

private fun loop(sent: JsonObject): Num? {
    val keys = (sent["loop"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.floatOrNull?.takeIf(Float::isFinite) }
    if (keys.isNullOrEmpty()) return null
    val ease = when (sent.word("ease")) {
        "linear" -> Ease.EASE_LINEAR
        "step" -> Ease.EASE_STEP
        else -> Ease.EASE_UNSPECIFIED
    }
    return Num(loop = Loop(keys = keys, seconds = sent.float("s") ?: 0f, phase = sent.float("phase") ?: 0f, ease = ease))
}

private fun span(sent: JsonObject): Num? {
    if ("from" !in sent) return null
    fun time(key: String) = (sent[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.floatOrNull?.toLong() } ?: 0L
    return Num(span = Span(from = sent.float("from") ?: 0f, to = sent.float("to") ?: 0f, start_ms = time("start"), end_ms = time("end")))
}
