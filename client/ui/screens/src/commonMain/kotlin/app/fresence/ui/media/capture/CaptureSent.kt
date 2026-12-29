package app.fresence.ui.media.capture

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.capture_allow
import app.fresence.ui.resources.capture_full
import app.fresence.ui.resources.capture_your_posts
import app.fresence.ui.resources.clip_denied
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.VideoPalette
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes
import app.fresence.uikit.resources.action_retry as kitRetry

private const val UPLOAD_SHADE = 0.4f

private val shade = VideoPalette.CameraBackdrop.copy(alpha = UPLOAD_SHADE)

@Composable
internal fun SentTiles(
    shots: CaptureShotsUi,
    geometry: CaptureGeometry,
    roomName: String,
    ink: CaptureInk,
    actions: CaptureActions,
    picture: @Composable (StripItem, Modifier) -> Unit,
) {
    val latest = shots.items.firstOrNull()
    if (latest == null) {
        val whole = DpRect(geometry.sent.left, geometry.sent.top, geometry.sent.right, geometry.undo.bottom)
        Tile(whole, ink.tile) { Face("group", roomName, ink.ink) }
        return
    }
    Tile(geometry.sent, ink.tile, onClick = actions.look, label = stringResource(Res.string.capture_your_posts)) {
        picture(latest, Modifier.fillMaxSize())
        if (latest is StripItem.Shot) ShotTrouble(latest.shot, shots.online)
        if (shots.items.size > 1) {
            Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(26.dp).background(ink.solid, CircleShape), contentAlignment = Alignment.Center) {
                Numeral("${shots.items.size}", 14, ink.onSolid)
            }
        }
    }
    UndoSlot(shots.undoable, geometry, roomName, ink, actions)
}

@Composable
internal fun BoxScope.ShotTrouble(shot: CaptureShot, online: Boolean) {
    val colors = MaterialTheme.colorScheme
    when (val phase = shot.phase) {
        is ShotPhase.Failed -> Box(Modifier.matchParentSize().background(shade), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp).background(colors.errorContainer, CircleShape), contentAlignment = Alignment.Center) {
                Symbol("priority_high", size = 24.dp, tint = colors.onErrorContainer)
            }
        }
        is ShotPhase.Posted -> Unit
        ShotPhase.Finishing, ShotPhase.Waiting, is ShotPhase.Sending -> {
            val sent = (phase as? ShotPhase.Sending)?.progress ?: 0f
            Box(Modifier.matchParentSize().filled(1f - sent, shade), contentAlignment = Alignment.Center) {
                if (!online) Symbol("cloud_off", size = 28.dp, tint = VideoPalette.OnCamera)
            }
        }
    }
}

@Composable
private fun UndoSlot(shot: CaptureShot?, geometry: CaptureGeometry, roomName: String, ink: CaptureInk, actions: CaptureActions) {
    val colors = MaterialTheme.colorScheme
    if (shot == null) {
        Tile(geometry.undo, ink.tile, corner = SmallCorner) {
            Text(
                roomName,
                Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = ink.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        return
    }
    val failed = shot.phase is ShotPhase.Failed
    val tint = if (failed) colors.onErrorContainer else ink.ink
    Tile(
        geometry.undo,
        if (failed) colors.errorContainer else ink.tile,
        corner = SmallCorner,
        onClick = { if (failed) actions.retry(shot.key) else actions.undo(shot.key) },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol(if (failed) "refresh" else "undo", size = 18.dp, tint = tint)
            val label = if (failed) stringResource(KitRes.string.kitRetry) else stringResource(Res.string.action_undo)
            Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
        }
    }
}

@Composable
internal fun CaptureStopped(block: CaptureBlock, ink: CaptureInk, actions: CaptureActions) {
    val denied = block == CaptureBlock.DENIED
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
            Pressable(if (denied) actions.allow else actions.look, Modifier.padding(top = 8.dp).background(ink.solid, CircleShape)) {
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
