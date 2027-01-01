package app.fresence.ui.media.capture

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.capture_allow
import app.fresence.ui.resources.capture_edit
import app.fresence.ui.resources.capture_full
import app.fresence.ui.resources.capture_your_posts
import app.fresence.ui.resources.clip_denied
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.VideoPalette
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.action_retry as kitRetry

private const val UPLOAD_SHADE = 0.4f
private val ChosenEdge = 3.dp
private val ChosenGap = 2.dp
private val CountSize = 26.dp
private val CountInset = 7.dp
private val SplitGap = 4.dp
private val SplitIcon = 22.dp

private val shade = VideoPalette.CameraBackdrop.copy(alpha = UPLOAD_SHADE)

@Composable
internal fun SentTiles(scene: CaptureScene, shots: CaptureShotsUi, roomName: String) {
    val (sent, undo) = scene.geometry.sent to scene.geometry.undo
    val phase = scene.phase
    val tile = { scene.ink.tile }
    val none = shots.items.isEmpty()
    val empty by shownWhen(none)
    val look = scene.onCamera(scene.actions.look).takeIf { !none }
    Tile(DpRect(sent.left, sent.top, sent.right, undo.bottom), tile, shown = { phase.grid * empty }) { Face("group", roomName, scene.ink.ink) }
    val label = stringResource(Res.string.capture_your_posts)
    Tile(sent, tile, shown = { phase.grid * (1f - empty) }, onClick = look, label = label)
    UndoSlot(scene, shots.undoable, roomName) { phase.grid * (1f - empty) }
}

@Composable
internal fun BoxScope.SentCount(scene: CaptureScene, held: List<HeldShot>) {
    val sent = scene.geometry.sent
    val staying = held.count { !it.leaving }
    val shown by shownWhen(staying > 1)
    val count = lastKnown(staying.takeIf { it > 1 }) ?: return
    val left = sent.right - CountInset - CountSize
    val top = sent.top + CountInset
    Shown({ scene.phase.grid * shown }, Modifier.at(DpRect(left, top, left + CountSize, top + CountSize))) {
        Box(Modifier.matchParentSize().background(scene.ink.solid, CircleShape), contentAlignment = Alignment.Center) {
            Numeral("$count", 14, scene.ink.onSolid)
        }
    }
}

@Composable
internal fun BoxScope.ShotFace(
    item: StripItem,
    picture: ShotPictures,
    online: Boolean,
    outline: () -> Shape,
    edged: () -> Float = { 0f },
    edgeColor: Color = Color.Unspecified,
    gapColor: Color = Color.Unspecified,
    whole: WholeShot? = null,
    ringed: (() -> Float)? = { 1f },
) {
    picture(whole, item, Modifier.fillMaxSize())
    val ring = if (item is StripItem.Shot) shotTrouble(item.shot, online, outline, ringed) else NoRing
    // The ring takes the place of the selection edge: one outline at a time.
    Shown({ edged() * (1f - ring()) }, Modifier.matchParentSize()) {
        val gap = if (gapColor.isSpecified) Modifier.border(ChosenEdge + ChosenGap, gapColor, outline()) else Modifier
        Box(Modifier.matchParentSize().border(ChosenEdge, edgeColor, outline()).then(gap))
    }
}

private val NoRing = { 0f }

@Composable
private fun BoxScope.shotTrouble(shot: CaptureShot, online: Boolean, outline: () -> Shape, ringed: (() -> Float)?): () -> Float {
    val colors = MaterialTheme.colorScheme
    val failed = shot.phase is ShotPhase.Failed
    val trouble by shownWhen(failed)
    val offline by shownWhen(shot.underWay && !online)
    val ring = ringed?.let { uploadProgress(shot, online, outline, it) } ?: NoRing
    Shown({ offline }, Modifier.matchParentSize()) {
        Box(Modifier.matchParentSize().background(shade))
        Symbol("cloud_off", size = 28.dp, tint = VideoPalette.OnCamera)
    }
    Shown({ trouble }, Modifier.matchParentSize()) {
        Box(Modifier.matchParentSize().background(shade))
        Box(Modifier.size(40.dp).background(colors.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
            Symbol("priority_high", size = 24.dp, tint = colors.onErrorContainer)
        }
    }
    return ring
}

private val CaptureShot.underWay get() = phase !is ShotPhase.Failed && phase !is ShotPhase.Posted && phase != ShotPhase.Editing

@Composable
internal fun BoxScope.uploadProgress(shot: CaptureShot, online: Boolean, outline: () -> Shape, ringed: () -> Float): () -> Float {
    val posted = shot.phase is ShotPhase.Posted
    val progress = when (val phase = shot.phase) {
        is ShotPhase.Sending -> phase.progress
        is ShotPhase.Posted -> 1f
        ShotPhase.Finishing, ShotPhase.Waiting, ShotPhase.Editing, is ShotPhase.Failed -> 0f
    }
    val sent = animateFloatAsState(progress, if (posted) Motion.pageFade else Motion.uploadFollow)
    val filling by remember(sent) { derivedStateOf { sent.value < 1f } }
    val uploading by shownWhen(online && (shot.underWay || posted && filling))
    Shown({ uploading * ringed() }, Modifier.matchParentSize()) { Box(Modifier.matchParentSize().uploadRing(outline) { sent.value }) }
    return { uploading * ringed() }
}

@Composable
private fun UndoSlot(scene: CaptureScene, shot: CaptureShot?, roomName: String, shown: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val ink = scene.ink
    val failed = shot?.phase is ShotPhase.Failed
    val undoable by shownWhen(shot != null)
    val retries = shot?.retryable == true
    val trouble by shownWhen(retries)
    val waits = shot?.retryWaits == true
    val dim by shownWhen(waits)
    val act = shot?.takeUnless { waits }?.let { scene.onCamera { if (retries) scene.actions.retry(it.key) else scene.actions.undo(it.key) } }
    val edit = shot?.takeIf { it.editable && !failed }?.let { editable ->
        scene.actions.edit?.let { edit -> scene.onCamera { edit(editable.key) } }
    }
    val splits = shot?.editable == true && !failed && scene.actions.edit != null
    val split by shownWhen(splits)
    val whole = scene.geometry.undo
    val half = (whole.width - SplitGap) / 2
    val undo = DpRect(whole.left, whole.top, whole.right - (whole.width - half) * split, whole.bottom)
    Tile(
        DpRect(whole.right - half, whole.top, whole.right, whole.bottom),
        { ink.tile },
        corner = SmallCorner,
        shown = { shown() * split },
        onClick = edit,
    ) {
        Symbol("content_cut", size = SplitIcon, tint = ink.ink, contentDescription = stringResource(Res.string.capture_edit))
    }
    Tile(undo, { lerp(ink.tile, colors.errorContainer, trouble) }, corner = SmallCorner, shown = shown, onClick = act) {
        Shown({ leaving(undoable) }) {
            Text(
                roomName,
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = ink.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val label = stringResource(Res.string.action_undo)
        Shown({ coming(undoable) * leaving(trouble) * leaving(split) }) { SlotFace("undo", label, scene) }
        Shown({ coming(undoable) * leaving(trouble) * coming(split) }) {
            Symbol("undo", size = SplitIcon, tint = ink.ink, contentDescription = label)
        }
        Shown({ coming(undoable) * coming(trouble) * (1f - (1f - DIMMED) * dim) }) {
            SlotFace("refresh", stringResource(KitRes.string.kitRetry), scene, onError = true)
        }
    }
}

@Composable
private fun SlotFace(icon: String, label: String, scene: CaptureScene, onError: Boolean = false) {
    val tint = if (onError) MaterialTheme.colorScheme.onErrorContainer else scene.ink.ink
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, size = 18.dp, tint = tint)
        Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
    }
}

@Composable
internal fun CaptureStopped(block: CaptureBlock, scene: CaptureScene, enabled: Boolean) {
    val ink = scene.ink
    val denied = block == CaptureBlock.DENIED
    val help = if (denied) scene.actions.allow else scene.actions.look
    Box(Modifier.fillMaxSize().background(ink.tile), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (denied) Symbol("no_photography", size = 48.dp, tint = ink.ink) else Numeral("$MAX_POSTS", 72, ink.ink, "/$MAX_POSTS")
            Text(
                stringResource(if (denied) Res.string.clip_denied else Res.string.capture_full),
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleMedium,
                color = ink.ink,
                textAlign = TextAlign.Center,
            )
            Pressable(help, Modifier.padding(top = 8.dp).background(ink.solid, CircleShape), enabled = enabled) {
                Text(
                    stringResource(if (denied) Res.string.capture_allow else Res.string.capture_your_posts),
                    Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = ink.onSolid,
                )
            }
        }
    }
}
