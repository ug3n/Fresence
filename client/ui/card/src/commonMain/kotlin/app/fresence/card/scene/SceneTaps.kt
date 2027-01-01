package app.fresence.card.scene

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LaunchedAfter
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberPressDepth
import fresence.content.v1.Tap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.seconds

private val BackStays = 6.seconds

@Stable
internal class SceneSide {
    var turned by mutableStateOf(false)
        private set
    var held by mutableStateOf(false)
        private set
    var touches by mutableIntStateOf(0)
        private set

    fun face(scene: Scene): Scene = scene.back?.takeIf { turned } ?: scene

    fun turn() {
        turned = !turned
        touches++
    }

    fun front() {
        turned = false
    }

    fun touch(down: Boolean) {
        held = down
        touches++
    }
}

@Composable
internal fun rememberSceneSide(shown: Boolean, turns: Boolean): SceneSide {
    val side = remember { SceneSide() }
    LaunchedEffect(side, shown, turns) { if (!shown || !turns) side.front() }
    LaunchedAfter(BackStays.takeIf { side.turned && !side.held }, side, side.touches) { side.front() }
    return side
}

internal fun Modifier.countsTouches(side: SceneSide): Modifier = pointerInput(side) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        side.touch(down = true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            side.touch(down = false)
        }
    }
}

interface TileActs {
    fun allows(tile: String): Boolean

    fun act(tile: String, tap: Tap)

    fun act(tile: String, tap: Tap, spot: TileSpot) = act(tile, tap)

    /** The next touches of a series belong to the tile, also where its scene no longer takes any. */
    fun inSeries(tile: String): Boolean = false

    /** Whether [tap] does anything for this viewer; a tap that does not stays the card's. */
    fun takes(tap: Tap): Boolean = true

    /** Opens the address of a tap through [open], now or after an answer. */
    fun opens(spot: TileSpot, address: String, open: (String) -> Unit) = open(address)
}

/** Where a tapped tile stands in the root, and the colour of its plate. */
class TileSpot(val bounds: Rect, val plate: Color)

internal const val WHOLE_TILE = ""

private const val GLYPH = 0.8f
private const val STILL_PRESS_ALPHA = 0.16f
private val LeastTarget = 48.dp

/** [box] is in scene units at rest; [texts] are what the node shows. */
class TapTarget(val id: String, val tap: Tap, val box: Rect, val pivot: Offset, val texts: List<String>)

/** The nodes of this side that take a tap, parents before what they hold. */
fun Scene.tapTargets(measure: (text: String, face: String) -> Float, wallMs: Long): List<TapTarget> {
    val time = SceneTime(wallMs = wallMs)
    val found = mutableListOf<TapTarget>()

    fun boxes(node: SceneNode, parent: (Offset) -> Offset): List<Rect> {
        val at = node.placed(parent)
        if (node.kind == NodeKind.GROUP) return node.children.flatMap { boxes(it, at) }
        return listOfNotNull(node.bounds(this, measure, time)?.mapped(at))
    }

    fun walk(nodes: List<SceneNode>, parent: (Offset) -> Offset) {
        for (node in nodes) {
            val tap = node.tap
            val whole = tap?.let { boxes(node, parent).union() }
            if (tap != null && whole != null) {
                val pivot = boxes(node) { it }.union()?.center ?: Offset.Zero
                found += TapTarget(node.id, tap, whole, pivot, node.shownTexts(time))
            }
            walk(node.children, node.placed(parent))
        }
    }
    walk(nodes) { it }
    return found
}

/** Every act this side offers, that of the whole tile among them. */
fun Scene.taps(): List<Tap> {
    fun of(node: SceneNode): List<Tap> = listOfNotNull(node.tap) + node.children.flatMap(::of)
    return listOfNotNull(tap) + nodes.flatMap(::of)
}

private fun List<Rect>.union(): Rect? = reduceOrNull { a, b -> Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom)) }

/** At least [least] on each side around the centre of [node], moved to lie inside [tile]. */
internal fun hitBox(node: Rect, least: Float, tile: Size): Rect {
    val width = max(node.width, least).coerceAtMost(tile.width)
    val height = max(node.height, least).coerceAtMost(tile.height)
    val left = (node.center.x - width / 2).coerceIn(0f, tile.width - width)
    val top = (node.center.y - height / 2).coerceIn(0f, tile.height - height)
    return Rect(left, top, left + width, top + height)
}

private fun SceneNode.shownTexts(time: SceneTime): List<String> =
    listOfNotNull(words["text"].takeIf { kind == NodeKind.TEXT }?.let { filled(it, time) }) + children.flatMap { it.shownTexts(time) }

private fun Num.resting(): Float = when (this) {
    is Num.Rest -> value
    is Num.Loop -> keys.first()
    is Num.Span -> to
}

private fun SceneNode.rest(key: String, default: Float): Float = nums[key]?.resting() ?: default

private fun SceneNode.placed(parent: (Offset) -> Offset): (Offset) -> Offset {
    val x = rest("x", 0f)
    val y = rest("y", 0f)
    val scale = rest("scale", 1f)
    val turn = rest("rotate", 0f) * PI.toFloat() / 180f
    val cos = cos(turn) * scale
    val sin = sin(turn) * scale
    return { parent(Offset(x + it.x * cos - it.y * sin, y + it.x * sin + it.y * cos)) }
}

private fun Rect.mapped(at: (Offset) -> Offset): Rect {
    val corners = listOf(at(topLeft), at(topRight), at(bottomRight), at(bottomLeft))
    return Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
}

private fun SceneNode.bounds(scene: Scene, measure: (String, String) -> Float, time: SceneTime): Rect? = when (kind) {
    NodeKind.GROUP -> null

    NodeKind.TEXT -> textBounds(measure, time)

    NodeKind.ICON -> (rest("size", 16f) * GLYPH / 2).let { Rect(-it, -it, it, it) }

    NodeKind.SHAPE -> shapeBounds()

    NodeKind.PICTURE -> pictureBox(rest("w", 40f), rest("h", rest("w", 40f)))

    NodeKind.PATH -> words["d"]?.let { PathParser().parsePathString(it).toPath().getBounds() }

    NodeKind.LINE -> lineBounds()

    NodeKind.GOO -> gooBounds(scene)

    NodeKind.LIQUID -> Rect(0f, rest("level", scene.height / 2), scene.width, scene.height)
}

private fun pictureBox(width: Float, height: Float): Rect = Rect(-width / 2, -height / 2, width / 2, height / 2)

private fun SceneNode.textBounds(measure: (String, String) -> Float, time: SceneTime): Rect? {
    val shown = filled(words["text"].orEmpty(), time)
    val advance = measure(shown, words["face"] ?: "strong")
    return textBox(shown, advance, rest("size", 16f), nums["maxW"]?.resting(), words["align"], words["base"], lines, lineHeight)
}

/** [advance] is the width of [shown] at size 1. */
internal fun textBox(shown: String, advance: Float, asked: Float, room: Float?, align: String?, base: String?, lines: Int, lineHeight: Float? = null): Rect? {
    if (shown.isBlank()) return null
    val natural = advance * asked
    val over = room != null && natural > room
    val size = if (over && lines == 0) asked * room / natural else asked
    val below = if (over && lines > 1) (lineHeight ?: (size * LINE_PITCH)) * (lines - 1) else 0f
    val width = min(natural, room ?: natural)
    val left = when (align) {
        "center" -> -width / 2
        "end" -> -width
        else -> 0f
    }
    val top = when (base) {
        "top" -> 0f
        "mid" -> -size * CAP / 2
        else -> -size * CAP
    }
    return Rect(left, top, left + width, top + size * CAP + below)
}

private fun SceneNode.shapeBounds(): Rect {
    val w = rest("w", 40f)
    val h = rest("h", w)
    val parts = (words["shape"] ?: "").split(':')
    val ratio = if (parts[0] == "round") parts.getOrNull(1)?.toFloatOrNull()?.takeIf { it > 0f } ?: 1f else 1f
    val halfW = w / 2 * min(ratio, 1f)
    val halfH = h / 2 * min(1f / ratio, 1f)
    return Rect(-halfW, -halfH, halfW, halfH)
}

private fun SceneNode.lineBounds(): Rect? {
    val points = lists["points"].orEmpty().map { it.resting() }.chunked(2).filter { it.size == 2 }
    if (points.size < 2) return null
    val xs = points.map { it[0] }
    val ys = points.map { it[1] }
    val floor = nums["floor"]?.resting()
    if (floor != null) return Rect(xs.min(), min(ys.min(), floor), xs.max(), max(ys.max(), floor))
    val first = rest("width", 4f)
    val half = max(first, rest("width2", first)) / 2
    return Rect(xs.min() - half, ys.min() - half, xs.max() + half, ys.max() + half)
}

private fun SceneNode.gooBounds(scene: Scene): Rect? {
    val blobs = lists["blobs"].orEmpty().map { it.resting() }.chunked(3).filter { it.size == 3 }
    val floor = nums["floor"]?.resting()
    val boxes = blobs.map { (x, y, r) -> Rect(x - r, y - r, x + r, y + r) } +
        listOfNotNull(floor?.let { Rect(0f, it, scene.width, scene.height) })
    return boxes.union()
}

internal typealias Presses = SnapshotStateMap<String, State<Float>>

internal class Press(val depth: Float, val pivot: Offset, val width: Float)

/** [tint] replaces the shrink where motion is off. */
internal class Pressing(val of: (id: String) -> Press?, val tint: Color?)

internal class SceneButton(val target: TapTarget?, val spoken: String, val onClick: () -> Unit) {
    val id: String get() = target?.id ?: WHOLE_TILE
}

/** The drawing of [face] under its buttons; [read] is called in the draw scope to follow the player. A [side] makes the tile turn. */
@Composable
internal fun SceneFace(
    face: Scene,
    side: SceneSide?,
    player: ScenePlayer,
    texts: SceneTexts,
    moving: Boolean,
    words: (Scene) -> String,
    onTap: ((Tap) -> Unit)?,
    takes: (Tap) -> Boolean,
    wallMs: () -> Long,
    read: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttons = rememberButtons(face, side, texts, words, onTap, takes, wallMs)
    val presses: Presses = remember { mutableStateMapOf() }
    val tint = if (moving) null else MaterialTheme.colorScheme.onSurface.copy(alpha = STILL_PRESS_ALPHA)
    Layout(
        content = { buttons.forEach { button -> key(button.id) { SceneButton(button, presses) } } },
        modifier = modifier
            .then(if (side != null) Modifier.countsTouches(side) else Modifier)
            .drawsScene(player, read) { pressing(face, buttons, presses, tint) },
    ) { measurables, constraints ->
        val width = if (constraints.hasFixedWidth) constraints.maxWidth else constraints.minWidth
        val height = if (constraints.hasFixedHeight) constraints.maxHeight else constraints.minHeight
        val tile = Size(width.toFloat(), height.toFloat())
        val placed = measurables.map { measurable ->
            val area = (measurable.layoutId as SceneButton).area(face, tile, LeastTarget.toPx())
            measurable.measure(Constraints.fixed(area.width.roundToInt(), area.height.roundToInt())) to area
        }
        layout(width, height) { placed.forEach { (button, area) -> button.place(area.left.roundToInt(), area.top.roundToInt()) } }
    }
}

@Composable
private fun rememberButtons(
    face: Scene,
    side: SceneSide?,
    texts: SceneTexts,
    words: (Scene) -> String,
    onTap: ((Tap) -> Unit)?,
    takes: (Tap) -> Boolean,
    wallMs: () -> Long,
): List<SceneButton> {
    val act by rememberUpdatedState(onTap)
    val acting = onTap != null
    return remember(face, side, acting, words, texts, takes) {
        if (!acting && side == null) return@remember emptyList()
        val said = words(face)
        val whole = if (side != null) {
            SceneButton(null, said) { side.turn() }
        } else {
            face.tap?.takeIf(takes)?.let { tap -> SceneButton(null, said) { act?.invoke(tap) } }
        }
        val targets = if (acting) face.tapTargets(texts::widthOf, wallMs()).filter { takes(it.tap) } else emptyList()
        listOfNotNull(whole) + targets.map { target ->
            SceneButton(target, target.texts.joinToString(", ").ifEmpty { said }) { act?.invoke(target.tap) }
        }
    }
}

private fun SceneButton.area(scene: Scene, tile: Size, least: Float): Rect {
    val box = target?.box ?: return Rect(Offset.Zero, tile)
    val unit = min(tile.width / scene.width, tile.height / scene.height)
    val origin = Offset((tile.width - scene.width * unit) / 2, (tile.height - scene.height * unit) / 2)
    return hitBox(Rect(box.topLeft * unit + origin, box.bottomRight * unit + origin), least, tile)
}

private fun pressing(scene: Scene, buttons: List<SceneButton>, presses: Presses, tint: Color?) = Pressing(
    of = { id ->
        val depth = presses[id]?.value ?: 0f
        val button = if (depth > 0f) buttons.firstOrNull { it.id == id } else null
        button?.let {
            val target = it.target
            Press(depth, target?.pivot ?: Offset(scene.width / 2, scene.height / 2), target?.box?.width ?: scene.width)
        }
    },
    tint = tint,
)

@Composable
private fun SceneButton(button: SceneButton, presses: Presses) {
    val interactions = remember { MutableInteractionSource() }
    val depth = rememberPressDepth(interactions)
    val id = button.id
    DisposableEffect(presses, id) {
        presses[id] = depth
        onDispose { presses.remove(id) }
    }
    val click = rememberUpdatedState(button.onClick)
    Box(
        Modifier.layoutId(button)
            .pressable(interactionSource = interactions, indication = null) { click.value() }
            .semantics { contentDescription = button.spoken },
    )
}
