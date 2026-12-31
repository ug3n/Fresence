package app.fresence.desktop.windows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.window.isTraySupported
import app.fresence.desktop.MenuLabels
import app.fresence.desktop.Notifier
import app.fresence.desktop.TrayHost
import app.fresence.desktop.TrayPresence
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.rooms.NoticeOpens
import app.fresence.ui.rooms.StickerNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.MenuItem
import java.awt.Point
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage

internal object AwtTrayHost : TrayHost {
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
        if (!isTraySupported) return
        AwtTrayIcon(image, tooltip, labels, notifier, onClick = { onClick(null) }, onOpen = onOpen, onQuit = onQuit, onRestart = onRestart)
        val report by rememberUpdatedState(onTray)
        LaunchedEffect(Unit) { report(TrayPresence.SHOWN) }
    }
}

internal class BalloonClicks(private val clicked: (NoticeOpens) -> Unit) {
    @Volatile private var waiting = NoticeOpens.NOTHING
    private var doubleClicked = false

    fun shown(notice: StickerNotice) {
        waiting = notice.opens
    }

    fun pressed(button: Int, count: Int) {
        doubleClicked = button == MouseEvent.BUTTON1 && count == 2
    }

    fun action() {
        if (doubleClicked) {
            doubleClicked = false
            return
        }
        val opens = waiting
        waiting = NoticeOpens.NOTHING
        clicked(opens)
    }
}

// Compose's Tray reports only the AWT action event, which Windows fires on a double click.
@Composable
private fun AwtTrayIcon(
    icon: BufferedImage,
    tooltip: String,
    labels: MenuLabels,
    notifier: Notifier,
    onClick: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
    onRestart: () -> Unit,
) {
    val click by rememberUpdatedState(onClick)
    val open by rememberUpdatedState(onOpen)
    val quit by rememberUpdatedState(onQuit)
    val restart by rememberUpdatedState(onRestart)
    val openItem = remember { MenuItem().apply { addActionListener { open() } } }
    val restartItem = remember { MenuItem().apply { addActionListener { restart() } } }
    val quitItem = remember { MenuItem().apply { addActionListener { quit() } } }
    val menu = remember {
        PopupMenu().apply {
            add(openItem)
            add(quitItem)
        }
    }
    val balloon = remember { BalloonClicks(notifier::clicked) }
    val trayIcon = remember {
        TrayIcon(icon, tooltip, menu).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = balloon.pressed(e.button, e.clickCount)

                override fun mouseClicked(e: MouseEvent) {
                    if (e.button == MouseEvent.BUTTON1) click()
                }
            })
            addActionListener { balloon.action() }
        }
    }
    SideEffect {
        trayIcon.image = icon
        trayIcon.toolTip = tooltip
        openItem.label = labels.open
        quitItem.label = labels.quit
        val restartShown = (0 until menu.itemCount).any { menu.getItem(it) === restartItem }
        when {
            labels.restart == null && restartShown -> menu.remove(restartItem)
            labels.restart != null && !restartShown -> menu.insert(restartItem, 1)
        }
        labels.restart?.let { restartItem.label = it }
    }
    DisposableEffect(trayIcon) {
        SystemTray.getSystemTray().add(trayIcon)
        notifier.showThrough {
            balloon.shown(it)
            trayIcon.displayMessage(it.title, it.text, TrayIcon.MessageType.NONE)
        }
        onDispose {
            notifier.showThrough(null)
            SystemTray.getSystemTray().remove(trayIcon)
        }
    }
    val pin = remember { TrayPin.ofRunning() }
    LaunchedEffect(pin) { withContext(Dispatchers.IO) { pin?.take() } }
    DisposableEffect(pin) { onDispose { pin?.give() } }
}
