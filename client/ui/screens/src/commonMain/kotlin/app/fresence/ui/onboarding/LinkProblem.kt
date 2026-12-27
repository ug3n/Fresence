package app.fresence.ui.onboarding

import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_SHARED
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.REASON_DELETION_WAITING
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.model.wire
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.device_link_problem_code_used
import app.fresence.ui.resources.device_link_problem_deletion_waiting
import app.fresence.ui.resources.device_link_problem_expired
import app.fresence.ui.resources.device_link_problem_failed
import app.fresence.ui.resources.device_link_problem_for_new_device
import app.fresence.ui.resources.device_link_problem_from_new_device
import app.fresence.ui.resources.device_link_problem_invalid
import app.fresence.ui.resources.device_link_problem_offline
import app.fresence.ui.resources.device_link_problem_other_server
import app.fresence.ui.resources.device_link_problem_own_code
import app.fresence.ui.resources.device_link_problem_refused
import app.fresence.uikit.limitText
import app.fresence.uikit.resources.error_account_shared
import fresence.errors.v1.ErrorReason
import app.fresence.uikit.resources.Res as KitRes

sealed interface LinkProblem {
    data object Offline : LinkProblem
    data object InvalidCode : LinkProblem
    data object OtherServer : LinkProblem
    data object CodeUsed : LinkProblem
    data object Expired : LinkProblem
    data object Refused : LinkProblem
    data object CodeForNewDevice : LinkProblem
    data object CodeFromNewDevice : LinkProblem
    data object OwnCode : LinkProblem
    data object DeletionWaiting : LinkProblem
    data object AccountShared : LinkProblem
    data class Limited(val limit: ClientError.Limit) : LinkProblem
    data object Failed : LinkProblem
}

internal const val REASON_OTHER_SERVER = "other_server"

private val CodeProblems = mapOf(
    REASON_OTHER_SERVER to LinkProblem.OtherServer,
    REASON_PROVISION_EXPIRED to LinkProblem.Expired,
    REASON_PROVISION_WITHDRAWN to LinkProblem.Refused,
    REASON_PROVISION_USED to LinkProblem.CodeUsed,
)

private val LeaveProblems = mapOf(
    REASON_DELETION_EXPIRED to LinkProblem.Expired,
    REASON_DELETION_WAITING to LinkProblem.DeletionWaiting,
    REASON_ACCOUNT_SHARED to LinkProblem.AccountShared,
)

internal fun Throwable.toLinkProblem(): LinkProblem = when {
    this is ClientError.Offline -> LinkProblem.Offline
    this is ClientError.InvalidCode -> CodeProblems[reason] ?: LinkProblem.InvalidCode
    this is ClientError.NotAllowed -> LeaveProblems[reason] ?: LinkProblem.Failed
    this is ClientError.Failed && reason == ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire -> LinkProblem.OwnCode
    this is ClientError.Limit -> if (reason == ErrorReason.ERROR_REASON_PROVISION_QUOTA.wire) LinkProblem.CodeUsed else LinkProblem.Limited(this)
    else -> LinkProblem.Failed
}

internal fun problemText(problem: LinkProblem) = when (problem) {
    LinkProblem.Offline -> Res.string.device_link_problem_offline
    LinkProblem.InvalidCode -> Res.string.device_link_problem_invalid
    LinkProblem.OtherServer -> Res.string.device_link_problem_other_server
    LinkProblem.CodeUsed -> Res.string.device_link_problem_code_used
    LinkProblem.Expired -> Res.string.device_link_problem_expired
    LinkProblem.Refused -> Res.string.device_link_problem_refused
    LinkProblem.CodeForNewDevice -> Res.string.device_link_problem_for_new_device
    LinkProblem.CodeFromNewDevice -> Res.string.device_link_problem_from_new_device
    LinkProblem.OwnCode -> Res.string.device_link_problem_own_code
    LinkProblem.DeletionWaiting -> Res.string.device_link_problem_deletion_waiting
    LinkProblem.AccountShared -> KitRes.string.error_account_shared
    is LinkProblem.Limited -> limitText(problem.limit)
    LinkProblem.Failed -> Res.string.device_link_problem_failed
}
