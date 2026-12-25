package app.fresence.client.tiles

import fresence.content.v1.Num
import fresence.content.v1.Scene
import fresence.content.v1.SceneGoo
import fresence.content.v1.SceneLine
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Tap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val CAP = 0.7f
private const val GLYPH = 0.8f
private const val SEEN = 0.05f

internal class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centreX get() = (left + right) / 2
    val centreY get() = (top + bottom) / 2

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    fun overlapX(other: Box) = min(right, other.right) - max(left, other.left)

    fun overlapY(other: Box) = min(bottom, other.bottom) - max(top, other.top)
}

internal class Affine(private val a: Float, private val b: Float, private val c: Float, private val d: Float, private val e: Float, private val f: Float) {
    fun then(x: Float, y: Float, degrees: Float, scale: Float): Affine {
        val turn = Math.toRadians(degrees.toDouble()).toFloat()
        val cos = cos(turn) * scale
        val sin = sin(turn) * scale
        return Affine(
            a * cos + c * sin,
            b * cos + d * sin,
            c * cos - a * sin,
            d * cos - b * sin,
            a * x + c * y + e,
            b * x + d * y + f,
        )
    }

    fun x(x: Float, y: Float) = a * x + c * y + e

    fun y(x: Float, y: Float) = b * x + d * y + f

    fun backX(x: Float, y: Float) = (d * (x - e) - c * (y - f)) / (a * d - b * c)

    fun backY(x: Float, y: Float) = (a * (y - f) - b * (x - e)) / (a * d - b * c)

    fun bounds(box: Box): Box {
        val xs = floatArrayOf(x(box.left, box.top), x(box.right, box.top), x(box.right, box.bottom), x(box.left, box.bottom))
        val ys = floatArrayOf(y(box.left, box.top), y(box.right, box.top), y(box.right, box.bottom), y(box.left, box.bottom))
        return Box(xs.min(), ys.min(), xs.max(), ys.max())
    }

    companion object {
        val none = Affine(1f, 0f, 0f, 1f, 0f, 0f)
    }
}

internal enum class Drawn { TEXT, ICON, SHAPE, PATH, LINE, GOO, LIQUID }

/** One leaf of a scene as it lies at rest, in the units of the tile. */
internal class Item(
    val name: String,
    val node: SceneNode,
    val kind: Drawn,
    val alpha: Float,
    val at: Affine,
    val own: Box,
    private val inside: (Float, Float) -> Boolean,
    private val clips: List<(Float, Float) -> Boolean>,
    val grouped: Boolean,
) {
    val box = at.bounds(own)

    val fill: String get() = if (kind == Drawn.SHAPE && node.fill.invisible()) node.shape?.stroke.orEmpty() else node.fill

    val written: String get() = node.text?.text ?: node.icon?.text.orEmpty()

    val isText get() = kind == Drawn.TEXT

    val isForm get() = kind != Drawn.TEXT && kind != Drawn.ICON

    fun covers(x: Float, y: Float): Boolean = box.contains(x, y) && clips.all { it(x, y) } && inside(at.backX(x, y), at.backY(x, y))

    /** Points spread evenly over the box it is drawn in. */
    fun samples(columns: Int = 8, rows: Int = 3): List<Pair<Float, Float>> = (0 until columns).flatMap { column ->
        (0 until rows).map { row ->
            val x = own.left + own.width * (column + 0.5f) / columns
            val y = own.top + own.height * (row + 0.5f) / rows
            at.x(x, y) to at.y(x, y)
        }
    }
}

internal fun Num?.rest(default: Float): Float = this?.let { it.value_ ?: it.loop?.keys?.firstOrNull() ?: it.span?.to ?: 0f } ?: default

internal fun String.invisible(): Boolean =
    isEmpty() || this == "none" || this == "transparent" || substringAfterLast('@', "1").toFloatOrNull()?.let { it < SEEN } == true

private val timeToken = Regex("""\{(until|since):\d+:(\w+)\}""")

internal fun shownText(text: String): String = timeToken.replace(text) {
    when (it.groupValues[2]) {
        "ms" -> "00:00"
        "hm" -> "0:00"
        else -> "00"
    }
}

/** The leaves of a scene that can be seen, back to front; `side` names which one in what is reported. */
internal fun Scene.items(side: String = ""): List<Item> {
    val found = mutableListOf<Item>()
    fun walk(nodes: List<SceneNode>, parent: Affine, alpha: Float, clips: List<(Float, Float) -> Boolean>, grouped: Boolean) {
        for (node in nodes) {
            val seen = alpha * node.alpha.rest(1f).coerceIn(0f, 1f)
            val scale = node.scale.rest(1f)
            if (seen < SEEN || abs(scale) < SEEN) continue
            val at = parent.then(node.x.rest(0f), node.y.rest(0f), node.rotate.rest(0f), scale)
            val cut = node.clip?.let { clips + clipOf(it, at, node.clip!!.out_) } ?: clips
            val group = node.group
            if (group != null) {
                walk(group.children, at, seen, cut, true)
            } else {
                leaf(node, node.id + side, at, seen, cut, grouped)?.let(found::add)
            }
        }
    }
    walk(nodes, Affine.none, 1f, emptyList(), false)
    return found
}

private fun Scene.clipOf(clip: SceneNode, parent: Affine, out: Boolean): (Float, Float) -> Boolean {
    val at = parent.then(clip.x.rest(0f), clip.y.rest(0f), clip.rotate.rest(0f), clip.scale.rest(1f))
    val (_, inside) = outline(clip.copy(fill = "#000000")) ?: return { _, _ -> true }
    return { x, y -> inside(at.backX(x, y), at.backY(x, y)) != out }
}

internal fun Scene.taps(): List<Tap> {
    fun walk(nodes: List<SceneNode>): List<Tap> = nodes.flatMap { listOfNotNull(it.tap) + walk(it.group?.children.orEmpty()) }
    return listOfNotNull(tap) + walk(nodes) + walk(back?.nodes.orEmpty())
}

fun tapBoxes(scene: Scene): Map<String, List<Float>> = scene.targets().associate { (id, box) -> id to listOf(box.left, box.top, box.right, box.bottom) }

/** The nodes that take a tap, each with the box of all it holds, painted or not. */
internal fun Scene.targets(side: String = ""): List<Pair<String, Box>> {
    val found = mutableListOf<Pair<String, Box>>()
    fun walk(nodes: List<SceneNode>, parent: Affine): List<Box> = nodes.flatMap { node ->
        val at = parent.then(node.x.rest(0f), node.y.rest(0f), node.rotate.rest(0f), node.scale.rest(1f))
        val boxes = node.group?.let { walk(it.children, at) } ?: listOfNotNull(outline(node)?.let { at.bounds(it.first) })
        if (node.tap != null && boxes.isNotEmpty()) {
            val whole = Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
            found += node.id + side to whole
        }
        boxes
    }
    walk(nodes, Affine.none)
    return found
}

private fun Scene.leaf(node: SceneNode, name: String, at: Affine, alpha: Float, clips: List<(Float, Float) -> Boolean>, grouped: Boolean): Item? {
    val kind = when {
        node.text != null -> Drawn.TEXT
        node.icon != null -> Drawn.ICON
        node.shape != null -> Drawn.SHAPE
        node.path != null -> Drawn.PATH
        node.line != null -> Drawn.LINE
        node.goo != null -> Drawn.GOO
        node.liquid != null -> Drawn.LIQUID
        else -> return null
    }
    val stroked = kind == Drawn.SHAPE && node.shape?.stroke?.invisible() == false
    if (kind != Drawn.TEXT && kind != Drawn.ICON && node.fill.invisible() && !stroked) return null
    val (own, inside) = outline(node) ?: return null
    return Item(name, node, kind, alpha, at, own, inside, clips, grouped)
}

private typealias Outline = Pair<Box, (Float, Float) -> Boolean>

private fun rectangle(box: Box): Outline = box to box::contains

/** The box of a node around its own zero and whether a point of that space is painted. */
private fun Scene.outline(node: SceneNode): Outline? {
    node.text?.let { return outline(it) }
    node.icon?.let { return iconOutline(it) }
    node.shape?.let { return outline(it, hollow = node.fill.invisible()) }
    node.path?.let { return pathBox(it.d)?.let(::rectangle) }
    node.line?.let { return outline(it) }
    node.goo?.let { return outline(it) }
    return node.liquid?.let { rectangle(Box(0f, it.level.rest(height / 2), width, height)) }
}

private fun outline(text: SceneText): Outline? {
    val shown = shownText(text.text)
    if (shown.isBlank()) return null
    val asked = text.size.rest(16f)
    val natural = TileTextWidths.widthOf(shown, text.face) * asked
    val room = text.max_w?.rest(0f)
    val size = if (room != null && natural > room) asked * room / natural else asked
    val width = min(natural, room ?: natural)
    val left = when (text.align) {
        "center" -> -width / 2
        "end" -> -width
        else -> 0f
    }
    val top = when (text.base) {
        "top" -> 0f
        "mid" -> -size * CAP / 2
        else -> -size * CAP
    }
    return rectangle(Box(left, top, left + width, top + size * CAP))
}

private fun iconOutline(icon: SceneText): Outline {
    val half = icon.size.rest(16f) * GLYPH / 2
    return rectangle(Box(-half, -half, half, half))
}

private fun outline(shape: SceneShape, hollow: Boolean): Outline {
    val w = shape.w.rest(40f)
    val h = shape.h?.rest(w) ?: w
    val parts = shape.shape.split(':')
    val ratio = if (parts[0] == "round") parts.getOrNull(1)?.toFloatOrNull()?.takeIf { it > 0f } ?: 1f else 1f
    val halfW = w / 2 * min(ratio, 1f)
    val halfH = h / 2 * min(1f / ratio, 1f)
    val box = Box(-halfW, -halfH, halfW, halfH)
    val square = parts[0] == "round" || parts[0] == "square" || parts[0] == "pixelcircle" || parts[0].startsWith("M")
    val line = shape.width?.rest(2f) ?: 2f
    return box to { x, y ->
        val reach = hypot(x / max(halfW, 0.1f), y / max(halfH, 0.1f))
        val filled = if (square) box.contains(x, y) else reach <= 1f
        if (!hollow) filled else abs(reach - 1f) * min(halfW, halfH) <= line / 2
    }
}

private fun outline(line: SceneLine): Outline? {
    val points = line.points.chunked(2).filter { it.size == 2 && it.all(Float::isFinite) }
    if (points.size < 2) return null
    val xs = points.map { it[0] }
    val ys = points.map { it[1] }
    val floor = line.floor?.rest(0f)
    if (floor != null) return rectangle(Box(xs.min(), min(ys.min(), floor), xs.max(), max(ys.max(), floor)))
    val first = line.width?.rest(4f) ?: 4f
    val half = max(first, line.width2?.rest(first) ?: first) / 2
    return Box(xs.min() - half, ys.min() - half, xs.max() + half, ys.max() + half) to { x, y ->
        points.zipWithNext().any { (a, b) -> distance(x, y, a, b) <= half }
    }
}

private fun Scene.outline(goo: SceneGoo): Outline? {
    val blobs = goo.blobs.chunked(3).filter { it.size == 3 }.map { blob -> blob.map { it.rest(0f) } }
    val floor = goo.floor?.rest(height)
    val boxes = blobs.map { (x, y, r) -> Box(x - r, y - r, x + r, y + r) } + listOfNotNull(floor?.let { Box(0f, it, width, height) })
    if (boxes.isEmpty()) return null
    val all = Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    return all to { x, y -> blobs.any { (bx, by, r) -> hypot(x - bx, y - by) <= r } || (floor != null && y >= floor) }
}

private fun distance(x: Float, y: Float, a: List<Float>, b: List<Float>): Float {
    val dx = b[0] - a[0]
    val dy = b[1] - a[1]
    val long = dx * dx + dy * dy
    val share = if (long == 0f) 0f else (((x - a[0]) * dx + (y - a[1]) * dy) / long).coerceIn(0f, 1f)
    return hypot(x - a[0] - dx * share, y - a[1] - dy * share)
}

private val pathToken = Regex("""[A-Za-z]|-?(\d+\.?\d*|\.\d+)([eE]-?\d+)?""")

private fun arity(command: Char): Int = when (command.uppercaseChar()) {
    'H', 'V' -> 1
    'M', 'L', 'T' -> 2
    'S', 'Q' -> 4
    'C' -> 6
    'A' -> 7
    else -> 0
}

/** The bounds of SVG path data, control points included. */
private fun pathBox(data: String): Box? {
    val tokens = pathToken.findAll(data).map { it.value }.toList()
    val pen = Pen()
    var command = 'M'
    var index = 0
    while (index < tokens.size) {
        if (tokens[index][0].isLetter()) command = tokens[index++][0]
        val count = arity(command)
        if (count == 0) continue
        if (index + count > tokens.size) break
        pen.draw(command, tokens.subList(index, index + count).map { it.toFloatOrNull() ?: return null })
        index += count
    }
    return pen.box()
}

private class Pen {
    private val xs = mutableListOf<Float>()
    private val ys = mutableListOf<Float>()
    private var x = 0f
    private var y = 0f

    fun draw(command: Char, values: List<Float>) {
        val baseX = if (command.isLowerCase()) x else 0f
        val baseY = if (command.isLowerCase()) y else 0f
        when (command.uppercaseChar()) {
            'H' -> x = baseX + values[0]

            'V' -> y = baseY + values[0]

            'A' -> {
                x = baseX + values[5]
                y = baseY + values[6]
            }

            else -> {
                for (i in values.indices step 2) {
                    xs += baseX + values[i]
                    ys += baseY + values[i + 1]
                }
                x = baseX + values[values.size - 2]
                y = baseY + values[values.size - 1]
            }
        }
        xs += x
        ys += y
    }

    fun box(): Box? = if (xs.isEmpty()) null else Box(xs.min(), ys.min(), xs.max(), ys.max())
}
