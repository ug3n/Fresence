package app.fresence.desktop.restart

import app.fresence.desktop.AppWindowState
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.DesktopUpdates
import app.fresence.desktop.ProcessLog
import app.fresence.model.PendingState
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppRestarts(
    private val updates: DesktopUpdates?,
    private val app: AppWindowState,
    private val core: DesktopCore,
    private val consentAsked: StateFlow<Boolean>,
    private val actions: CoroutineScope,
    private val exit: () -> Unit,
) {
    val layers = OpenLayersInput()
    private var restarting = false

    fun restart(tray: Boolean) {
        actions.launch { restartNow(tray) }
    }

    suspend fun run() {
        val updates = updates ?: return
        coroutineScope {
            launch { updates.restarts.collect { restart(!app.visible) } }
            if (!updates.restartsWhenHidden) return@coroutineScope
            val memory = MemoryRestart(ProcessLog, { facts(updates).blocker() }, { withContext(NonCancellable) { restartNow(true) } })
            memory.run(snapshotFlow { UiShown(app.visible, app.flyoutOpen) })
        }
    }

    private suspend fun restartNow(tray: Boolean): Boolean {
        if (updates == null || restarting) return false
        restarting = true
        if (!updates.relaunch(tray)) {
            restarting = false
            return false
        }
        exit()
        return true
    }

    private fun facts(updates: DesktopUpdates): RestartFacts {
        val model = core.client.value?.core?.model?.value
        return RestartFacts(
            tray = app.tray,
            account = model?.me != null && !model.config.linking,
            sending = model?.pending?.any { it.state is PendingState.Sending } == true,
            keyringNotice = core.keyringNotice.value != null,
            layerOpen = layers.open,
            consentAsked = consentAsked.value,
            updating = updates.ready.value != null || core.client.value?.core?.updater?.download?.value != null,
        )
    }
}
