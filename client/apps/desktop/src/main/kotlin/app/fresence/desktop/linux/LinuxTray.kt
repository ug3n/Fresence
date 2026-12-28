package app.fresence.desktop.linux

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.desktop.ClickableNotices
import app.fresence.desktop.MenuLabels
import app.fresence.desktop.Notifier
import app.fresence.desktop.TrayHost
import app.fresence.desktop.TrayPresence
import app.fresence.ui.platform.AppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.awt.Point
import java.awt.image.BufferedImage

internal object StatusNotifierHost : TrayHost {
    @Composable
    @Suppress("ktlint:compose:parameter-naming")
    override fun Icon(
        tooltip: String,
        labels: MenuLabels,
        appIcon: AppIcon,
        image: BufferedImage,
        notifier: Notifier,
        onClick: (Point?) -> Unit,
        onOpen: () -> Unit,
        onQuit: () -> Unit,
        onRestart: () -> Unit,
        onTray: (TrayPresence) -> Unit,
    ) {
        StatusNotifierIcon(tooltip, labels, appIcon, onClick, onOpen, onQuit, onRestart, onTray)
        DisposableEffect(notifier) {
            val notices = ClickableNotices(notifier::clicked)
            notifier.showThrough(notices::show)
            onDispose {
                notifier.showThrough(null)
                notices.close()
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:parameter-naming")
private fun StatusNotifierIcon(
    tooltip: String,
    labels: MenuLabels,
    appIcon: AppIcon,
    onClick: (Point?) -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
    onRestart: () -> Unit,
    onTray: (TrayPresence) -> Unit,
) {
    val click by rememberUpdatedState(onClick)
    val open by rememberUpdatedState(onOpen)
    val quit by rememberUpdatedState(onQuit)
    val restart by rememberUpdatedState(onRestart)
    val tray by produceState<StatusNotifierTray?>(null) {
        val connected = withContext(Dispatchers.IO) {
            StatusNotifierTray.connect(
                onActivate = { at -> EventQueue.invokeLater { click(at) } },
                onOpen = { EventQueue.invokeLater { open() } },
                onQuit = { EventQueue.invokeLater { quit() } },
                onRestart = { EventQueue.invokeLater { restart() } },
            )
        }
        value = connected
        awaitDispose { connected?.close() }
    }
    val current = tray ?: return
    SideEffect {
        current.setTooltip(tooltip)
        current.setMenu(labels)
        current.setIcon(appIcon)
    }
    val presence by current.presence.collectAsState()
    val report by rememberUpdatedState(onTray)
    LaunchedEffect(presence) { report(presence) }
}
