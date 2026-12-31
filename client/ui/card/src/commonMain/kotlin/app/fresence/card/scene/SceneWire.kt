package app.fresence.card.scene

import app.fresence.model.allNodes
import app.fresence.model.brokenBound
import app.fresence.model.scene.TILE_TEXT_MARGIN
import app.fresence.model.scene.opensLink
import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_GRID_COLS
import fresence.content.v1.Ease
import fresence.content.v1.GlyphSet
import fresence.content.v1.Outline
import fresence.content.v1.SceneGoo
import fresence.content.v1.SceneLine
import fresence.content.v1.Tap
import kotlin.math.min
import fresence.content.v1.Num as WireNum
import fresence.content.v1.Scene as WireScene
import fresence.content.v1.SceneNode as WireNode

private const val DEFAULT_LOOP_S = 6f
private const val MIN_LOOP_S = 0.4f
private const val DEFAULT_PLATE = "surfaceContainerHighest"

/** Null when the viewer draws the widget's fallback instead. */
fun sceneOf(wire: WireScene, outlines: List<Outline> = emptyList(), glyphs: List<GlyphSet> = emptyList()): Scene? {
    if (wire.undrawn().brokenBound() != null) return null
    val (width, height) = wire.drawnSize() ?: return null
    val plate = drawableWord("fill", wire.plate).orEmpty().ifEmpty { DEFAULT_PLATE }
    val cost = canvasCost(wire, outlines, glyphs = glyphs)
    if (cost.refusal != null && wire.allNodes().none { it.canvas != null }) return null
    val sets = glyphs.takeIf { cost.refusal == null }.orEmpty()
    val back = wire.back?.takeIf { wire.tap == null }?.let {
        val backPlate = drawableWord("fill", it.plate).orEmpty().ifEmpty { plate }
        val backNodes = nodes(it.nodes, "").map { node -> node.fittedIn(width) }
        Scene(width, height, backPlate, backNodes, outlines = outlines, canvasesCost = cost, glyphs = sets)
    }
    return Scene(width, height, plate, nodes(wire.nodes, "").map { it.fittedIn(width) }, wire.tap?.offered(), back, outlines, cost, sets)
}

private fun Tap.offered(): Tap? = takeIf { open_.isEmpty() || act.isEmpty() && opensLink(open_) }

internal fun WireScene.drawnSize(): Pair<Float, Float>? {
    val drawnWidth = side(width, sceneSpan(2), sceneSpan(CARD_GRID_COLS)) ?: return null
    val drawnHeight = side(height, sceneSpan(1), sceneSpan(CARD_DETAIL_GRID_ROWS)) ?: return null
    return drawnWidth to drawnHeight
}

// The commands of a canvas are bounded by their cost, the rest of the scene by the bounds of a scene.
private fun WireScene.undrawn() = copy(
    nodes = nodes.map { it.undrawn() },
    back = back?.let { back -> back.copy(nodes = back.nodes.map { it.undrawn() }) },
)

private fun WireNode.undrawn(): WireNode = copy(
    canvas = canvas?.copy(ops = emptyList()),
    clip = clip?.undrawn(),
    group = group?.let { group -> group.copy(children = group.children.map { it.undrawn() }) },
)

private fun SceneNode.fittedIn(width: Float): SceneNode {
    val turned = nums["rotate"].restsAt(0f) && nums["scale"].restsAt(1f)
    val x = (nums["x"] ?: Num.Rest(0f)) as? Num.Rest
    if (kind != NodeKind.TEXT || !turned || x == null) return this
    val room = when (words["align"]) {
        "center" -> 2 * min(x.value, width - x.value) - 2 * TILE_TEXT_MARGIN
        "end" -> x.value - TILE_TEXT_MARGIN
        else -> width - x.value - TILE_TEXT_MARGIN
    }
    val asked = nums["maxW"]
    if (room <= 0f || asked is Num.Rest && asked.value <= room || asked != null && asked !is Num.Rest) return this
    return SceneNode(id, kind, nums + ("maxW" to Num.Rest(room)), words, lists, children, clip, tap)
}

private fun Num?.restsAt(value: Float) = this == null || this == Num.Rest(value)

private fun side(sent: Float, default: Float, max: Float): Float? = when {
    !sent.isFinite() || sent <= 0f -> default
    sent > max -> null
    else -> sent.coerceAtLeast(SCENE_CELL)
}

private fun nodes(sent: List<WireNode>, parent: String): List<SceneNode> = sent.mapIndexedNotNull { index, node -> node(node, "$parent/$index") }

private class Fields {
    val nums = mutableMapOf<String, Num>()
    val words = mutableMapOf<String, String>()
    val lists = mutableMapOf<String, List<Num>>()

    fun num(key: String, sent: WireNum?) {
        sent?.read()?.let { nums[key] = it.within(key) }
    }

    fun word(key: String, sent: String) {
        drawableWord(key, sent)?.takeIf { it.isNotEmpty() }?.let { words[key] = it }
    }

    fun list(key: String, sent: List<Num>) {
        if (sent.isNotEmpty()) lists[key] = sent.map { it.within(key) }
    }
}

private fun node(sent: WireNode, path: String): SceneNode? {
    val fields = Fields()
    val kind = fields.body(sent) ?: return null
    fields.num("x", sent.x)
    fields.num("y", sent.y)
    fields.num("alpha", sent.alpha)
    fields.num("rotate", sent.rotate)
    fields.num("scale", sent.scale)
    if (sent.delay.isFinite() && sent.delay != 0f) fields.nums["delay"] = Num.Rest(sent.delay).within("delay")
    fields.word("fill", sent.fill)
    fields.word("fill2", sent.fill2)
    if (sent.out_) fields.words["out"] = "true"
    val id = sent.id.ifEmpty { "$path:${kind.name.lowercase()}" }
    return SceneNode(
        id,
        kind,
        fields.nums,
        fields.words,
        fields.lists,
        nodes(sent.group?.children.orEmpty(), id),
        sent.clip?.let {
            node(it, "$id/clip")
        },
        sent.tap?.offered(),
        canvas = sent.canvas.takeIf { kind == NodeKind.PICTURE },
    )
}

private fun Fields.body(sent: WireNode): NodeKind? {
    sent.group?.let { return NodeKind.GROUP }
    sent.shape?.let { shape ->
        word("shape", shape.shape)
        num("w", shape.w)
        num("h", shape.h)
        num("width", shape.width)
        word("stroke", shape.stroke)
        list("trim", shape.trim.mapNotNull { it.read() }.takeIf { it.size == shape.trim.size }.orEmpty())
        word("gradient", shape.gradient)
        num("angle", shape.angle)
        return NodeKind.SHAPE
    }
    sent.canvas?.let { canvas ->
        nums["w"] = Num.Rest(canvas.w).within("w")
        nums["h"] = Num.Rest(canvas.h).within("h")
        return NodeKind.PICTURE
    }
    sent.path?.let { path ->
        word("d", path.d)
        return NodeKind.PATH
    }
    sent.line?.let { return lineBody(it) }
    sent.goo?.let { return gooBody(it) }
    sent.liquid?.let { liquid ->
        num("level", liquid.level)
        num("amp", liquid.amp)
        num("length", liquid.length)
        num("speed", liquid.speed)
        return NodeKind.LIQUID
    }
    val (kind, text) = sent.text?.let { NodeKind.TEXT to it } ?: sent.icon?.let { NodeKind.ICON to it } ?: return null
    word("text", text.text)
    word("face", text.face)
    num("size", text.size)
    num("maxW", text.max_w)
    word("align", text.align)
    word("base", text.base)
    if (kind == NodeKind.TEXT) word("glyphs", text.glyphs)
    return kind
}

private fun Fields.lineBody(line: SceneLine): NodeKind {
    list("points", line.points.chunked(2).filter { pair -> pair.size == 2 && pair.all { it.isFinite() } }.flatten().map { Num.Rest(it) })
    num("width", line.width)
    num("width2", line.width2)
    num("floor", line.floor)
    if (line.straight) words["smooth"] = "false"
    return NodeKind.LINE
}

private fun Fields.gooBody(goo: SceneGoo): NodeKind {
    list("blobs", goo.blobs.chunked(3).map { blob -> blob.mapNotNull { it.read() } }.filter { it.size == 3 }.flatten())
    num("blend", goo.blend)
    num("floor", goo.floor)
    num("wave", goo.wave)
    num("speed", goo.speed)
    num("inset", goo.inset)
    return NodeKind.GOO
}

private fun WireNum.read(): Num? {
    value_?.let { return if (it.isFinite()) Num.Rest(it) else null }
    loop?.let { loop ->
        val keys = loop.keys.filter { it.isFinite() }
        if (keys.isEmpty()) return null
        val seconds = loop.seconds.takeIf { it.isFinite() && it != 0f } ?: DEFAULT_LOOP_S
        val ease = when (loop.ease) {
            Ease.EASE_LINEAR -> LoopEase.LINEAR
            Ease.EASE_STEP -> LoopEase.STEP
            Ease.EASE_UNSPECIFIED -> LoopEase.SMOOTH
        }
        return Num.Loop(keys, seconds.coerceAtLeast(MIN_LOOP_S), loop.phase.takeIf { it.isFinite() } ?: 0f, ease)
    }
    return span?.takeIf { it.from.isFinite() && it.to.isFinite() }?.let { Num.Span(it.from, it.to, it.start_ms, it.end_ms) }
}
