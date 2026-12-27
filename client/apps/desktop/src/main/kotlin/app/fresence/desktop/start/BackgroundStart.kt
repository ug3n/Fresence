package app.fresence.desktop.start

import app.fresence.client.runtime.Logger
import app.fresence.desktop.DesktopClient
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal fun CoroutineScope.prepareInBackground(
    clients: StateFlow<DesktopClient?>,
    windowShown: StateFlow<Boolean>,
    platform: Platform,
    log: Logger,
    trayStart: Boolean,
    windowOpened: () -> Boolean,
) {
    launch { if (AOT_TRAINING) trainPages(clients, platform, log) else warmPages(clients, windowShown, platform, log) }
    if (trayStart) launch { collectOnceAfterTrayStart(windowOpened) }
}
