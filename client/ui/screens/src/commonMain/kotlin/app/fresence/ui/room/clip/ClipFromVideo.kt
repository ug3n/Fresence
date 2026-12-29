package app.fresence.ui.room.clip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.room.SendBar
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.blockTouches
import app.fresence.uikit.clearOf
import app.fresence.uikit.rememberNoticeSlot
import org.jetbrains.compose.resources.stringResource

private val VideoShape = RoundedCornerShape(16.dp)
private val ControlsMaxWidth = 420.dp
private val ControlSize = 56.dp

class DirectSend(val sender: ClipSender, val onSend: (ClipCut) -> Unit)

@Composable
fun ClipFromVideoScreen(
    direct: DirectSend,
    maker: ClipMaker,
    video: VideoFile,
    onPickAgain: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    ownLayer: Boolean = false,
    leaving: Boolean = false,
) {
    val editor = remember(video) { ClipEditor(ClipTake(video.file, video.length)) }
    BackHandler(enabled = !leaving, onBack = onDismiss)
    val notice = rememberNoticeSlot()
    StepLayer(ownLayer, onDismiss) {
        Box(
            modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = OVERLAY_ALPHA))
                .blockTouches(),
        ) {
            NoticeSlot(Modifier.align(Alignment.TopCenter).statusBarsPadding(), notice, ownWindow = ownLayer)
            Column(
                Modifier.fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(vertical = 24.dp)
                    .clearOf(notice, 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.aspectRatio(video.width.toFloat() / video.height).clip(VideoShape)) {
                        ClipTrimPlayer(editor, Modifier.fillMaxSize())
                        ClipTrimBadges(editor)
                    }
                }
                Spacer(Modifier.height(16.dp))
                ClipTrimPanel(editor, maker)
                Spacer(Modifier.height(16.dp))
                SendControls(direct, onDelete = onDismiss, onPickAgain = onPickAgain, onSend = { direct.onSend(editor.edits.cut) })
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun SendControls(direct: DirectSend, onDelete: () -> Unit, onPickAgain: () -> Unit, onSend: () -> Unit) {
    val choice by direct.sender.uiState.collectAsStateWithLifecycle()
    Column(
        Modifier.widthIn(max = ControlsMaxWidth).fillMaxWidth().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoomToggles(choice.targets, choice.chosen, direct.sender::toggle)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onDelete, modifier = Modifier.size(ControlSize), shape = CircleShape, contentPadding = PaddingValues(0.dp)) {
                Symbol("delete", contentDescription = stringResource(Res.string.clip_delete))
            }
            FilledTonalButton(onClick = onPickAgain, modifier = Modifier.size(ControlSize), shape = CircleShape, contentPadding = PaddingValues(0.dp)) {
                Symbol("photo_library", contentDescription = stringResource(Res.string.photo_source_gallery))
            }
            SendBar(choice.canPost, onSend = onSend, modifier = Modifier.weight(1f))
        }
    }
}
