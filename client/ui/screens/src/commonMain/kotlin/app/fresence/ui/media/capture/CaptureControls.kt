package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_video
import app.fresence.ui.resources.clip_camera
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.clip_flash
import app.fresence.ui.resources.clip_no_sound
import app.fresence.ui.resources.clip_stop
import app.fresence.ui.resources.photo_source_camera
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.ui.resources.posts_photo
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

private val LensHalf = 27.5.dp
private val LensTarget = 48.dp
private const val LENS_TOLERANCE = 0.001f
private const val LENS_HIDDEN_UNDER = 32f
private const val LENS_FADES_OVER = 20f
private const val TINT_TURNS_AT = 0.4f
private const val TINT_TURNS_OVER = 0.2f

@Composable
internal fun FlashTile(state: CaptureState, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    val color = if (state.flash) ink.solid else ink.tile
    Tile(geometry.flash, color, onClick = actions.flash, label = stringResource(Res.string.clip_flash)) {
        Box(Modifier.dimmedWhen(state.blocked != null)) {
            Face(if (state.flash) "flash_on" else "flash_off", null, if (state.flash) ink.onSolid else ink.ink)
        }
    }
}

internal fun Modifier.dimmedWhen(off: Boolean) = if (off) alpha(DIMMED) else this

@Composable
internal fun LensTile(state: CaptureState, geometry: CaptureGeometry, zoom: Float, lenses: List<Float>, ink: CaptureInk, actions: CaptureActions) {
    val column = geometry.lensColumn
    val y = lensPlace(geometry, lenses, zoom)
    val level = (column.bottom - y + LensHalf) / column.height
    Box(Modifier.fillMaxSize().dimmedWhen(state.blocked != null)) {
        Tile(column, ink.tile, Modifier.filled(level, ink.fill))
        lenses.forEachIndexed { index, lens ->
            val center = geometry.lensCenter(index)
            val apart = abs((center - y).value)
            val box = DpRect(column.left, center - LensTarget / 2, column.right, center + LensTarget / 2)
            val figure = zoomFigure(lens)
            Tile(box, ink.tile.copy(alpha = 0f), onClick = { actions.lens(lens) }, label = "${figure}x") {
                if (apart > LENS_HIDDEN_UNDER) {
                    val shown = ((apart - LENS_HIDDEN_UNDER) / LENS_FADES_OVER).coerceIn(0f, 1f)
                    Box(Modifier.alpha(shown)) { Numeral(figure, 20, ink.muted) }
                }
            }
        }
        Box(Modifier.at(DpRect(column.left, y - LensHalf, column.right, y + LensHalf)), contentAlignment = Alignment.Center) {
            Numeral(zoomFigure(zoom), 40, ink.ink, "x")
            if (state.stage is CaptureStage.Holding && !state.zooming) {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { Symbol("keyboard_arrow_up", size = 20.dp, tint = ink.ink) }
            }
        }
    }
}

private fun lensPlace(geometry: CaptureGeometry, lenses: List<Float>, zoom: Float) = if (lenses.size < 2) {
    geometry.lensCenter(0)
} else {
    val index = lenses.indexOfLast { it <= zoom + LENS_TOLERANCE }.coerceIn(0, lenses.lastIndex - 1)
    val climbed = ln(zoom / lenses[index]) / ln(lenses[index + 1] / lenses[index])
    geometry.lensCenter(index) - (geometry.lensCenter(index) - geometry.lensCenter(index + 1)) * climbed
}

private fun zoomFigure(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    val whole = tenths / 10
    val rest = tenths % 10
    return when {
        rest == 0 -> "$whole"
        whole == 0 -> ".$rest"
        else -> "$whole.$rest"
    }
}

@Composable
internal fun ModeTile(state: CaptureState, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    val box = geometry.mode
    val half = box.height / 2
    val photo = DpRect(box.left, box.top, box.right, box.top + half - 1.dp)
    val video = DpRect(box.left, box.top + half + 1.dp, box.right, box.bottom)
    val marker = if (state.mode == CaptureMode.PHOTO) photo else video
    Box(Modifier.fillMaxSize().dimmedWhen(state.blocked != null)) {
        Tile(box, ink.tile)
        val plate = DpRect(marker.left + 4.dp, marker.top + 4.dp, marker.right - 4.dp, marker.bottom - 4.dp)
        Box(Modifier.at(plate).background(ink.fill, RoundedCornerShape(SmallCorner)))
        val clear = ink.tile.copy(alpha = 0f)
        val photoLabel = stringResource(Res.string.posts_photo)
        Tile(photo, clear, onClick = { actions.mode(CaptureMode.PHOTO) }) { Face("photo_camera", photoLabel, ink.ink) }
        val videoLabel = stringResource(Res.string.capture_video)
        Tile(video, clear, onClick = { actions.mode(CaptureMode.VIDEO) }) { Face("videocam", videoLabel, ink.ink) }
    }
}

@Composable
internal fun VoiceTile(geometry: CaptureGeometry, meter: CaptureMeter, ink: CaptureInk) {
    val seconds = meter.elapsed.inWholeSeconds
    Tile(geometry.mode, ink.tile, Modifier.filled(if (meter.silent) 0f else meter.voice, ink.fill)) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 22.dp)) {
            Numeral("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", 50, ink.ink, width = 62f)
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(92.dp), contentAlignment = Alignment.Center) {
            if (meter.silent) {
                Face("mic_off", stringResource(Res.string.clip_no_sound), MaterialTheme.colorScheme.error, 30.dp)
            } else {
                Face("mic", null, ink.ink, 30.dp)
            }
        }
    }
}

@Composable
internal fun LeftTile(state: CaptureState, full: Boolean, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    val colors = MaterialTheme.colorScheme
    val reach = state.discardReach
    val tint = lerp(ink.ink, colors.onError, turned(reach))
    val recording = state.recording
    Tile(
        geometry.left,
        ink.tile,
        Modifier.filled(reach, colors.error, FillFrom.RIGHT),
        onClick = if (recording) actions.discard else actions.gallery,
        label = stringResource(if (recording) Res.string.clip_delete else Res.string.photo_source_gallery),
    ) {
        Box(Modifier.dimmedWhen(full && !recording)) { Face(if (recording) "delete" else "photo_library", null, tint) }
    }
}

@Composable
internal fun RightTile(state: CaptureState, geometry: CaptureGeometry, ink: CaptureInk, actions: CaptureActions) {
    val reach = state.flipReach
    val tint = lerp(ink.ink, ink.onSolid, turned(reach))
    Tile(
        geometry.right,
        ink.tile,
        Modifier.filled(reach, ink.solid, FillFrom.LEFT),
        onClick = actions.flip,
        label = stringResource(Res.string.clip_camera),
    ) {
        Box(Modifier.dimmedWhen(state.blocked != null)) { Face("cameraswitch", null, tint) }
    }
}

private fun turned(reach: Float) = ((reach - TINT_TURNS_AT) / TINT_TURNS_OVER).coerceIn(0f, 1f)

@Composable
internal fun ShutterTile(state: CaptureState, geometry: CaptureGeometry, ink: CaptureInk, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val video = state.mode == CaptureMode.VIDEO
    val (plate, tint) = when {
        state.blocked != null -> ink.tile to ink.muted.copy(alpha = 0.5f)
        state.recording -> colors.error to colors.onError
        video -> colors.errorContainer to colors.onErrorContainer
        else -> ink.solid to ink.onSolid
    }
    val (icon, label) = when {
        state.showsStop -> "stop" to Res.string.clip_stop
        state.recording || video && state.blocked == null -> "videocam" to Res.string.capture_video
        else -> "photo_camera" to Res.string.photo_source_camera
    }
    Tile(geometry.shutter, plate, modifier, corner = ShutterCorner, label = stringResource(label)) { Face(icon, null, tint, 40.dp) }
}
