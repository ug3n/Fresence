package app.fresence.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_drop_release
import app.fresence.uikit.Symbol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.Component
import java.awt.Container
import java.awt.datatransfer.Transferable
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.awt.dnd.DropTargetListener
import javax.swing.JComponent

private const val OVERLAY_ALPHA = 0.96f
private const val ZONE_ALPHA = 0.35f
private val OverlayInset = 16.dp
private val OverlayCorner = 24.dp
private val OverlayStroke = 2.5.dp
private val OverlayDash = floatArrayOf(18f, 12f)

internal class WindowMediaIntake(private val platform: DesktopPlatform, reports: LogReports, private val scope: CoroutineScope) {
    private val intake = MediaIntake(reports, "window", platform.http)
    private var converting: Job? = null

    // A paste with nothing usable on the clipboard stays quiet: Ctrl+V outside a text field is not a request to send.
    fun paste(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.key != Key.V || !(event.isCtrlPressed || event.isMetaPressed)) return false
        return deliver(IntakeWay.PASTE, platform.clipboard)
    }

    fun drop(contents: Transferable) {
        deliver(IntakeWay.DROP) { contents }
    }

    private fun deliver(way: IntakeWay, read: () -> Transferable?): Boolean {
        val take = platform.windowTaker()
        var contents: Transferable? = null
        when (val found = intake.read(way) { read().also { contents = it } }) {
            is Intake.Found -> {
                val media = listOf(found.media) + found.rest
                if (converting?.isActive == true) inTurn { media.forEach(take) } else media.forEach(take)
            }
            is Intake.Unconverted -> inTurn { intake.converted(way, found).collect(take) }
            is Intake.Linked -> scope.launch { take(intake.download(way, found) ?: TakenMedia.Rejected(way.missing)) }
            is Intake.Missing -> {
                if (way == IntakeWay.PASTE && !(platform.fieldOpen && holdsFiles(contents))) return false
                take(TakenMedia.Rejected(found.notice))
            }
        }
        return true
    }

    private fun inTurn(deliver: suspend () -> Unit) {
        val before = converting
        converting = scope.launch {
            before?.join()
            deliver()
        }
    }

    private fun holdsFiles(contents: Transferable?): Boolean = try {
        contents != null && copiedFiles(contents).isNotEmpty()
    } catch (e: Exception) {
        ProcessLog.info("window_paste_unreadable", cause = e)
        false
    }
}

private class WindowDrops(private val intake: WindowMediaIntake, private val enabled: () -> Boolean, private val hovering: (Boolean) -> Unit) :
    DropTargetListener {
    override fun dragEnter(dtde: DropTargetDragEvent) {
        hovering(enabled() && mayAdd(dtde.transferable))
        dragOver(dtde)
    }

    override fun dragOver(dtde: DropTargetDragEvent) = if (enabled()) dtde.acceptDrag(dtde.dropAction) else dtde.rejectDrag()

    override fun dropActionChanged(dtde: DropTargetDragEvent) = dragOver(dtde)

    override fun dragExit(dte: DropTargetEvent) = hovering(false)

    override fun drop(dtde: DropTargetDropEvent) {
        hovering(false)
        if (!enabled()) return dtde.rejectDrop()
        dtde.acceptDrop(dtde.dropAction)
        intake.drop(dtde.transferable)
        dtde.dropComplete(true)
    }
}

private fun Component.composeDropHost(): JComponent? =
    (this as? JComponent)?.takeIf { it.dropTarget != null } ?: (this as? Container)?.components?.firstNotNullOfOrNull { it.composeDropHost() }

// Not Modifier.dragAndDropTarget: Compose hands a drag to the focused layer only, so an open dialog or sheet swallows it.
@Composable
internal fun WindowMediaDrop(window: Component, intake: WindowMediaIntake, enabled: Boolean, content: @Composable () -> Unit) {
    var hovering by remember { mutableStateOf(false) }
    val takes by rememberUpdatedState(enabled)
    DisposableEffect(window, intake) {
        val host = window.composeDropHost()
        if (host == null) ProcessLog.info("window_drop_no_host")
        val composeTarget = host?.dropTarget
        val actions = DnDConstants.ACTION_COPY_OR_MOVE or DnDConstants.ACTION_LINK
        host?.dropTarget = DropTarget(host, actions, WindowDrops(intake, { takes }) { hovering = it }, true)
        onDispose { host?.dropTarget = composeTarget }
    }
    Box(Modifier.fillMaxSize()) {
        content()
        DropOverlayLayer(hovering)
    }
}

@Composable
internal fun DropOverlayLayer(hovering: Boolean) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = hovering
    if (!shown.currentState && !shown.targetState) return
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    Popup(properties = PopupProperties(focusable = false)) {
        AnimatedVisibility(shown, Modifier.passingPointer().fillMaxSize(), enter = fadeIn(fade), exit = fadeOut(fade)) { DropOverlay() }
    }
}

// Compose hit-tests a layer by the size its content reports, not by what it draws.
private fun Modifier.passingPointer() = layout { measurable, constraints ->
    val drawn = measurable.measure(constraints)
    layout(0, 0) { drawn.place(0, 0) }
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
