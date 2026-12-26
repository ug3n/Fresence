package app.fresence.ui.onboarding

import app.fresence.model.AccountCodeStep
import app.fresence.model.ClientError
import app.fresence.model.DeviceLinking
import app.fresence.model.LinkCodeSide
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.attempt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AccountShowUi {
    data object Making : AccountShowUi

    data class Showing(val code: String) : AccountShowUi

    data class Confirm(val check: String, val linking: Boolean = false) : AccountShowUi

    data object Done : AccountShowUi

    data class Stopped(val problem: LinkProblem) : AccountShowUi
}

class AccountShowState(private val agent: DeviceLinking) : UiViewModel() {
    private val state = MutableStateFlow<AccountShowUi>(AccountShowUi.Making)
    val ui: StateFlow<AccountShowUi> = state.asStateFlow()
    private var pairing: Job? = null
    private var request: AccountCodeStep.Request? = null

    init {
        show()
    }

    fun show() {
        if (pairing == null && state.value != AccountShowUi.Done) retry()
    }

    fun retry() {
        pairing?.cancel()
        state.value = AccountShowUi.Making
        pairing = work.launch {
            attempt {
                agent.accountCode().collect { step ->
                    state.value = when (step) {
                        is AccountCodeStep.Code -> AccountShowUi.Showing(step.code)
                        is AccountCodeStep.Request -> AccountShowUi.Confirm(step.check).also { request = step }
                    }
                }
            }
                .onSuccess { state.value = AccountShowUi.Done }
                .onFailure { state.value = AccountShowUi.Stopped(it.toLinkProblem()) }
        }
    }

    fun link() {
        val current = state.value as? AccountShowUi.Confirm ?: return
        if (current.linking) return
        state.value = current.copy(linking = true)
        request?.confirm?.invoke()
    }

    fun dismiss() {
        pairing?.cancel()
        pairing = null
    }
}

sealed interface AccountScanUi {
    // ignored: the code already answered, the camera keeps reading it.
    data class Scanning(val ignored: String? = null, val problem: LinkProblem? = null) : AccountScanUi

    data class Confirm(val code: String, val adding: Boolean = false, val problem: LinkProblem? = null, val serverLeaving: Boolean = false) : AccountScanUi

    data object Done : AccountScanUi
}

class AccountScanState(private val agent: DeviceLinking, link: String = "") : UiViewModel() {
    private val state = MutableStateFlow<AccountScanUi>(AccountScanUi.Scanning())
    val ui: StateFlow<AccountScanUi> = state.asStateFlow()

    init {
        work.launch {
            agent.model.map { it.serverLeaving }.distinctUntilChanged().collect { leaving ->
                state.update { if (it is AccountScanUi.Confirm) it.copy(serverLeaving = leaving) else it }
            }
        }
        paste(link)
    }

    fun scanned(text: String) {
        val current = state.value as? AccountScanUi.Scanning ?: return
        if (text.trim() != current.ignored) paste(text)
    }

    fun paste(text: String) {
        val code = text.trim()
        if (code.isEmpty() || state.value !is AccountScanUi.Scanning) return
        state.value = try {
            if (agent.linkCodeSide(code) == LinkCodeSide.NewDevice) {
                AccountScanUi.Confirm(code)
            } else {
                AccountScanUi.Scanning(code, LinkProblem.CodeForNewDevice)
            }
        } catch (e: ClientError.InvalidCode) {
            // addDevice moves a device that is alone to the server of a new device's code.
            if (e.reason == REASON_OTHER_SERVER) AccountScanUi.Confirm(code) else AccountScanUi.Scanning(code, e.toLinkProblem())
        }
    }

    fun link() {
        val current = state.value as? AccountScanUi.Confirm ?: return
        if (current.adding) return
        state.value = current.copy(adding = true, problem = null)
        work.launch {
            attempt { agent.addDevice(current.code) }
                .onSuccess { state.value = AccountScanUi.Done }
                .onFailure { error -> state.value = current.copy(problem = error.toLinkProblem()) }
        }
    }

    fun cancel() {
        val current = state.value as? AccountScanUi.Confirm ?: return
        if (!current.adding) state.value = AccountScanUi.Scanning(ignored = current.code)
    }
}
