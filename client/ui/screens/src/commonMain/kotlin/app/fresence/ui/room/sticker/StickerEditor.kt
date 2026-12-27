package app.fresence.ui.room.sticker

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.STICKER_INSET
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.drawStroke
import app.fresence.card.sticker.paperInk
import app.fresence.card.sticker.paperShadow
import app.fresence.card.sticker.paperShadowAlpha
import app.fresence.card.sticker.stickerShape
import app.fresence.model.GridPoint
import app.fresence.model.STICKER_GRID
import app.fresence.model.Stroke
import app.fresence.model.StrokeGrid
import app.fresence.ui.input.SystemGestureExclusionLimit
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.sticker_eraser
import app.fresence.ui.resources.sticker_full
import app.fresence.ui.resources.sticker_ink_black
import app.fresence.ui.resources.sticker_ink_blue
import app.fresence.ui.resources.sticker_ink_green
import app.fresence.ui.resources.sticker_ink_red
import app.fresence.ui.resources.sticker_line_width
import app.fresence.ui.resources.sticker_next_paper
import app.fresence.ui.resources.sticker_paper_blue
import app.fresence.ui.resources.sticker_paper_green
import app.fresence.ui.resources.sticker_paper_pink
import app.fresence.ui.resources.sticker_paper_yellow
import app.fresence.ui.resources.sticker_pen
import app.fresence.ui.resources.sticker_remove_text
import app.fresence.ui.resources.sticker_resume
import app.fresence.ui.resources.sticker_shape_bauble
import app.fresence.ui.resources.sticker_shape_snowflake
import app.fresence.ui.resources.sticker_shape_star
import app.fresence.ui.resources.sticker_stick
import app.fresence.ui.resources.sticker_text
import app.fresence.ui.resources.sticker_turn_text
import app.fresence.ui.resources.sticker_width_broad
import app.fresence.ui.resources.sticker_width_fine
import app.fresence.ui.resources.sticker_width_medium
import app.fresence.uikit.Haptic
import app.fresence.uikit.cancelledUp
import app.fresence.uikit.dragUntilUp
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.loadString
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt

internal val EditorMaxWidth = 480.dp

internal val InkNames = mapOf(
    Ink.INK_BLACK to Res.string.sticker_ink_black,
    Ink.INK_BLUE to Res.string.sticker_ink_blue,
    Ink.INK_RED to Res.string.sticker_ink_red,
    Ink.INK_GREEN to Res.string.sticker_ink_green,
)

internal val PaperNames = mapOf(
    Paper.PAPER_YELLOW to Res.string.sticker_paper_yellow,
    Paper.PAPER_PINK to Res.string.sticker_paper_pink,
    Paper.PAPER_BLUE to Res.string.sticker_paper_blue,
    Paper.PAPER_GREEN to Res.string.sticker_paper_green,
)

internal val ShapeNames = mapOf(
    StickerShape.STICKER_SHAPE_SNOWFLAKE to Res.string.sticker_shape_snowflake,
    StickerShape.STICKER_SHAPE_STAR to Res.string.sticker_shape_star,
    StickerShape.STICKER_SHAPE_BAUBLE to Res.string.sticker_shape_bauble,
)

internal val WidthNames = listOf(Res.string.sticker_width_fine, Res.string.sticker_width_medium, Res.string.sticker_width_broad)

private val ShapePapers = mapOf(
    StickerShape.STICKER_SHAPE_SNOWFLAKE to Paper.PAPER_BLUE,
    StickerShape.STICKER_SHAPE_STAR to Paper.PAPER_YELLOW,
    StickerShape.STICKER_SHAPE_BAUBLE to Paper.PAPER_PINK,
)

internal class PaperKind(val paper: Paper, val shape: StickerShape = StickerShape.STICKER_SHAPE_UNSPECIFIED) {
    val name: StringResource get() = ShapeNames[shape] ?: PaperNames.getValue(paper)
}

internal fun paperKinds(shapes: List<StickerShape>): List<PaperKind> =
    StickerPapers.map { PaperKind(it) } + shapes.map { PaperKind(ShapePapers[it] ?: Paper.PAPER_YELLOW, it) }

private val EditorStrings = listOf(
    Res.string.sticker_full,
    Res.string.action_undo,
    Res.string.sticker_pen,
    Res.string.sticker_eraser,
    Res.string.sticker_text,
    Res.string.sticker_stick,
    Res.string.sticker_resume,
    Res.string.sticker_next_paper,
    Res.string.sticker_line_width,
    Res.string.sticker_remove_text,
    Res.string.sticker_turn_text,
) + WidthNames + InkNames.values + PaperNames.values + ShapeNames.values

suspend fun warmStickerEditorStrings() = withContext(Dispatchers.Default) {
    EditorStrings.forEach { loadString(it) }
}

internal fun Offset.toGrid(side: Float, within: IntRange = StrokeGrid): GridPoint {
    val inset = side * STICKER_INSET
    val span = side - 2 * inset
    return GridPoint(
        ((x - inset) / span * STICKER_GRID).roundToInt().coerceIn(within),
        ((y - inset) / span * STICKER_GRID).roundToInt().coerceIn(within),
    )
}

@Composable
fun BoxScope.StickerDraftLayers(draft: StickerDraft, onStick: suspend (StickerDraft, Sticker) -> Boolean, onClose: () -> Unit) {
    val haptics = rememberHaptics()
    val stick: suspend (StickerDraft, Sticker) -> Boolean = { from, sticker ->
        onStick(from, sticker).also { sent -> if (!sent) haptics.play(Haptic.SEND_FAILED) }
    }
    if (draft.inPlace) {
        StickerPlaceEditor(draft, stick, onClose)
    } else {
        StickerPhoneEditor(draft, stick, onClose)
    }
}

@Composable
internal fun FlyingPaper(draft: StickerDraft, flight: Flight) {
    val drawn = remember { flight.slot.size }
    val shadow = paperShadowAlpha()
    NotePaper(
        draft.art(),
        Modifier.offset { flight.rect.topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
            .graphicsLayer {
                rotationZ = flight.tilt.value
                scaleX = flight.lift.value
                scaleY = flight.lift.value
            }.paperShadow(stickerShape(draft.paper, draft.shape)) { shadow }
            .layout { measurable, _ ->
                val shown = flight.rect.size
                val placeable = measurable.measure(Constraints.fixed(drawn.width.roundToInt().coerceAtLeast(1), drawn.height.roundToInt().coerceAtLeast(1)))
                layout(shown.width.roundToInt(), shown.height.roundToInt()) {
                    placeable.placeWithLayer(0, 0) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = shown.width / placeable.width
                        scaleY = shown.height / placeable.height
                    }
                }
            },
    )
}

internal fun Density.strokeBand(canvas: Size): Rect {
    val band = minOf(canvas.height, SystemGestureExclusionLimit.toPx())
    val top = (canvas.height - band) / 2
    return Rect(0f, top, canvas.width, top + band)
}

internal fun Modifier.drawsOn(draft: StickerDraft, open: Boolean = true): Modifier = pointerInput(draft, open) {
    if (open) awaitEachGesture { draw(draft, size.width.toFloat()) }
}

internal suspend fun AwaitPointerEventScope.draw(draft: StickerDraft, side: Float) {
    val down = awaitFirstDown()
    down.consume()
    when (draft.tool) {
        StickerTool.PEN -> {
            if (draft.full) return
            val points = mutableListOf(down.position.toGrid(side))
            var cancelled = false
            draft.line = points.toList()
            try {
                cancelled = dragUntilUp(down) { change ->
                    points += change.position.toGrid(side)
                    draft.line = points.toList()
                }
            } finally {
                draft.line = null
            }
            if (!cancelled) draft.addStroke(points)
        }
        StickerTool.ERASER -> {
            var erased = draft.erase(down.position.toGrid(side))
            var cancelled = false
            try {
                cancelled = dragUntilUp(down) { change -> erased = draft.erase(change.position.toGrid(side)) || erased }
            } finally {
                draft.endErase()
            }
            if (cancelled && erased) draft.undo()
        }
        StickerTool.TEXT -> while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return
            if (!change.pressed) {
                if (change.cancelledUp) return
                draft.commitText()
                draft.typing = TextDraft(change.position.toGrid(side, 0..STICKER_GRID), "")
                return
            }
        }
    }
}

@Composable
internal fun DraftPaper(draft: StickerDraft, modifier: Modifier = Modifier) {
    val line = draft.line
    val ink = paperInk(draft.ink, draft.paper)
    val shape = stickerShape(draft.paper, draft.shape)
    StickerPaper(draft.art(), modifier) { square ->
        if (line != null) {
            clipPath(Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@StickerPaper)) }) {
                drawStroke(Stroke(draft.width, line), ink, square, square.width / STICKER_GRID)
            }
        }
    }
}
