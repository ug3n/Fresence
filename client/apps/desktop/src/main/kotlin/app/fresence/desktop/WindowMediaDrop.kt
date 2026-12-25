package app.fresence.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_drop_release
import app.fresence.uikit.Symbol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.datatransfer.Transferable

private const val OVERLAY_ALPHA = 0.96f
private const val ZONE_ALPHA = 0.35f
private val OverlayInset = 16.dp
private val OverlayCorner = 24.dp
private val OverlayStroke = 2.5.dp
private val OverlayDash = floatArrayOf(18f, 12f)

internal class WindowMediaIntake(private val platform: DesktopPlatform, reports: LogReports, private val scope: CoroutineScope) {
    private val intake = MediaIntake(reports, "window", platform.http)

    // A paste with nothing usable on the clipboard stays quiet: Ctrl+V outside a text field is not a request to send.
    fun paste(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.key != Key.V || !(event.isCtrlPressed || event.isMetaPressed)) return false
        return deliver(IntakeWay.PASTE, ::clipboardContents)
    }

    fun drop(contents: Transferable) {
        deliver(IntakeWay.DROP) { contents }
    }

    private fun deliver(way: IntakeWay, read: () -> Transferable?): Boolean {
        when (val read = intake.read(way, read)) {
            is Intake.Found -> platform.take(read.media)
            is Intake.Linked -> scope.launch { platform.take(intake.download(way, read) ?: TakenMedia.Rejected(way.missing)) }
            Intake.Missing -> {
                if (way == IntakeWay.PASTE) return false
                platform.take(TakenMedia.Rejected(way.missing))
            }
        }
        return true
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun mediaDropTarget(intake: WindowMediaIntake, hovering: (Boolean) -> Unit) = object : DragAndDropTarget {
    override fun onEntered(event: DragAndDropEvent) = hovering(true)
    override fun onExited(event: DragAndDropEvent) = hovering(false)
    override fun onEnded(event: DragAndDropEvent) = hovering(false)
    override fun onDrop(event: DragAndDropEvent): Boolean {
        hovering(false)
        intake.drop(event.awtTransferable)
        return true
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun WindowMediaDrop(intake: WindowMediaIntake, enabled: Boolean, content: @Composable () -> Unit) {
    var hovering by remember { mutableStateOf(false) }
    val windowTarget = remember(intake) { mediaDropTarget(intake) { hovering = it } }
    Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { enabled }, target = windowTarget)) {
        content()
        val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedVisibility(hovering, Modifier.matchParentSize(), enter = fadeIn(fade), exit = fadeOut(fade)) { DropOverlay() }
    }
}

@Composable
internal fun DropOverlay() {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(colors.surface.copy(alpha = OVERLAY_ALPHA)).padding(OverlayInset)) {
        Box(
            Modifier.matchParentSize().clip(RoundedCornerShape(OverlayCorner))
                .background(colors.primaryContainer.copy(alpha = ZONE_ALPHA))
                .drawBehind {
                    drawRoundRect(
                        colors.primary,
                        cornerRadius = CornerRadius(OverlayCorner.toPx()),
                        style = Stroke(OverlayStroke.toPx(), pathEffect = PathEffect.dashPathEffect(OverlayDash)),
                    )
                },
        )
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(88.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                Symbol("file_download", size = 44.dp, tint = colors.onPrimary)
            }
            Text(stringResource(Res.string.media_drop_release), style = MaterialTheme.typography.headlineSmall, color = colors.onSurface)
        }
    }
}
