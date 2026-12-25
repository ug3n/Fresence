package app.fresence.ui.connection

import app.fresence.model.AccountEditing
import app.fresence.model.ClientError
import app.fresence.model.REASON_ACCOUNT_IN_USE
import app.fresence.model.REASON_SERVER_ADDRESS
import app.fresence.model.REASON_SERVER_INSECURE
import app.fresence.model.REASON_SERVER_MOVING
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ServerProblem { Unreachable, Address, Insecure, InUse, Moving, Failed }

// done: the server is the one asked for and the dialog leaves. A move keeps busy until the host starts over.
data class ServerUi(
    val input: String,
    val busy: Boolean = false,
    val problem: ServerProblem? = null,
    val done: Boolean = false,
    val leaving: Boolean = false,
) {
    val canUse: Boolean get() = input.isNotBlank() && !busy && !done
    val dismissible: Boolean get() = !leaving
}

class ServerState(private val agent: AccountEditing) : UiViewModel() {
    private val current = agent.model.value.server.removePrefix("https://")
    private val state = MutableStateFlow(ServerUi(current))
    val ui: StateFlow<ServerUi> = state.asStateFlow()

    init {
        work.launch {
            agent.model.map { it.serverLeaving }.distinctUntilChanged().collect { leaving -> state.update { it.copy(leaving = leaving) } }
        }
    }

    fun type(text: String) {
        state.update { if (it.busy || it.done) it else it.copy(input = text, problem = null) }
    }

    fun use() {
        val asked = state.value
        if (!asked.canUse) return
        val address = asked.input.trim()
        if (address == current) {
            state.update { it.copy(done = true) }
            return
        }
        state.update { it.copy(busy = true, problem = null) }
        work.launch {
            attempt { agent.useServer(address) }
                .onSuccess { state.update { it.copy(done = true) } }
                .onFailure { error -> state.update { it.copy(busy = false, problem = error.toProblem()) } }
        }
    }
}

private fun Throwable.toProblem(): ServerProblem = when {
    this is ClientError.Offline -> ServerProblem.Unreachable
    this is ClientError.NotAllowed && reason == REASON_ACCOUNT_IN_USE -> ServerProblem.InUse
    this is ClientError.Failed && reason == REASON_SERVER_ADDRESS -> ServerProblem.Address
    this is ClientError.Failed && reason == REASON_SERVER_INSECURE -> ServerProblem.Insecure
    this is ClientError.Failed && reason == REASON_SERVER_MOVING -> ServerProblem.Moving
    else -> ServerProblem.Failed
}
