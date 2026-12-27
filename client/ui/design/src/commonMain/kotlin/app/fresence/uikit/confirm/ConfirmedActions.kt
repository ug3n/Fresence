package app.fresence.uikit.confirm

import app.fresence.model.ClientError
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Runner
import app.fresence.uikit.attempt
import app.fresence.uikit.describe
import app.fresence.uikit.errorDetails
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.resources.confirmed_change_role_failed
import app.fresence.uikit.resources.confirmed_delete_account_failed
import app.fresence.uikit.resources.confirmed_leave_room_failed
import app.fresence.uikit.resources.confirmed_pair_new_account_failed
import app.fresence.uikit.resources.confirmed_remove_key_failed
import app.fresence.uikit.resources.confirmed_remove_member_failed
import app.fresence.uikit.resources.confirmed_revoke_invite_failed
import app.fresence.uikit.resources.confirmed_unlink_device_failed
import app.fresence.uikit.resources.loadString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import org.jetbrains.compose.resources.StringResource

enum class ConfirmedAct(internal val failed: StringResource) {
    DeleteAccount(Res.string.confirmed_delete_account_failed),
    PairNewAccount(Res.string.confirmed_pair_new_account_failed),
    UnlinkDevice(Res.string.confirmed_unlink_device_failed),
    ChangeRole(Res.string.confirmed_change_role_failed),
    RemoveMember(Res.string.confirmed_remove_member_failed),
    RevokeInvite(Res.string.confirmed_revoke_invite_failed),
    LeaveRoom(Res.string.confirmed_leave_room_failed),
    RemoveKey(Res.string.confirmed_remove_key_failed),
}

// Only the button that confirmed runs it again: wrapped, it never equals the Offline that earns a retry.
class ConfirmedFailure(val error: Throwable) : Exception(error)

// What the user confirmed outlives the page that asked for it.
class ConfirmedActions(private val carry: suspend (ConfirmedAct, String, suspend () -> Unit) -> Unit) {
    suspend fun finish(act: ConfirmedAct, target: String = "", action: suspend () -> Unit) {
        attempt { carry(act, "$act-$target", action) }.onFailure { throw ConfirmedFailure(it) }
    }
}

val InPlace = ConfirmedActions { _, _, action -> action() }

// With this in Runner.kt, Kotlin 2.4.21 crashes the incremental compile of screens.
val Runner.confirmed: ConfirmedActions
    get() = ConfirmedActions { act, key, action -> finish(act, key, action) }

// A page still there gets the result, a page gone leaves a failure to the notice.
private suspend fun Runner.finish(act: ConfirmedAct, key: String, action: suspend () -> Unit) {
    if (busy(key)) return
    val page = currentCoroutineContext().job
    val answer = CompletableDeferred<Result<Unit>>()
    run(key, {
        try {
            val result = attempt(action)
            if (page.isActive) answer.complete(result) else result.exceptionOrNull()?.let { report(act, it) }
        } finally {
            answer.cancel()
        }
    })
    answer.await().getOrThrow()
}

private suspend fun Runner.report(act: ConfirmedAct, error: Throwable) {
    val text = loadString(act.failed, describe(error))
    if (error == ClientError.Offline) {
        tell(text, NoticeKind.ERROR)
    } else {
        offer(text, loadString(Res.string.action_copy), NoticeKind.ERROR) { copy(errorDetails(error)) }
    }
}
