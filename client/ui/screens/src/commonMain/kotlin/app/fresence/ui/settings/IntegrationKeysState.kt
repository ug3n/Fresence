package app.fresence.ui.settings

import app.fresence.model.ClientError
import app.fresence.model.IntegrationKeyring
import app.fresence.model.IntegrationsState
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import app.fresence.uikit.confirm.ConfirmedAct
import app.fresence.uikit.confirm.ConfirmedActions
import app.fresence.uikit.confirm.InPlace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val KEY_REJECTED = "key_rejected"
private const val KEY_INVALID = "key_invalid"

data class ProviderRow(val provider: String, val tail: String?) {
    val connected: Boolean get() = tail != null
}

data class IntegrationsView(val providers: List<ProviderRow>)

enum class KeyProblem { Rejected, Invalid }

data class KeyEntry(
    val provider: String,
    val text: String = "",
    val checking: Boolean = false,
    val problem: KeyProblem? = null,
    val failure: ClientError? = null,
)

data class IntegrationsUiState(
    val view: IntegrationsView,
    val entry: KeyEntry? = null,
    val removing: String? = null,
    val failed: Map<String, SettingsFailure> = emptyMap(),
)

class IntegrationKeysState(private val agent: IntegrationKeyring, private val confirmed: ConfirmedActions = InPlace) : UiViewModel() {
    private val flow = MutableStateFlow(IntegrationsUiState(project(agent.integrations.value)))
    val uiState: StateFlow<IntegrationsUiState> = flow.asStateFlow()
    var ui: IntegrationsUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        work.launch {
            agent.integrations.map(::project).distinctUntilChanged().collect { view ->
                ui = ui.copy(view = view)
            }
        }
    }

    fun connect(provider: String) {
        ui = ui.copy(entry = KeyEntry(provider))
    }

    fun typed(text: String) {
        val entry = ui.entry?.takeUnless { it.checking } ?: return
        ui = ui.copy(entry = entry.copy(text = text.filterNot { it.isWhitespace() }, problem = null, failure = null))
    }

    fun pasted(text: String) {
        typed(text)
        save()
    }

    fun cancelEntry() {
        if (ui.entry?.checking == false) ui = ui.copy(entry = null)
    }

    fun save() {
        val entry = ui.entry?.takeUnless { it.checking } ?: return
        if (entry.text.isEmpty()) {
            ui = ui.copy(entry = entry.copy(problem = KeyProblem.Invalid))
            return
        }
        ui = ui.copy(entry = entry.copy(checking = true, problem = null, failure = null))
        work.launch {
            val failure = attempt { agent.addIntegrationKey(entry.provider, entry.text) }.exceptionOrNull()?.asClientError()
            ui = when {
                failure == null -> ui.copy(entry = null)
                else -> failed(entry, failure)
            }
        }
    }

    fun askRemove(provider: String) {
        if (ui.view.providers.any { it.provider == provider && it.connected }) ui = ui.copy(removing = provider)
    }

    fun cancelRemove() {
        ui = ui.copy(removing = null)
    }

    fun confirmRemove() {
        val provider = ui.removing ?: return
        ui = ui.copy(removing = null)
        remove(provider)
    }

    fun leave() {
        if (ui.failed.isNotEmpty()) ui = ui.copy(failed = emptyMap())
    }

    private fun failed(entry: KeyEntry, failure: ClientError): IntegrationsUiState {
        val problem = when ((failure as? ClientError.Failed)?.reason) {
            KEY_REJECTED -> KeyProblem.Rejected
            KEY_INVALID -> KeyProblem.Invalid
            else -> null
        }
        return if (problem != null) {
            ui.copy(entry = entry.copy(checking = false, problem = problem))
        } else {
            ui.copy(entry = entry.copy(checking = false, failure = failure))
        }
    }

    private fun remove(provider: String) {
        ui = ui.copy(failed = ui.failed - provider)
        work.launch {
            val failure = attempt { confirmed.finish(ConfirmedAct.RemoveKey, provider) { agent.removeIntegrationKey(provider) } }
                .exceptionOrNull()?.asClientError() ?: return@launch
            ui = ui.copy(failed = ui.failed + (provider to SettingsFailure(failure)))
        }
    }

    private fun project(keys: IntegrationsState) = IntegrationsView(
        IntegrationProviders.map { it.id }.map { provider -> ProviderRow(provider, keys.own.firstOrNull { it.provider == provider }?.tail) },
    )
}
