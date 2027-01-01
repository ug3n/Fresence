package app.fresence.ui.media.capture

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp
import app.fresence.card.media.rememberDeleteArm
import app.fresence.card.media.tapDelete
import app.fresence.card.resources.viewer_delete_again
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_share
import app.fresence.ui.resources.capture_send
import app.fresence.ui.resources.capture_sound_off
import app.fresence.ui.resources.capture_sound_on
import app.fresence.ui.resources.capture_video
import app.fresence.ui.resources.clip_camera
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.clip_flash
import app.fresence.ui.resources.clip_no_sound
import app.fresence.ui.resources.clip_stop
import app.fresence.ui.resources.photo_source_camera
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.ui.resources.posts_photo
import app.fresence.ui.room.CameraGlyph
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import app.fresence.card.resources.Res as CardRes
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.action_retry as kitRetry

internal const val CAPTURE_MODE_TAG = "capture-mode"
internal const val CAPTURE_SOUND_TAG = "capture-sound"
internal const val CAPTURE_LEFT_TAG = "capture-left"
internal const val CAPTURE_LENS_TAG = "capture-lens"
internal const val CAPTURE_RIGHT_TAG = "capture-right"
internal const val CAPTURE_SHUTTER_TAG = "capture-shutter"
private val LensHalf = 20.dp
private val LensTarget = 48.dp
private val RoomIcon = 24.dp
private val ShutterIcon = 40.dp
private val MicIcon = 30.dp
private val MicLabelDrop = 34.dp
private val StrikeWidth = 2.5.dp
private val StrikeKnockout = 7.dp
private const val STRIKE_INSET = 0.15f
private const val LENS_HIDDEN_UNDER = 18f
private const val LENS_FADES_OVER = 14f
private const val SHUTTER_OFF = 0.5f
private const val FLIP_TURN = 180f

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
    val at by movedTo(zoom, byFinger = holding || scene.state.pinching)
    val column = geometry.lensColumn
    val current by rememberUpdatedState(zoom)
    val slides = zoomSlide(scene) { moved -> geometry.lensZoom(lenses, geometry.lensPlace(lenses, current) + moved) / current }
    Shown({ phase.grid * phase.dimmed(phase.blocked) }, Modifier.at(column)) {
        Box(Modifier.matchParentSize().testTag(CAPTURE_LENS_TAG).then(slides)) {
            val stops = geometry.lensStops(lenses)
            val y = geometry.lensPlace(lenses, at)
            val step = if (stops.size < 2) LensTarget else geometry.lensCenter(0, stops.size) - geometry.lensCenter(1, stops.size)
            val target = min(LensTarget, step)
            val fadesOver = (step.value - LENS_HIDDEN_UNDER).coerceIn(1f, LENS_FADES_OVER)
            val lowest = geometry.lensCenter(0, stops.size)
            val highest = geometry.lensCenter(stops.lastIndex, stops.size)
            val climbed = if (stops.size < 2) 0f else (lowest - y) / (lowest - highest)
            val filled = column.bottom - y + LensHalf + (highest - LensHalf - column.top) * climbed
            Tile(column.inside(column), { ink.tile }, Modifier.filled(ink.fill) { filled / column.height })
            stops.forEachIndexed { index, lens ->
                val center = geometry.lensCenter(index, stops.size)
                val apart = abs((center - y).value)
                val box = DpRect(column.left, center - target / 2, column.right, center + target / 2)
                val figure = zoomFigure(lens)
                Tile(box.inside(column), { ink.tile.copy(alpha = 0f) }, onClick = scene.onCamera { scene.actions.lens(lens) }, label = "${figure}x") {
                    val shown = ((apart - LENS_HIDDEN_UNDER) / fadesOver).coerceIn(0f, 1f)
                    if (shown > 0f) Box(Modifier.alpha(shown)) { Numeral(figure, 17, ink.muted) }
                }
            }
            Box(Modifier.at(DpRect(column.left, y - LensHalf, column.right, y + LensHalf).inside(column)), contentAlignment = Alignment.Center) {
                Numeral(zoomFigure(at), 24, ink.ink, "x")
            }
        }
    }
}

@Composable
private fun zoomSlide(scene: CaptureScene, factor: (Dp) -> Float): Modifier {
    val density = LocalDensity.current
    val slides = scene.state.takesFrameTouch
    val zoomed by rememberUpdatedState(scene.actions.zoomed)
    DisposableEffect(slides) { onDispose { zoomed() } }
    val finger = rememberDraggableState { moved -> scene.actions.zoomBy(factor(with(density) { moved.toDp() })) }
    return Modifier.draggable(finger, Orientation.Vertical, enabled = slides, onDragStopped = { zoomed() })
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
    val muted by animateFloatAsState(if (meter.silent) 1f else 0f, Motion.panel(Motion.RestFraction))
    val seconds = meter.elapsed.inWholeSeconds
    val voice = rememberVoiceEnvelope(meter.voice, listening = scene.state.recording && !meter.silent)
    Tile(scene.geometry.mode, { ink.tile }, Modifier.testTag(CAPTURE_MODE_TAG), shown = { phase.grid * phase.dimmed(phase.blocked) }) {
        Shown({ phase.recording }, Modifier.align(Alignment.TopCenter).padding(top = 22.dp)) {
            Numeral("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", 50, ink.ink, width = 62f)
        }
        val name = stringResource(if (meter.silent) Res.string.capture_sound_off else Res.string.capture_sound_on)
        val sound = if (scene.state.recording) {
            Modifier.clip(CircleShape).semantics { contentDescription = name }.pressable(onClick = scene.actions.sound)
        } else {
            Modifier
        }
        val place = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(92.dp)
        val ringed = place.voiceRing(voice, ink.solid) { leaving(muted) * phase.recording }
        val error = MaterialTheme.colorScheme.error
        Box(ringed, contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().testTag(CAPTURE_SOUND_TAG).then(sound), contentAlignment = Alignment.Center) {
                Shown({ phase.recording }) {
                    val tint = { lerp(ink.ink, error, muted) }
                    Symbol("mic", tint, Modifier.struckThrough(tint, ink.tile) { muted }, size = MicIcon)
                }
            }
            Shown({ phase.recording * coming(muted) }, Modifier.offset(y = MicLabelDrop)) {
                Text(
                    stringResource(Res.string.clip_no_sound),
                    Modifier.wrapContentWidth(unbounded = true).clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelLarge,
                    color = error,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Shown({ phase.resting }, Modifier.matchParentSize()) { ModeFaces(scene) }
    }
}

private fun Modifier.struckThrough(color: () -> Color, behind: Color, progress: () -> Float) = drawWithContent {
    drawContent()
    val drawn = progress().coerceIn(0f, 1f)
    if (drawn > 0f) {
        val from = Offset(size.width * STRIKE_INSET, size.height * STRIKE_INSET)
        val to = lerp(from, Offset(size.width - from.x, size.height - from.y), drawn)
        drawLine(behind, from, to, StrikeKnockout.toPx(), StrokeCap.Round)
        drawLine(color(), from, to, StrikeWidth.toPx(), StrokeCap.Round)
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
    val (colors, cookie) = MaterialTheme.colorScheme to scene.cookie
    val noRoom by shownWhen(full)
    val nothing by shownWhen(chosen == null)
    val editing = scene.editing != null
    val arm = rememberDeleteArm(chosen?.id.takeIf { scene.looking })
    val armed = arm.value != null
    val press = when {
        !state.open -> null
        editing -> scene.actions.drop
        scene.looking -> ({ scene.onScreen(chosen)?.let { item -> arm.tapDelete { scene.actions.delete(item) } } ?: Unit })
        state.recording -> scene.actions.discard
        else -> scene.actions.gallery
    }
    val name = leftName(armed, editing || state.recording || scene.looking)
    val rest = animateColorAsState(if (armed) colors.errorContainer else ink.tile, Motion.swapRecolor)
    Tile(
        { lerp(scene.geometry.left, scene.page.delete, phase.list) },
        { lerp(rest.value, colors.errorContainer, cookie.takenLeft) },
        Modifier.testTag(CAPTURE_LEFT_TAG),
        shown = { phase.controls },
        onClick = press,
        label = name,
    ) {
        Shown({ phase.resting * leaving(phase.list) * phase.dimmed(noRoom) * phase.unedited * cookie.settled }) {
            Face("photo_library", null, ink.ink)
        }
        Shown({ coming(phase.edit) }) { Face("delete", stringResource(Res.string.clip_delete), colors.error) }
        HeldDeleteFaces(scene, ink.ink)
        Shown({ coming(phase.list) * (1f - (1f - DIMMED) * nothing) }) { Face("delete", name, if (armed) colors.onErrorContainer else colors.error) }
    }
}

@Composable
private fun leftName(armed: Boolean, deletes: Boolean): String = when {
    armed -> stringResource(CardRes.string.viewer_delete_again)
    deletes -> stringResource(Res.string.clip_delete)
    else -> stringResource(Res.string.photo_source_gallery)
}

// A held recording has the can that the cookie drops into, hands-free the delete symbol.
@Composable
internal fun BoxScope.HeldDeleteFaces(scene: CaptureScene, tint: Color) {
    val (state, phase, cookie) = Triple(scene.state, scene.phase, scene.cookie)
    val byFinger = lastKnown(if (state.recording) state.stage is CaptureStage.Holding else null) ?: false
    val can by shownWhen(byFinger)
    val dropping by remember(cookie) { derivedStateOf { cookie.dropping } }
    val recorded = { phase.recording * leaving(phase.list) }
    Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
        Shown({ lerp(1f, recorded() * can, cookie.settled) }) { TrashCan(state.discardReach >= 1f || dropping, tint) }
        Shown({ recorded() * (1f - can) * cookie.settled }) { Face("delete", null, tint) }
    }
}

@Composable
internal fun BoxScope.FlipFace(scene: CaptureScene, tint: () -> Color) {
    val (phase, cookie) = scene.phase to scene.cookie
    val turned = Modifier.align(Alignment.Center).flipBounce(cookie).graphicsLayer { rotationZ = FLIP_TURN * cookie.flip }
    Shown({ leaving(phase.list) * phase.dimmed(phase.blocked) * phase.unedited }, turned) {
        Face("cameraswitch", null, tint())
    }
}

@Composable
internal fun RightTile(scene: CaptureScene, chosen: StripItem?) {
    val (state, ink, phase) = Triple(scene.state, scene.ink, scene.phase)
    val cookie = scene.cookie
    val primary = MaterialTheme.colorScheme.primaryContainer
    val failed = (chosen as? StripItem.Shot)?.shot?.takeIf { it.retryable }
    val trouble by shownWhen(failed != null)
    val waits = failed?.retryWaits == true
    val dim by shownWhen(waits)
    val nothing by shownWhen(chosen == null)
    val editor = scene.editing?.editor
    val press = when {
        !state.open -> null
        editor != null -> ({ editor.edits = editor.edits.toggleSound() })
        scene.looking && waits -> null
        scene.looking -> (
            {
                scene.onScreen(chosen)?.let { if (failed != null) scene.actions.retry(failed.key) else scene.actions.share(it) } ?: Unit
            }
            )
        else -> scene.actions.flip
    }
    val name = if (scene.looking || editor != null) null else stringResource(Res.string.clip_camera)
    val muted = lastKnown(scene.editing)?.editor?.edits?.cut?.muted == true
    val silent by shownWhen(muted && editor != null)
    Tile(
        { lerp(scene.geometry.right, scene.page.share, phase.list) },
        { lerp(lerp(ink.tile, ink.fill, silent), primary, cookie.takenRight) },
        Modifier.testTag(CAPTURE_RIGHT_TAG),
        shown = { phase.controls },
        onClick = press,
        label = name,
    ) {
        Shown({ coming(phase.edit) }) {
            val label = stringResource(if (muted) Res.string.capture_sound_off else Res.string.capture_sound_on)
            Face(if (muted) "volume_off" else "volume_up", label, ink.ink)
        }
        FlipFace(scene) { ink.ink }
        val present = { coming(phase.list) * (1f - (1f - DIMMED) * nothing) }
        Shown({ present() * leaving(trouble) }) { Face("share", stringResource(Res.string.action_share), ink.ink) }
        Shown({ present() * coming(trouble) * (1f - (1f - DIMMED) * dim) }) { Face("refresh", stringResource(KitRes.string.kitRetry), ink.ink) }
    }
}

@Composable
internal fun pulledTo(reach: Float, byFinger: Boolean) =
    animateFloatAsState(reach, if (byFinger) Motion.disclose(Motion.RestFraction) else Motion.panel(Motion.RestFraction))

private fun CaptureScene.glyphTint(colors: ColorScheme): Color {
    val inside = lerp(ink.onSolid, ink.muted.copy(alpha = SHUTTER_OFF), phase.blocked)
    return lerp(colors.onPrimaryContainer, inside, phase.open.coerceIn(0f, 1f))
}

@Composable
internal fun ShutterTile(scene: CaptureScene, modifier: Modifier = Modifier) {
    val (state, ink, phase) = Triple(scene.state, scene.ink, scene.phase)
    val colors = MaterialTheme.colorScheme
    val waitsForClip = state.mode == CaptureMode.VIDEO && state.blocked == null
    val video by shownWhen(waitsForClip)
    val live by shownWhen(state.recording)
    val film by shownWhen(waitsForClip || state.recording)
    val stop by shownWhen(state.showsStop)
    val listed = { phase.list * phase.controls }
    val edited = { phase.edit * phase.controls }
    val filmed = { film * phase.open.coerceIn(0f, 1f) }
    val off = { phase.blocked * leaving(phase.list) * phase.unedited }
    val plate = {
        val armed = lerp(lerp(ink.solid, colors.errorContainer, video), colors.error, live)
        val sends = lerp(armed, ink.solid, edited().coerceIn(0f, 1f))
        val inside = lerp(lerp(sends, ink.tile, off()), ink.fill, listed().coerceIn(0f, 1f))
        lerp(colors.primaryContainer, inside, phase.open.coerceIn(0f, 1f))
    }
    val glyphTint = { scene.glyphTint(colors) }
    val full = state.blocked == CaptureBlock.FULL
    val editing = scene.editing != null
    val label = when {
        editing -> Res.string.capture_send
        state.showsStop -> Res.string.clip_stop
        state.recording || waitsForClip -> Res.string.capture_video
        else -> Res.string.photo_source_camera
    }
    val name = stringResource(label)
    val touch = when {
        editing -> Modifier.pressable(onClick = scene.actions.send)
        scene.looking -> Modifier.pressable(onClick = scene.actions.camera)
        else -> modifier
    }
    Box(Modifier.at { scene.shutter }.then(touch).semantics(mergeDescendants = true) { contentDescription = name }) {
        val whole = { scene.shutter.let { it.inside(it) } }
        Box(
            Modifier.at { lerp(around(whole(), RoomButton), whole(), phase.open) }
                .rollingPlate(scene, full, plate),
            contentAlignment = Alignment.Center,
        ) {
            val icon = lerp(RoomIcon, ShutterIcon, phase.open)
            val camera = { leaving(listed()) * leaving(edited()) }
            Box(Modifier.matchParentSize().goneBesideSides(scene), contentAlignment = Alignment.Center) {
                Shown({ coming(edited()) }) { Face("send", stringResource(Res.string.capture_send), ink.onSolid, icon) }
                Shown({ camera() * leaving(filmed()) }) { CameraGlyph(state.camera, glyphTint, size = icon) }
                Shown({ camera() * coming(filmed()) * leaving(stop) }) {
                    Face("videocam", null, lerp(colors.onErrorContainer, colors.onError, live), icon)
                }
                Shown({ camera() * coming(filmed()) * coming(stop) }) { Face("stop", null, colors.onError, icon) }
                Shown({ phase.page }) {
                    Face(stringResource(Res.string.photo_source_camera), ink.ink) { CameraGlyph(state.camera, { ink.ink }, size = FaceIcon) }
                }
            }
        }
    }
}
