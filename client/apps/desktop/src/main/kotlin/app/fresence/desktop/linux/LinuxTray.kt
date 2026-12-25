package app.fresence.desktop.linux

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.desktop.MenuLabels
import app.fresence.desktop.Notifier
import app.fresence.desktop.TrayHost
import app.fresence.desktop.notifyOverDbus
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
        onShown: (Boolean) -> Unit,
    ) {
        StatusNotifierIcon(tooltip, labels, appIcon, onClick, onOpen, onQuit, onRestart, onShown)
        DisposableEffect(notifier) {
            notifier.showThrough(::notifyOverDbus)
            onDispose { notifier.showThrough(null) }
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
    onShown: (Boolean) -> Unit,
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
    val registered by current.registered.collectAsState()
    val shown by rememberUpdatedState(onShown)
    LaunchedEffect(registered) { shown(registered) }
}
