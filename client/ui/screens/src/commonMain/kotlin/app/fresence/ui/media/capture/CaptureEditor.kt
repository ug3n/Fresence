package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_seconds
import app.fresence.ui.resources.clip_reset
import app.fresence.ui.room.clip.ClipTrimBadges
import app.fresence.ui.room.clip.ClipTrimPlayer
import app.fresence.ui.room.clip.TrimStrip
import app.fresence.uikit.time.decimalSeparator
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val CAPTURE_EDIT_TAG = "capture-edit"
private val StripInsetAcross = 12.dp
private val StripInsetDown = 18.dp

@Composable
internal fun BoxScope.ClipEditTiles(scene: CaptureScene, shots: CaptureShotsUi, outline: ShotOutline, picture: @Composable (StripItem, Modifier) -> Unit) {
    val editing = lastKnown(scene.editing) ?: return
    val phase = scene.phase
    if (!phase.editStarted) return
    val geometry = scene.geometry
    val editor = editing.editor
    val ink = scene.ink
    Shown({ phase.editShown }, Modifier.at(geometry.frame).clip(RoundedCornerShape(TileCorner))) {
        ClipTrimPlayer(editor, Modifier.fillMaxSize(), enabled = scene.editing != null)
        ClipTrimBadges(editor)
    }
    val item = shots.items.firstOrNull { it.id == editing.key }
    val strip = geometry.strip
    val widening = { lerp(geometry.sent, strip, phase.edit.coerceIn(0f, 1f)) }
    Box(
        Modifier.at(widening)
            .testTag(CAPTURE_EDIT_TAG)
            .fade { phase.controls }
            .cutTo(outline) { phase.edit }
            .background(ink.tile),
    ) {
        if (item != null) {
            Shown({ phase.unedited }, Modifier.matchParentSize()) { ShotFace(item, picture, shots.online, { outline.at(phase.edit) }) }
        }
    }
    // The layer of the fade cuts at its bounds, so it spans the whole tile and not only the frames.
    Shown({ phase.editShown }, Modifier.at(strip).uncoveredBy(strip, widening)) {
        // The strip has a height of its own, only a fixed minimum from the parent overrides it.
        val frames = Modifier.padding(horizontal = StripInsetAcross).height(strip.height - StripInsetDown * 2)
        Box(frames, propagateMinConstraints = true) { TrimStrip(editor, editing.maker) }
    }
    val rooms = geometry.roomsArea
    val reset = DpRect(rooms.left, rooms.top, geometry.left.right, rooms.bottom)
    val changed by shownWhen(editor.edits.changed)
    val press = scene.editing?.let { { editor.edits = editor.edits.reset() } }?.takeIf { editor.edits.changed }
    Tile(reset, { ink.tile }, shown = { phase.editShown }, onClick = press) {
        Box(Modifier.fade { DIMMED + (1f - DIMMED) * changed }, contentAlignment = Alignment.Center) {
            Face("restart_alt", stringResource(Res.string.clip_reset), ink.ink)
        }
    }
    val length = DpRect(geometry.shutter.left, rooms.top, rooms.right, rooms.bottom)
    Tile(length, { ink.tile }, shown = { phase.editShown }) {
        val tenths = ((editor.cut.end - editor.cut.start).inWholeMilliseconds / 100f).roundToInt()
        Numeral("${tenths / 10}${decimalSeparator()}${tenths % 10}", 60, ink.ink, stringResource(Res.string.capture_seconds))
    }
}

private fun Modifier.uncoveredBy(whole: DpRect, tile: () -> DpRect) = drawWithContent {
    val box = tile()
    val rounded = RoundRect(
        Rect((box.left - whole.left).toPx(), (box.top - whole.top).toPx(), (box.right - whole.left).toPx(), (box.bottom - whole.top).toPx()),
        CornerRadius(TileCorner.toPx()),
    )
    clipPath(Path().apply { addRoundRect(rounded) }) { this@drawWithContent.drawContent() }
}
