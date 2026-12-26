package app.fresence.ui.onboarding

import app.fresence.model.ClientError
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.model.wire
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.device_link_problem_code_used
import app.fresence.ui.resources.device_link_problem_expired
import app.fresence.ui.resources.device_link_problem_failed
import app.fresence.ui.resources.device_link_problem_for_new_device
import app.fresence.ui.resources.device_link_problem_from_new_device
import app.fresence.ui.resources.device_link_problem_invalid
import app.fresence.ui.resources.device_link_problem_offline
import app.fresence.ui.resources.device_link_problem_other_server
import app.fresence.ui.resources.device_link_problem_refused
import app.fresence.uikit.limitText
import fresence.errors.v1.ErrorReason

sealed interface LinkProblem {
    data object Offline : LinkProblem
    data object InvalidCode : LinkProblem
    data object OtherServer : LinkProblem
    data object CodeUsed : LinkProblem
    data object Expired : LinkProblem
    data object Refused : LinkProblem
    data object CodeForNewDevice : LinkProblem
    data object CodeFromNewDevice : LinkProblem
    data class Limited(val limit: ClientError.Limit) : LinkProblem
    data object Failed : LinkProblem
}

internal const val REASON_OTHER_SERVER = "other_server"

internal fun Throwable.toLinkProblem(): LinkProblem = when {
    this is ClientError.Offline -> LinkProblem.Offline
    this is ClientError.InvalidCode && reason == REASON_OTHER_SERVER -> LinkProblem.OtherServer
    this is ClientError.InvalidCode && reason == REASON_PROVISION_EXPIRED -> LinkProblem.Expired
    this is ClientError.InvalidCode && reason == REASON_PROVISION_WITHDRAWN -> LinkProblem.Refused
    this is ClientError.InvalidCode && reason == REASON_PROVISION_USED -> LinkProblem.CodeUsed
    this is ClientError.InvalidCode -> LinkProblem.InvalidCode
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
    is LinkProblem.Limited -> limitText(problem.limit)
    LinkProblem.Failed -> Res.string.device_link_problem_failed
}
