package app.fresence.desktop.restart

import androidx.navigationevent.NavigationEventInput
import app.fresence.client.runtime.Logger
import app.fresence.desktop.TrayPresence
import app.fresence.media.Live
import app.fresence.media.LiveCounters
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal val HIDDEN_BEFORE_MEMORY_RESTART = 10.minutes
private val BLOCKED_RECHECK = 1.minutes

internal data class UiShown(val window: Boolean, val flyout: Boolean)

// Every page, sheet and layer above home handles back, so a window with no enabled handler holds no draft.
internal class OpenLayersInput : NavigationEventInput() {
    var open: Boolean = false
        private set

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        open = hasEnabledHandlers
    }
}

internal data class RestartFacts(
    val tray: TrayPresence,
    val account: Boolean,
    val sending: Boolean,
    val keyringNotice: Boolean,
    val layerOpen: Boolean,
    val consentAsked: Boolean,
    val updating: Boolean,
    val encoding: Boolean = (LiveCounters.snapshot()[Live.Encoder] ?: 0) > 0,
) {
    fun blocker(): String? = when {
        tray != TrayPresence.SHOWN -> "no_tray"
        !account -> "no_account"
        keyringNotice -> "keyring"
        layerOpen -> "layer_open"
        consentAsked -> "api_consent"
        updating -> "update"
        encoding -> "encoding"
        sending -> "sending"
        else -> null
    }
}

// The JVM gives no memory of a closed window back, a new process started into the tray holds none of it.
internal class MemoryRestart(
    private val log: Logger,
    private val blocker: () -> String?,
    private val restart: suspend () -> Boolean,
    private val after: Duration = HIDDEN_BEFORE_MEMORY_RESTART,
    private val recheck: Duration = BLOCKED_RECHECK,
) {
    suspend fun run(shown: Flow<UiShown>) {
        // A process that never showed its window has nothing to give back, and restarting it would loop.
        var windowWasOpen = false
        shown.distinctUntilChanged().collectLatest { now ->
            windowWasOpen = windowWasOpen || now.window
            if (!windowWasOpen || now.window || now.flyout) return@collectLatest
            delay(after)
            var reported: String? = null
            while (true) {
                val blocked = blocker()
                if (blocked == null && restart()) break
                if (blocked != reported) log.info("desktop_memory_restart_blocked", "reason" to blocked.orEmpty())
                reported = blocked
                delay(recheck)
            }
        }
    }
}
