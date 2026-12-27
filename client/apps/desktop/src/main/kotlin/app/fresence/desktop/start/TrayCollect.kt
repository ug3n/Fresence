package app.fresence.desktop.start

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

private val TraySettle = 30.seconds

// The start leaves its garbage in a heap that an idle tray has no reason to collect.
internal suspend fun collectOnceAfterTrayStart(windowOpened: () -> Boolean, collect: () -> Unit = System::gc) {
    delay(TraySettle)
    if (!windowOpened()) collect()
}
