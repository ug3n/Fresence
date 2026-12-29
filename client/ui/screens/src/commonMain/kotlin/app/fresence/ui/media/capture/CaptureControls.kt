package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.lerp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_share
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
import app.fresence.uikit.pressable
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.action_retry as kitRetry

internal const val CAPTURE_MODE_TAG = "capture-mode"
internal const val CAPTURE_LEFT_TAG = "capture-left"
internal const val CAPTURE_RIGHT_TAG = "capture-right"
internal const val CAPTURE_SHUTTER_TAG = "capture-shutter"
private val LensHalf = 27.5.dp
private val LensTarget = 48.dp
private val RoomIcon = 24.dp
private val ShutterIcon = 40.dp
private const val LENS_TOLERANCE = 0.001f
private const val LENS_HIDDEN_UNDER = 32f
private const val LENS_FADES_OVER = 20f
private const val TINT_TURNS_AT = 0.4f
private const val TINT_TURNS_OVER = 0.2f
private const val SHUTTER_OFF = 0.5f

@Composable
internal fun FlashTile(scene: CaptureScene) {
    val (ink, phase) = scene.ink to scene.phase
    val lit by shownWhen(scene.state.flash)
    val label = stringResource(Res.string.clip_flash)
    val color = { lerp(ink.tile, ink.solid, lit) }
    Tile(scene.geometry.flash, color, shown = { phase.grid }, onClick = scene.onCamera(scene.actions.flash), label = label) {
        Shown({ leaving(lit) * phase.dimmed(phase.blocked) }) { Face("flash_off", null, ink.ink) }
        Shown({ coming(lit) * phase.dimmed(phase.blocked) }) { Face("flash_on", null, ink.onSolid) }
    }
}

@Composable
internal fun LensTile(scene: CaptureScene, zoom: Float, lenses: List<Float>) {
    val (geometry, ink, phase) = Triple(scene.geometry, scene.ink, scene.phase)
    val holding = scene.state.stage is CaptureStage.Holding
    val at by movedTo(zoom, byFinger = holding)
    val hint by shownWhen(holding && !scene.state.zooming)
    val column = geometry.lensColumn
    Shown({ phase.grid * phase.dimmed(phase.blocked) }, Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize()) {
            val y = lensPlace(geometry, lenses, at)
            Tile(column, { ink.tile }, Modifier.filled(ink.fill) { (column.bottom - y + LensHalf) / column.height })
            lenses.forEachIndexed { index, lens ->
                val center = geometry.lensCenter(index)
                val apart = abs((center - y).value)
                val box = DpRect(column.left, center - LensTarget / 2, column.right, center + LensTarget / 2)
                val figure = zoomFigure(lens)
                Tile(box, { ink.tile.copy(alpha = 0f) }, onClick = scene.onCamera { scene.actions.lens(lens) }, label = "${figure}x") {
                    val shown = ((apart - LENS_HIDDEN_UNDER) / LENS_FADES_OVER).coerceIn(0f, 1f)
                    if (shown > 0f) Box(Modifier.alpha(shown)) { Numeral(figure, 20, ink.muted) }
                }
            }
            Box(Modifier.at(DpRect(column.left, y - LensHalf, column.right, y + LensHalf)), contentAlignment = Alignment.Center) {
                Numeral(zoomFigure(at), 40, ink.ink, "x")
                Shown({ hint }, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { Symbol("keyboard_arrow_up", size = 20.dp, tint = ink.ink) }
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
internal fun VoiceTile(scene: CaptureScene, meter: CaptureMeter) {
    val (ink, phase) = scene.ink to scene.phase
    val muted by shownWhen(meter.silent)
    val seconds = meter.elapsed.inWholeSeconds
    val voice = Modifier.testTag(CAPTURE_MODE_TAG).filled(ink.fill) { meter.voice * (1f - muted) * phase.recording }
    Tile(scene.geometry.mode, { ink.tile }, voice, shown = { phase.grid * phase.dimmed(phase.blocked) }) {
        Shown({ phase.recording }, Modifier.align(Alignment.TopCenter).padding(top = 22.dp)) {
            Numeral("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", 50, ink.ink, width = 62f)
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(92.dp), contentAlignment = Alignment.Center) {
            Shown({ phase.recording * leaving(muted) }) { Face("mic", null, ink.ink, 30.dp) }
            Shown({ phase.recording * coming(muted) }) {
                Face("mic_off", stringResource(Res.string.clip_no_sound), MaterialTheme.colorScheme.error, 30.dp)
            }
        }
        Shown({ phase.resting }, Modifier.matchParentSize()) { ModeFaces(scene) }
    }
}

@Composable
private fun BoxScope.ModeFaces(scene: CaptureScene) {
    val ink = scene.ink
    val box = scene.geometry.mode
    val half = box.height / 2
    val photo = DpRect(0.dp, 0.dp, box.right - box.left, half - 1.dp)
    val video = DpRect(0.dp, half + 1.dp, box.right - box.left, box.height)
    val marker by movedTo(if (scene.state.mode == CaptureMode.VIDEO) 1f else 0f)
    val plate = {
        val under = lerp(photo, video, marker)
        DpRect(under.left + 4.dp, under.top + 4.dp, under.right - 4.dp, under.bottom - 4.dp)
    }
    Box(Modifier.matchParentSize()) {
        Box(Modifier.at(plate).background(ink.fill, RoundedCornerShape(SmallCorner)))
        val clear = { ink.tile.copy(alpha = 0f) }
        val choose = { mode: CaptureMode -> scene.onCamera { scene.actions.mode(mode) }.takeIf { !scene.state.recording } }
        Tile(photo, clear, onClick = choose(CaptureMode.PHOTO)) { Face("photo_camera", stringResource(Res.string.posts_photo), ink.ink) }
        Tile(video, clear, onClick = choose(CaptureMode.VIDEO)) { Face("videocam", stringResource(Res.string.capture_video), ink.ink) }
    }
}

@Composable
internal fun LeftTile(scene: CaptureScene, full: Boolean, chosen: StripItem?) {
    val (state, ink, phase) = Triple(scene.state, scene.ink, scene.phase)
    val colors = MaterialTheme.colorScheme
    val reach by movedTo(filledAt(state.discardReach), byFinger = state.stage is CaptureStage.Holding)
    val noRoom by shownWhen(full)
    val nothing by shownWhen(chosen == null)
    val press = when {
        !state.open -> null
        scene.looking -> ({ chosen?.let(scene.actions.delete) ?: Unit })
        state.recording -> scene.actions.discard
        else -> scene.actions.gallery
    }
    val name = stringResource(if (state.recording || scene.looking) Res.string.clip_delete else Res.string.photo_source_gallery)
    val fill = Modifier.testTag(CAPTURE_LEFT_TAG).filled(colors.error, FillFrom.RIGHT) { reach }
    Tile(scene.geometry.left, { ink.tile }, fill, shown = { phase.controls }, onClick = press, label = name) {
        Shown({ phase.resting * leaving(phase.list) * phase.dimmed(noRoom) }) { Face("photo_library", null, ink.ink) }
        Shown({ phase.recording * leaving(phase.list) }) { Face("delete", null, lerp(ink.ink, colors.onError, turned(reach))) }
        Shown({ coming(phase.list) * (1f - (1f - DIMMED) * nothing) }) { Face("delete", stringResource(Res.string.clip_delete), colors.error) }
    }
}

@Composable
internal fun RightTile(scene: CaptureScene, chosen: StripItem?) {
    val (state, ink, phase) = Triple(scene.state, scene.ink, scene.phase)
    val reach by movedTo(filledAt(state.flipReach), byFinger = state.stage is CaptureStage.Holding)
    val failed = (chosen as? StripItem.Shot)?.shot?.takeIf { it.phase is ShotPhase.Failed }
    val trouble by shownWhen(failed != null)
    val nothing by shownWhen(chosen == null)
    val press = when {
        !state.open -> null
        scene.looking -> ({ if (failed != null) scene.actions.retry(failed.key) else chosen?.let(scene.actions.share) ?: Unit })
        else -> scene.actions.flip
    }
    val name = if (scene.looking) null else stringResource(Res.string.clip_camera)
    val fill = Modifier.testTag(CAPTURE_RIGHT_TAG).filled(ink.solid, FillFrom.LEFT) { reach }
    Tile(scene.geometry.right, { ink.tile }, fill, shown = { phase.controls }, onClick = press, label = name) {
        Shown({ leaving(phase.list) * phase.dimmed(phase.blocked) }) { Face("cameraswitch", null, lerp(ink.ink, ink.onSolid, turned(reach))) }
        val present = { coming(phase.list) * (1f - (1f - DIMMED) * nothing) }
        Shown({ present() * leaving(trouble) }) { Face("share", stringResource(Res.string.action_share), ink.ink) }
        Shown({ present() * coming(trouble) }) { Face("refresh", stringResource(KitRes.string.kitRetry), ink.ink) }
    }
}

private fun turned(reach: Float) = ((reach - TINT_TURNS_AT) / TINT_TURNS_OVER).coerceIn(0f, 1f)

@Composable
internal fun ShutterTile(scene: CaptureScene, modifier: Modifier = Modifier) {
    val (state, ink, phase) = Triple(scene.state, scene.ink, scene.phase)
    val colors = MaterialTheme.colorScheme
    val waitsForClip = state.mode == CaptureMode.VIDEO && state.blocked == null
    val video by shownWhen(waitsForClip)
    val live by shownWhen(state.recording)
    val film by shownWhen(waitsForClip || state.recording)
    val stop by shownWhen(state.showsStop)
    val off = { phase.blocked * leaving(phase.list) }
    val plate = {
        val armed = lerp(lerp(ink.solid, colors.errorContainer, video * phase.controls), colors.error, live * phase.controls)
        lerp(lerp(armed, ink.tile, off()), ink.fill, phase.list.coerceIn(0f, 1f))
    }
    val label = when {
        state.showsStop -> Res.string.clip_stop
        state.recording || waitsForClip -> Res.string.capture_video
        else -> Res.string.photo_source_camera
    }
    val name = stringResource(label)
    val place = scene.geometry.shutter
    val touch = if (scene.looking) Modifier.pressable(onClick = scene.actions.camera) else modifier
    Box(Modifier.at(place).then(touch).semantics(mergeDescendants = true) { contentDescription = name }) {
        val button = around(DpRect(0.dp, 0.dp, place.right - place.left, place.bottom - place.top), RoomButton)
        val whole = DpRect(0.dp, 0.dp, place.right - place.left, place.bottom - place.top)
        Box(
            Modifier.at { lerp(button, whole, phase.open) }
                .testTag(CAPTURE_SHUTTER_TAG)
                .clip(RoundedCornerShape(ShutterCorner))
                .drawBehind { drawRect(plate()) },
            contentAlignment = Alignment.Center,
        ) {
            val icon = lerp(RoomIcon, ShutterIcon, phase.open)
            val camera = { leaving(phase.list) }
            Shown({ camera() * leaving(film) }) {
                Face("photo_camera", null, lerp(ink.onSolid, ink.muted.copy(alpha = SHUTTER_OFF), phase.blocked), icon)
            }
            Shown({ camera() * coming(film) * leaving(stop) }) { Face("videocam", null, lerp(colors.onErrorContainer, colors.onError, live), icon) }
            Shown({ camera() * coming(film) * coming(stop) }) { Face("stop", null, colors.onError, icon) }
            Shown({ phase.page }) { Face("photo_camera", stringResource(Res.string.photo_source_camera), ink.ink) }
        }
    }
}
