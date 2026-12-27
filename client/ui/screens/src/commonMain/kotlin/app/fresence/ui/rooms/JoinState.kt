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

sealed interface JoinPhase {
    data object AsksLink : JoinPhase
    data object Offered : JoinPhase
    data object Joining : JoinPhase
    data class Joined(val room: RoomId) : JoinPhase
    data object QueuedOffline : JoinPhase
    data class Failed(val problem: JoinProblem) : JoinPhase
}

data class JoinUiState(
    val preview: InvitePreviewView?,
    val phase: JoinPhase = JoinPhase.Offered,
    val refused: Boolean = false,
    val serverLeaving: Boolean = false,
) {
    val asksLink: Boolean get() = phase == JoinPhase.AsksLink
    val problem: JoinProblem? get() = (phase as? JoinPhase.Failed)?.problem
    val joining: Boolean get() = phase == JoinPhase.Joining
    val joined: RoomId? get() = (phase as? JoinPhase.Joined)?.room
    val remembered: Boolean get() = phase == JoinPhase.QueuedOffline
    val leaving: Boolean get() = joined != null || remembered || refused
    val dismissible: Boolean get() = !serverLeaving
}

class JoinState(private val agent: RoomAdmin, link: String? = null) : UiViewModel() {
    var link: String? = link
        private set

    private val flow = MutableStateFlow(preview())
    val uiState: StateFlow<JoinUiState> = flow.asStateFlow()

    var ui: JoinUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    val awaited: RoomId? get() = link?.takeIf { ui.remembered && !ui.refused }?.let { RoomId(parseInviteLink(it).group_id) }

    init {
        work.launch {
            agent.model.map { it.serverLeaving }.distinctUntilChanged().collect { leaving -> flow.update { it.copy(serverLeaving = leaving) } }
        }
    }

    fun enter(text: String) {
        if (!ui.asksLink || ui.leaving) return
        link = text.trim()
        ui = preview().copy(serverLeaving = ui.serverLeaving)
    }

    fun join() {
        val link = link ?: return
        if (ui.joining || ui.leaving) return
        if (ui.preview == null) {
            ui = preview().copy(serverLeaving = ui.serverLeaving)
            return
        }
        ui = ui.copy(phase = JoinPhase.Joining)
        work.launch {
            val phase = attempt { agent.join(link) }.fold(
                { result ->
                    when (result) {
                        is JoinResult.Joined -> JoinPhase.Joined(result.room)
                        JoinResult.Remembered -> JoinPhase.QueuedOffline
                    }
                },
                { JoinPhase.Failed(joinProblem(it.asClientError())) },
            )
            ui = ui.copy(phase = phase)
        }
    }

    fun refuse() {
        if (ui.dismissible) ui = ui.copy(refused = true)
    }

    private fun preview(): JoinUiState {
        val link = link ?: return JoinUiState(null, JoinPhase.AsksLink)
        return try {
            JoinUiState(agent.previewInvite(link))
        } catch (e: ClientError) {
            JoinUiState(null, JoinPhase.Failed(joinProblem(e)))
        }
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
