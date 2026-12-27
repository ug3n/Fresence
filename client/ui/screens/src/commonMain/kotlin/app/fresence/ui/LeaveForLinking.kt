package app.fresence.ui

import app.fresence.media.LogError
import app.fresence.model.AccountEditing
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Me
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_DELETION_WAITING
import app.fresence.model.SessionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

internal const val REASON_ROOMS_UNREAD = "rooms_unread"

internal val LinkedCardCeiling = 30.seconds

private val ModelLag = 5.seconds

// The account being left has this device alone, or is broken.
internal fun Me.cameByCode() = devices.size > 1 && syncBroken == null

internal fun AppModel.linkedAccountLoaded() = me?.let { it.cameByCode() && it.content.main_card != null } == true

internal fun AppModel.canLeaveForLinking(): Boolean = (me?.devices?.size ?: 0) <= 1

internal val AppModel.gone get() = session is SessionState.Gone

internal fun AppModel.keepsTheAccountItLeaves() =
    config.linking && !gone && me?.let { accountLeaving != null || !it.cameByCode() && it.syncBroken == null } == true

// The way back is closed: the account is gone, a request may have reached the server, or a broken account goes without waiting.
internal fun AppModel.leavesForGood() = config.linking &&
    (gone || accountLeaving == AccountLeaving.SENT || accountLeaving == null && me?.syncBroken != null)

internal fun AppModel.leavingToLink(): AccountLeaving? = when {
    !config.linking -> null
    gone -> AccountLeaving.SENT
    else -> accountLeaving
}

private fun AppModel.leaveRefusal(): String? = when {
    accountLeaving != null -> REASON_DELETION_WAITING
    !canLeaveForLinking() -> REASON_ACCOUNT_SHARED
    !roomsLoaded -> REASON_ROOMS_UNREAD
    else -> null
}

internal fun LogError.leaveRefused(reason: String) = invoke("link_leave_refused", arrayOf("reason" to reason), null)

internal fun Throwable.isDeletionCancelled() = this is ClientError.NotAllowed && reason == REASON_DELETION_CANCELLED

internal suspend fun AccountEditing.leaveForLinking(code: String? = null, logWarn: LogError) {
    model.value.leaveRefusal()?.let { reason ->
        logWarn.leaveRefused(reason)
        throw ClientError.NotAllowed(reason)
    }
    linkingAfter { if (model.value.me != null) deleteAccountOnceOnline(code?.ifEmpty { null }) }
}

internal suspend fun Agent.leaveBrokenAccount() = linkingAfter {
    val me = model.value.me ?: return@linkingAfter
    if (me.devices.size > 1) revokeDevice(me.device) else deleteAccount()
}

private suspend fun AccountEditing.linkingAfter(leave: suspend () -> Unit) {
    var before = false
    editConfig {
        before = it.linking
        it.copy(linking = true)
    }
    try {
        leave()
    } catch (e: Exception) {
        if (!model.value.gone) {
            val joinedAnother = e is ClientError.NotAllowed && e.reason == REASON_DELETION_WAITING
            editConfig { it.copy(linking = it.linking && before && joinedAnother) }
            if (!joinedAnother) awaitTheEndInTheModel()
        }
        throw e
    }
}

// The model follows the engine: whoever acts on the end of a leave would still read the ended one.
private suspend fun AccountEditing.awaitTheEndInTheModel() {
    withTimeoutOrNull(ModelLag) { model.first { it.gone || !it.config.linking && it.accountLeaving == null } }
}
