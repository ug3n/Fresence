package app.fresence.ui.room.clip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_delete
import app.fresence.ui.resources.photo_send
import app.fresence.ui.resources.photo_source_gallery
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Button
import app.fresence.uikit.Failure
import app.fresence.uikit.FailureText
import app.fresence.uikit.FilledTonalButton
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.OutlinedButton
import app.fresence.uikit.Runner
import app.fresence.uikit.Symbol
import app.fresence.uikit.blockTouches
import app.fresence.uikit.clearOf
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberNoticeSlot
import org.jetbrains.compose.resources.stringResource

internal const val CLIP_FROM_VIDEO_ACTION = "clip_from_video"
private val SendProgressInset = 6.dp
private val VideoShape = RoundedCornerShape(16.dp)

private class ClipFromVideoSend(
    private val runner: Runner,
    private val post: suspend (make: suspend (use: suspend (clip: String) -> Unit) -> Unit) -> Unit,
    private val maker: ClipMaker,
    private val video: VideoFile,
) {
    private val action = "$CLIP_FROM_VIDEO_ACTION:${video.hashCode()}"
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf<Failure?>(null)
    val busy get() = runner.busy(action)

    fun send(cut: ClipCut, onFailed: () -> Unit) {
        error = null
        runner.run(
            action,
            {
                progress = 0f
                post { use ->
                    maker.make(video, cut, { progress = it }) { clip ->
                        progress = null
                        use(clip)
                    }
                }
            },
            onFailure = {
                progress = null
                error = it
                onFailed()
            },
        )
    }
}

@Composable
fun ClipFromVideoScreen(
    post: suspend (make: suspend (use: suspend (clip: String) -> Unit) -> Unit) -> Unit,
    maker: ClipMaker,
    video: VideoFile,
    onPickAgain: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    canSend: Boolean = true,
    ownLayer: Boolean = false,
) {
    val runner = LocalRunner.current
    val haptics = rememberHaptics()
    val editor = remember(video) { ClipEditor(ClipTake(video.file, video.length)) }
    val sending = remember(video) { ClipFromVideoSend(runner, post, maker, video) }
    val busy = sending.busy
    BackHandler(!busy, onBack = onDismiss)
    fun send() = sending.send(editor.edits.cut, onFailed = { haptics.play(Haptic.SEND_FAILED) })
    val notice = rememberNoticeSlot()
    CutLayer(ownLayer, onDismiss = { if (!busy) onDismiss() }) {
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
                sending.error?.let { Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { FailureText(it) } }
                Spacer(Modifier.height(24.dp))
                PickedVideoControls(sending.progress, busy, canSend, onDelete = onDismiss, onPickAgain = onPickAgain, onSend = { send() })
                Spacer(Modifier.height(ClipControlHeight / 2))
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun PickedVideoControls(made: Float?, busy: Boolean, canSend: Boolean, onDelete: () -> Unit, onPickAgain: () -> Unit, onSend: () -> Unit) {
    val wide = ClipControlHeight + ClipLockedStep
    Box(Modifier.width(ClipControlHeight * 4 + ClipLockedGap * 3)) {
        Labeled(Res.string.clip_delete) {
            OutlinedButton(
                onClick = onDelete,
                enabled = !busy,
                modifier = Modifier.size(ClipControlHeight),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
            ) {
                Symbol("delete", contentDescription = stringResource(Res.string.clip_delete))
            }
        }
        Box(Modifier.slot(1)) {
            Labeled(Res.string.photo_source_gallery, labelWidth = { wide + ClipLockedGap }) {
                FilledTonalButton(
                    onClick = onPickAgain,
                    enabled = !busy,
                    modifier = Modifier.width(wide).height(ClipControlHeight),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Symbol("photo_library", contentDescription = stringResource(Res.string.photo_source_gallery))
                }
            }
        }
        Box(Modifier.slot(3)) {
            Labeled(Res.string.photo_send) {
                Button(
                    onClick = onSend,
                    enabled = !busy && canSend,
                    modifier = Modifier.size(ClipControlHeight),
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                ) {
                    when {
                        made != null -> CircularProgressIndicator({ made }, Modifier.fillMaxSize().padding(SendProgressInset))
                        busy -> CircularProgressIndicator(Modifier.fillMaxSize().padding(SendProgressInset))
                        else -> Symbol("send", contentDescription = stringResource(Res.string.photo_send))
                    }
                }
            }
        }
    }
}
