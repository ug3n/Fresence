package app.fresence.ui

import app.fresence.media.LogError
import app.fresence.model.AccountEditing
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Me
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.SessionState
import kotlin.time.Duration.Companion.seconds

internal const val REASON_ROOMS_UNREAD = "rooms_unread"

internal val LinkedCardCeiling = 30.seconds

// The account being left has this device alone, or is broken.
internal fun Me.cameByCode() = devices.size > 1 && syncBroken == null

internal fun AppModel.linkedAccountLoaded() = me?.let { it.cameByCode() && it.content.main_card != null } == true

internal fun AppModel.canLeaveForLinking(): Boolean = (me?.devices?.size ?: 0) <= 1

private fun AppModel.leaveRefusal(): String? = when {
    !canLeaveForLinking() -> REASON_ACCOUNT_SHARED
    !roomsLoaded -> REASON_ROOMS_UNREAD
    else -> null
}

internal fun LogError.leaveRefused(reason: String) = invoke("link_leave_refused", arrayOf("reason" to reason), null)

internal suspend fun AccountEditing.leaveForLinking(logWarn: LogError) {
    model.value.leaveRefusal()?.let { reason ->
        logWarn.leaveRefused(reason)
        throw ClientError.NotAllowed(reason)
    }
    linkingAfter { if (model.value.me != null) deleteAccount() }
}

internal suspend fun Agent.leaveBrokenAccount() = linkingAfter {
    val me = model.value.me ?: return@linkingAfter
    if (me.devices.size > 1) revokeDevice(me.device) else deleteAccount()
}

private suspend fun AccountEditing.linkingAfter(leave: suspend () -> Unit) {
    editConfig { it.copy(linking = true) }
    try {
        leave()
    } catch (e: Exception) {
        val accountLeft = model.value.session is SessionState.Gone
        if (!accountLeft) editConfig { it.copy(linking = false) }
        throw e
    }
}
