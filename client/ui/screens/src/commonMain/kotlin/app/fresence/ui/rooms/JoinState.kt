package app.fresence.ui.rooms

import app.fresence.model.ClientError
import app.fresence.model.InvitePreviewView
import app.fresence.model.JoinResult
import app.fresence.model.RoomAdmin
import app.fresence.model.RoomId
import app.fresence.model.parseInviteLink
import app.fresence.model.wire
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// joined: the room the link led into; the host opens it. remembered: the server has not answered, the join is queued.
data class JoinUiState(
    val preview: InvitePreviewView?,
    val problem: JoinProblem? = null,
    val joining: Boolean = false,
    val joined: RoomId? = null,
    val remembered: Boolean = false,
    val refused: Boolean = false,
    val serverLeaving: Boolean = false,
) {
    val leaving: Boolean get() = joined != null || remembered || refused
    val dismissible: Boolean get() = !serverLeaving
}

class JoinState(private val agent: RoomAdmin, val link: String) : UiViewModel() {
    private val flow = MutableStateFlow(preview())
    val uiState: StateFlow<JoinUiState> = flow.asStateFlow()

    var ui: JoinUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    val awaited: RoomId? get() = if (ui.remembered && !ui.refused) RoomId(parseInviteLink(link).group_id) else null

    init {
        work.launch {
            agent.model.map { it.serverLeaving }.distinctUntilChanged().collect { leaving -> flow.update { it.copy(serverLeaving = leaving) } }
        }
    }

    fun join() {
        if (ui.preview == null || ui.joining || ui.leaving) return
        ui = ui.copy(joining = true, problem = null)
        work.launch {
            attempt { agent.join(link) }
                .onSuccess { result ->
                    ui = when (result) {
                        is JoinResult.Joined -> ui.copy(joining = false, joined = result.room)
                        JoinResult.Remembered -> ui.copy(joining = false, remembered = true)
                    }
                }
                .onFailure { ui = ui.copy(joining = false, problem = joinProblem(it.asClientError())) }
        }
    }

    fun refuse() {
        if (ui.dismissible) ui = ui.copy(refused = true)
    }

    fun retry() {
        if (ui.leaving) return
        if (ui.preview == null) ui = preview().copy(serverLeaving = ui.serverLeaving) else join()
    }

    private fun preview(): JoinUiState = try {
        JoinUiState(agent.previewInvite(link))
    } catch (e: ClientError) {
        JoinUiState(null, joinProblem(e))
    }
}

private val goneInvite = setOf("invite_revoked", "invite_used", "invite_expired", "invite_missing", "invite_proof_rejected")

fun joinProblem(error: ClientError): JoinProblem = when (error) {
    is ClientError.InvalidCode -> if (error.reason == "other_server") JoinProblem.OtherServer else JoinProblem.InvalidLink
    is ClientError.NotAllowed -> notAllowedProblem(error.reason)
    is ClientError.NotFound -> JoinProblem.Gone
    is ClientError.Failed -> when (error.reason) {
        in goneInvite -> JoinProblem.Gone
        "room_update_needed" -> JoinProblem.UpdateNeeded
        else -> JoinProblem.Failed
    }
    is ClientError.UpgradeRequired -> JoinProblem.UpdateNeeded
    ClientError.Offline, ClientError.NotSent -> JoinProblem.Offline
    is ClientError.Limit -> if (error.reason == ErrorReason.ERROR_REASON_JOIN_REQUEST_QUOTA.wire) JoinProblem.InviteFull else JoinProblem.Failed
    is ClientError.Gone -> JoinProblem.Failed
}

private fun notAllowedProblem(reason: String): JoinProblem = when (reason) {
    "banned" -> JoinProblem.Banned
    in goneInvite -> JoinProblem.Gone
    else -> JoinProblem.Failed
}
