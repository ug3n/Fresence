package app.fresence.ui.onboarding

import app.fresence.model.ClientError
import app.fresence.model.DeviceLinking
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.model.SessionState
import app.fresence.model.wire
import app.fresence.ui.linkedAccountLoaded
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LinkRole { NewDevice, ExistingDevice }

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

// code: what the new device shows, null while it is made. linked: the new device got its account. added: the existing
// device appended the new one to the account.
data class LinkDeviceUi(
    val role: LinkRole,
    val code: String? = null,
    val input: String = "",
    val busy: Boolean = false,
    val added: Boolean = false,
    val linked: Boolean = false,
    val problem: LinkProblem? = null,
    val serverLeaving: Boolean = false,
) {
    val canAdd: Boolean get() = input.isNotBlank() && !busy && !added
    val dismissible: Boolean get() = !serverLeaving
}

internal const val REASON_OTHER_SERVER = "other_server"

class LinkDeviceState(private val agent: DeviceLinking, role: LinkRole, input: String = "") : UiViewModel() {
    private val state = MutableStateFlow(LinkDeviceUi(role, input = input))
    val ui: StateFlow<LinkDeviceUi> = state.asStateFlow()
    private var pairing: Job? = null

    init {
        work.launch {
            agent.model.map { it.serverLeaving }.distinctUntilChanged().collect { leaving -> state.update { it.copy(serverLeaving = leaving) } }
        }
        if (role == LinkRole.NewDevice) {
            makeCode()
            work.launch {
                agent.model.map { it.me != null }.distinctUntilChanged().filter { it }.collect { state.update { it.copy(code = null) } }
            }
            work.launch {
                agent.model.first { it.me == null }
                agent.model.first { it.linkedAccountLoaded() }
                state.update { it.copy(linked = true) }
            }
        }
    }

    fun retry() = makeCode()

    // The screen that shows the code owns the pairing: leaving it ends the code, coming back makes a new one.
    fun show() {
        if (state.value.role == LinkRole.NewDevice && pairing == null) makeCode()
    }

    fun dismiss() {
        pairing?.cancel()
        pairing = null
    }

    fun type(text: String) {
        state.update { it.copy(input = text, problem = null) }
    }

    fun add() {
        val current = state.value
        val code = current.input.trim()
        if (!current.canAdd) return
        state.update { it.copy(busy = true, problem = null) }
        work.launch {
            attempt { agent.addDevice(code) }
                .onSuccess { state.update { it.copy(busy = false, added = true, input = "") } }
                .onFailure { error -> state.update { it.copy(busy = false, problem = error.toLinkProblem()) } }
        }
    }

    fun scanned(text: String) {
        type(text.trim())
        add()
    }

    private fun makeCode() {
        pairing?.cancel()
        state.update { it.copy(code = null, problem = null) }
        pairing = work.launch {
            agent.model.first { it.me == null && it.session !is SessionState.Gone }
            attempt { agent.newDeviceCode().collect { code -> state.update { it.copy(code = code) } } }
                .onFailure { error -> state.update { it.copy(code = null, problem = error.toLinkProblem()) } }
        }
    }
}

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
