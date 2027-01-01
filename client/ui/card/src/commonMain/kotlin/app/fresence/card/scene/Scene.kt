package app.fresence.card.scene

import app.fresence.model.canvas.CanvasCost
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneCanvas
import fresence.content.v1.Tap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

const val SCENE_CELL = app.fresence.model.canvas.SCENE_CELL
const val SCENE_GAP = app.fresence.model.canvas.SCENE_GAP

fun sceneSpan(cells: Int): Float = app.fresence.model.canvas.sceneSpan(cells)

sealed interface Num {
    data class Rest(val value: Float) : Num

    data class Loop(val keys: List<Float>, val seconds: Float, val phase: Float, val ease: LoopEase) : Num

    data class Span(val from: Float, val to: Float, val startMs: Long, val endMs: Long) : Num
}

enum class LoopEase { SMOOTH, LINEAR, STEP }

enum class NodeKind { GROUP, SHAPE, PATH, LINE, GOO, LIQUID, TEXT, ICON, PICTURE }

class SceneNode(
    val id: String,
    val kind: NodeKind,
    val nums: Map<String, Num>,
    val words: Map<String, String>,
    val lists: Map<String, List<Num>>,
    val children: List<SceneNode>,
    val clip: SceneNode?,
    val tap: Tap? = null,
    val file: String? = null,
    val lines: Int = 0,
    val lineHeight: Float? = null,
    val canvas: SceneCanvas? = null,
)

/**
 * [outlines] is the table of the drawing, which the commands of a canvas name by number. [canvasesCost] is of both faces together.
 * A text names one of [glyphs]; there are none when the cost is refused.
 */
class Scene(
    val width: Float,
    val height: Float,
    val plate: String,
    val nodes: List<SceneNode>,
    val tap: Tap? = null,
    val back: Scene? = null,
    val outlines: List<Outline> = emptyList(),
    val canvasesCost: CanvasCost? = null,
    val glyphs: List<GlyphSet> = emptyList(),
)

private val SceneJson = Json { isLenient = true }

fun parseScene(json: String): Scene {
    val root = SceneJson.parseToJsonElement(json).jsonObject
    return Scene(
        width = root.float("w") ?: sceneSpan(2),
        height = root.float("h") ?: sceneSpan(1),
        plate = root.word("plate") ?: "surfaceContainerHighest",
        nodes = nodes(root["nodes"], ""),
    )
}

private fun nodes(list: JsonElement?, parent: String): List<SceneNode> =
    (list as? JsonArray).orEmpty().mapIndexedNotNull { index, item -> (item as? JsonObject)?.let { node(it, "$parent/$index") } }

private val Structure = setOf("k", "id", "children", "clip")

private fun node(item: JsonObject, path: String): SceneNode? {
    val kind = NodeKind.entries.firstOrNull { it != NodeKind.PICTURE && it.name.equals(item.word("k"), ignoreCase = true) } ?: return null
    val id = item.word("id") ?: "$path:${item.word("k")}"
    val nums = mutableMapOf<String, Num>()
    val words = mutableMapOf<String, String>()
    val lists = mutableMapOf<String, List<Num>>()
    for ((key, value) in item) {
        when {
            key in Structure -> Unit
            value is JsonArray -> lists[key] = value.mapNotNull(::num)
            value is JsonPrimitive && (value.isString || value.booleanOrNull != null) -> words[key] = value.content
            else -> num(value)?.let { nums[key] = it }
        }
    }
    return SceneNode(id, kind, nums, words, lists, nodes(item["children"], id), (item["clip"] as? JsonObject)?.let { node(it, "$id/clip") })
}

private const val DEFAULT_LOOP_S = 6f
private const val MIN_LOOP_S = 0.4f

private fun num(value: JsonElement): Num? = when (value) {
    is JsonPrimitive -> value.floatOrNull?.takeIf { it.isFinite() }?.let(Num::Rest)

    is JsonObject -> when {
        "loop" in value -> Num.Loop(
            keys = value.getValue("loop").jsonArray.mapNotNull { (it as? JsonPrimitive)?.floatOrNull },
            seconds = (value.float("s") ?: DEFAULT_LOOP_S).coerceAtLeast(MIN_LOOP_S),
            phase = value.float("phase") ?: 0f,
            ease = LoopEase.entries.firstOrNull { it.name.equals(value.word("ease"), ignoreCase = true) } ?: LoopEase.SMOOTH,
        ).takeIf { it.keys.isNotEmpty() }

        "from" in value -> Num.Span(value.float("from") ?: 0f, value.float("to") ?: 0f, value.long("start"), value.long("end"))

        else -> null
    }

    else -> null
}

private fun JsonObject.word(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull

private fun JsonObject.long(key: String): Long = (this[key] as? JsonPrimitive)?.longOrNull ?: 0L
