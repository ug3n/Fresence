package app.fresence.ui.feedback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.resources.action_close
import app.fresence.ui.avatar.initial
import app.fresence.ui.offer.framed
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.feedback_arrow
import app.fresence.ui.resources.feedback_frame
import app.fresence.ui.resources.feedback_hide
import app.fresence.ui.resources.feedback_mark
import app.fresence.ui.resources.feedback_screenshot
import app.fresence.uikit.Button
import app.fresence.uikit.IconButton
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.position
import app.fresence.uikit.reportsUserActed
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.scroll.wheelNotches
import app.fresence.uikit.tileAt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import app.fresence.card.resources.Res as CardRes

private val Ink = Color(0xFFFF3B30)
private const val PEN_FRACTION = 1f / 110
private const val HATCH_FRACTION = 1f / 60
private const val ARROW_HEAD_STROKES = 4.5f
private const val ARROW_HEAD_ANGLE = 0.5f
private const val TILE_HINT_ALPHA = 0.45f
private const val MAX_ZOOM = 5f
private const val WHEEL_ZOOM_STEP = 1.15f
private val HatchBase = Color(0xFF2A2A31)
private val HatchStripe = Color(0xFF3A3A43)
private val LABELED_TOOLS_WIDTH = 600.dp

sealed interface ScreenshotMark {
    data class Line(val points: List<Offset>) : ScreenshotMark
    data class Cover(val from: Offset, val to: Offset) : ScreenshotMark
    data class Frame(val from: Offset, val to: Offset, val tile: Int? = null) : ScreenshotMark
    data class Arrow(val from: Offset, val to: Offset) : ScreenshotMark
}

enum class MarkupTool { PEN, FRAME, ARROW, COVER }

class MarkedScreenshot(val image: ImageBitmap, val marks: List<ScreenshotMark>)

fun pointedTiles(marks: List<ScreenshotMark>, tiles: List<InspectedTile>): Set<Int> = marks.mapNotNullTo(mutableSetOf()) { mark ->
    when (mark) {
        is ScreenshotMark.Frame -> mark.tile ?: tiles.tileAt(rectOf(mark.from, mark.to).center)
        is ScreenshotMark.Arrow -> tiles.tileAt(mark.to)
        is ScreenshotMark.Line -> tiles.tileAt(boundsOf(mark.points).center)
        is ScreenshotMark.Cover -> null
    }
}

fun othersCovered(tiles: List<InspectedTile>): List<ScreenshotMark> =
    tiles.filter { it.own == false }.map { ScreenshotMark.Cover(it.rect.topLeft, it.rect.bottomRight) }

suspend fun GraphicsLayer.marked(screenshot: ImageBitmap, marks: List<ScreenshotMark>, density: Density): MarkedScreenshot {
    record(density, LayoutDirection.Ltr, IntSize(screenshot.width, screenshot.height)) { drawMarked(screenshot, marks) }
    return MarkedScreenshot(toImageBitmap(), marks)
}

private fun rectOf(from: Offset, to: Offset) = Rect(minOf(from.x, to.x), minOf(from.y, to.y), maxOf(from.x, to.x), maxOf(from.y, to.y))

private fun boundsOf(points: List<Offset>) = Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })

private fun MarkupTool.startAt(at: Offset): ScreenshotMark = when (this) {
    MarkupTool.PEN -> ScreenshotMark.Line(listOf(at))
    MarkupTool.FRAME -> ScreenshotMark.Frame(at, at)
    MarkupTool.ARROW -> ScreenshotMark.Arrow(at, at)
    MarkupTool.COVER -> ScreenshotMark.Cover(at, at)
}

private fun ScreenshotMark.extendedTo(at: Offset): ScreenshotMark = when (this) {
    is ScreenshotMark.Line -> copy(points = points + at)
    is ScreenshotMark.Cover -> copy(to = at)
    is ScreenshotMark.Frame -> copy(to = at)
    is ScreenshotMark.Arrow -> copy(to = at)
}

private class Zoom {
    var scale by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var view = Size.Zero

    fun by(factor: Float, around: Offset) {
        val next = (scale * factor).coerceIn(1f, MAX_ZOOM)
        pan = around - (around - pan) * (next / scale)
        scale = next
        move(Offset.Zero)
    }

    fun move(by: Offset) {
        val minX = view.width - view.width * scale
        val minY = view.height - view.height * scale
        pan = Offset((pan.x + by.x).coerceIn(minX, 0f), (pan.y + by.y).coerceIn(minY, 0f))
    }

    fun toContent(at: Offset): Offset = (at - pan) / scale
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun ScreenshotMarkup(
    screenshot: ImageBitmap,
    initial: List<ScreenshotMark>,
    onDone: (MarkedScreenshot) -> Unit,
    onClose: () -> Unit,
    initialTool: MarkupTool = MarkupTool.PEN,
    tiles: List<InspectedTile> = emptyList(),
) {
    val marks = remember { initial.toMutableStateList() }
    var tool by remember { mutableStateOf(initialTool) }
    val zoom = remember { Zoom() }
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) { keys.requestFocus() }
    fun undo() {
        if (marks.isNotEmpty()) marks.removeAt(marks.lastIndex)
    }
    fun frameTile(at: Offset) {
        val index = tiles.tileAt(at) ?: return
        val framed = marks.indexOfFirst { it is ScreenshotMark.Frame && it.tile == index }
        if (framed >= 0) {
            marks.removeAt(framed)
        } else {
            val rect = tiles[index].rect
            marks += ScreenshotMark.Frame(rect.topLeft, rect.bottomRight, index)
        }
    }
    Surface(
        Modifier.fillMaxSize().reportsUserActed().focusRequester(keys).focusable().onKeyEvent { event ->
            event.isUndo().also { if (it) undo() }
        },
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard).padding(top = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val close = stringResource(CardRes.string.action_close)
                Tooltip(close) {
                    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) { Symbol("close", contentDescription = close) }
                }
                Text(stringResource(Res.string.feedback_screenshot), Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier.aspectRatio(screenshot.width.toFloat() / screenshot.height).clip(shape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .onSizeChanged { zoom.view = it.toSize() }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type != PointerEventType.Scroll) continue
                                    val change = event.changes.first()
                                    zoom.by(WHEEL_ZOOM_STEP.pow(-change.wheelNotches.y), change.position)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                        .pointerInput(tool, screenshot, tiles) {
                            val toImage = screenshot.width / size.width.toFloat()
                            fun Offset.inImage(): Offset {
                                val content = zoom.toContent(this) * toImage
                                return Offset(content.x.coerceIn(0f, screenshot.width.toFloat()), content.y.coerceIn(0f, screenshot.height.toFloat()))
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val slop = if (down.type == PointerType.Touch || tool == MarkupTool.FRAME) viewConfiguration.touchSlop else 0f
                                var drawing: Int? = null
                                var transforming = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size > 1 || transforming) {
                                        if (!transforming) drawing?.let { marks.removeAt(it) }
                                        drawing = null
                                        transforming = true
                                        zoom.by(event.calculateZoom(), event.calculateCentroid())
                                        zoom.move(event.calculatePan())
                                        event.changes.forEach { it.consume() }
                                        continue
                                    }
                                    val change = pressed.firstOrNull { it.id == down.id } ?: continue
                                    if (drawing == null && (change.position - down.position).getDistance() <= slop) continue
                                    change.consume()
                                    val index = drawing ?: marks.size.also { marks += tool.startAt(down.position.inImage()) }
                                    drawing = index
                                    marks[index] = marks[index].extendedTo(change.position.inImage())
                                }
                                if (drawing == null && !transforming && tool == MarkupTool.FRAME) frameTile(down.position.inImage())
                            }
                        },
                ) {
                    MarkedImage(
                        screenshot,
                        marks,
                        tiles.takeIf { tool == MarkupTool.FRAME }.orEmpty(),
                        Modifier.fillMaxSize().graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = zoom.scale
                            scaleY = zoom.scale
                            translationX = zoom.pan.x
                            translationY = zoom.pan.y
                        },
                    )
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                val labeled = maxWidth >= LABELED_TOOLS_WIDTH
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (labeled) 8.dp else 0.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val undo = stringResource(Res.string.action_undo)
                    Tooltip(undo) {
                        IconButton(onClick = { undo() }, enabled = marks.isNotEmpty(), shapes = IconButtonDefaults.shapes()) {
                            Symbol("undo", contentDescription = undo)
                        }
                    }
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.padding(if (labeled) 6.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(if (labeled) 6.dp else 2.dp)) {
                            ToolButton("draw", stringResource(Res.string.feedback_mark), labeled, tool == MarkupTool.PEN, onClick = { tool = MarkupTool.PEN })
                            ToolButton("highlight_alt", stringResource(Res.string.feedback_frame), labeled, tool == MarkupTool.FRAME, onClick = {
                                tool =
                                    MarkupTool.FRAME
                            })
                            ToolButton("arrow_outward", stringResource(Res.string.feedback_arrow), labeled, tool == MarkupTool.ARROW, onClick = {
                                tool =
                                    MarkupTool.ARROW
                            })
                            ToolButton("visibility_off", stringResource(Res.string.feedback_hide), labeled, tool == MarkupTool.COVER, onClick = {
                                tool =
                                    MarkupTool.COVER
                            })
                        }
                    }
                    Button(onClick = {
                        scope.launch { onDone(layer.marked(screenshot, marks.toList(), density)) }
                    }, shapes = ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = if (labeled) 24.dp else 16.dp, vertical = 8.dp)) {
                        Text(stringResource(Res.string.action_done), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun ToolButton(icon: String, label: String, labeled: Boolean, selected: Boolean, onClick: () -> Unit) = PressSurface(
    onClick = onClick,
    shape = CircleShape,
    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        Modifier.padding(horizontal = if (labeled) 16.dp else 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(icon, size = 20.dp, contentDescription = label.takeUnless { labeled })
        if (labeled) Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun MarkedImage(screenshot: ImageBitmap, marks: List<ScreenshotMark>, tiles: List<InspectedTile>, modifier: Modifier) = Box(modifier) {
    Image(screenshot, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    Canvas(Modifier.fillMaxSize()) {
        val toView = size.width / screenshot.width
        scale(toView, toView, pivot = Offset.Zero) {
            drawTileHints(tiles, screenshot.width)
            drawMarks(marks, screenshot.width)
        }
    }
}

private fun DrawScope.drawMarked(screenshot: ImageBitmap, marks: List<ScreenshotMark>) {
    drawImage(screenshot)
    drawMarks(marks, screenshot.width)
}

private fun DrawScope.drawTileHints(tiles: List<InspectedTile>, imageWidth: Int) {
    val width = imageWidth * PEN_FRACTION / 2
    val dash = PathEffect.dashPathEffect(floatArrayOf(width * 3, width * 3))
    tiles.forEach { tile ->
        drawRoundRect(Ink.copy(alpha = TILE_HINT_ALPHA), tile.rect.topLeft, tile.rect.size, CornerRadius(width * 4), Stroke(width, pathEffect = dash))
    }
}

private fun DrawScope.drawMarks(marks: List<ScreenshotMark>, imageWidth: Int) = marks.forEach { mark ->
    val width = imageWidth * PEN_FRACTION
    val pen = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (mark) {
        is ScreenshotMark.Cover -> drawHatch(rectOf(mark.from, mark.to), imageWidth * HATCH_FRACTION)
        is ScreenshotMark.Line -> drawPath(
            Path().apply {
                moveTo(mark.points.first().x, mark.points.first().y)
                mark.points.drop(1).forEach { lineTo(it.x, it.y) }
            },
            Ink,
            style = pen,
        )
        is ScreenshotMark.Frame -> {
            val rect = rectOf(mark.from, mark.to).let { if (mark.tile != null) it.inflate(width) else it }
            drawRoundRect(Ink, rect.topLeft, rect.size, CornerRadius(width * 2), pen)
        }
        is ScreenshotMark.Arrow -> drawPath(arrow(mark.from, mark.to, width * ARROW_HEAD_STROKES), Ink, style = pen)
    }
}

private fun arrow(from: Offset, to: Offset, head: Float): Path = Path().apply {
    moveTo(from.x, from.y)
    lineTo(to.x, to.y)
    val back = atan2(from.y - to.y, from.x - to.x)
    listOf(back - ARROW_HEAD_ANGLE, back + ARROW_HEAD_ANGLE).forEach { angle ->
        moveTo(to.x, to.y)
        lineTo(to.x + head * cos(angle), to.y + head * sin(angle))
    }
}

private fun DrawScope.drawHatch(rect: Rect, step: Float) {
    val pastCorners = rect.inflate(step / 3)
    clipPath(Path().apply { addRoundRect(RoundRect(pastCorners, CornerRadius(step))) }) {
        drawRect(HatchBase, pastCorners.topLeft, pastCorners.size)
        var x = pastCorners.left - pastCorners.height
        while (x < pastCorners.right) {
            drawLine(HatchStripe, Offset(x, pastCorners.bottom), Offset(x + pastCorners.height, pastCorners.top), strokeWidth = step / 2.4f)
            x += step
        }
    }
}

private fun KeyEvent.isUndo(): Boolean = type == KeyEventType.KeyDown && key == Key.Z && (isCtrlPressed || isMetaPressed) && !isShiftPressed
