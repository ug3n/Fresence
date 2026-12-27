package app.fresence.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.flyout.Flyout
import app.fresence.desktop.flyout.FlyoutMode
import app.fresence.desktop.flyout.FlyoutState
import app.fresence.desktop.flyout.clickPoint
import app.fresence.desktop.os.osCapabilities
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.app_name
import app.fresence.ui.resources.tray_open
import app.fresence.ui.resources.tray_quit
import app.fresence.ui.resources.tray_restart
import app.fresence.ui.resources.tray_tooltip
import app.fresence.ui.viewmodel.KeyedSlot
import app.fresence.ui.viewmodel.KeyedSlotFactory
import app.fresence.uikit.LocalZone
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource
import java.awt.Point
import java.awt.image.BufferedImage
import kotlin.time.Clock

// A click on the tray icon first takes focus from the flyout, which hides it; without this
// window the same click would show it again right away.
private const val REOPEN_GUARD_MS = 400L
private const val FLYOUT_KEY = "flyout"

internal data class MenuLabels(val open: String, val quit: String, val restart: String? = null)

internal enum class TrayPresence { MISSING, LOADING, SHOWN }

internal interface TrayHost {
    @Composable
    @Suppress("ktlint:compose:parameter-naming")
    fun Icon(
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
    )
}

@Composable
@Suppress("ktlint:compose:parameter-naming")
internal fun FresenceTray(
    client: DesktopClient?,
    notifier: Notifier,
    platform: DesktopPlatform,
    actions: CoroutineScope,
    reports: LogReports,
    icon: BufferedImage,
    appIcon: AppIcon,
    onTray: (TrayPresence) -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
    onRestart: (() -> Unit)? = null,
    onFlyout: (Boolean) -> Unit = {},
) {
    val zone = LocalZone.current
    val flyoutStore = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(flyoutStore) { onDispose { flyoutStore.viewModelStore.clear() } }
    val flyoutState = client?.let {
        viewModel<KeyedSlot>(flyoutStore, FLYOUT_KEY, KeyedSlotFactory).of(it) { FlyoutState(it.state.agent, Clock.System, zone) } as FlyoutState
    }
    val view = flyoutState?.view(Clock.System.now())
    var flyout by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Point?>(null) }
    var hiddenAt by remember { mutableLongStateOf(0L) }
    val reportFlyout by rememberUpdatedState(onFlyout)
    var flyoutEverShown by remember { mutableStateOf(false) }
    LaunchedEffect(flyout) {
        if (flyout) flyoutEverShown = true
        reportFlyout(flyout)
    }
    val open = {
        flyout = false
        onOpen()
    }
    val toggle = { at: Point? ->
        if (view?.mode == FlyoutMode.Ready) {
            flyout = !flyout && System.currentTimeMillis() - hiddenAt > REOPEN_GUARD_MS
            if (flyout) anchor = clickPoint(at)
        } else {
            open()
        }
    }
    val tooltip = if (view?.mode == FlyoutMode.Ready) stringResource(Res.string.tray_tooltip, view.online) else stringResource(Res.string.app_name)
    val labels = MenuLabels(
        open = stringResource(Res.string.tray_open),
        quit = stringResource(Res.string.tray_quit),
        restart = onRestart?.let { stringResource(Res.string.tray_restart) },
    )
    osCapabilities.tray.Icon(
        tooltip = tooltip,
        labels = labels,
        appIcon = appIcon,
        image = icon,
        notifier = notifier,
        onClick = toggle,
        onOpen = open,
        onQuit = onQuit,
        onRestart = onRestart ?: {},
        onTray = onTray,
    )
    if (flyoutState != null && flyoutEverShown) {
        Flyout(flyoutState, platform, actions, reports, flyout, anchor, onOpen = open, onDismiss = {
            if (flyout) hiddenAt = System.currentTimeMillis()
            flyout = false
        })
    }
}
