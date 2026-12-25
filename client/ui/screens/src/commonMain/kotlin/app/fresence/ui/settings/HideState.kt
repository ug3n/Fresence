package app.fresence.ui.settings

import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.detectsDnd
import app.fresence.model.isKnownPlayer
import app.fresence.model.withPlayer
import app.fresence.model.withShownApp
import app.fresence.protocol.HIDE_PACKS
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import fresence.content.v1.HideSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class HideView(
    val rules: List<String>,
    val packs: List<String>,
    val packOff: Set<String>,
    val apps: List<String>,
    val detectDnd: Boolean,
    val players: List<String> = emptyList(),
    val playersOff: Set<String> = emptySet(),
    val shownApps: List<String> = emptyList(),
) {
    fun sharesPlayer(app: InstalledApp): Boolean = if (isKnownPlayer(app.id)) app.id !in playersOff else app.id in players
}

enum class HideRow { MUSIC, APPS, DND, WORDS, WORD_REMOVE, HIDDEN_APPS, PACK }

data class HideTarget(val row: HideRow, val pack: String? = null)

data class HideFailure(val error: ClientError, val retry: (() -> Unit)? = null)

data class HideUiState(val view: HideView, val failed: Map<HideTarget, HideFailure> = emptyMap()) {
    fun failure(row: HideRow, pack: String? = null): ClientError? = failed[HideTarget(row, pack)]?.error

    fun retry(row: HideRow, pack: String? = null): (() -> Unit)? = failed[HideTarget(row, pack)]?.retry
}

class HideState(private val agent: AccountEditing) : UiViewModel() {
    private val flow = MutableStateFlow(HideUiState(project(agent.model.value)))
    val uiState: StateFlow<HideUiState> = flow.asStateFlow()
    var ui: HideUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { ui = ui.copy(view = it) }
        }
    }

    fun addRule(input: String) = editHide(HideRow.WORDS) { it.withRule(input) }

    fun removeRule(rule: String) = editHide(HideRow.WORD_REMOVE) { it.copy(rules = it.rules - rule) }

    fun setPack(id: String, on: Boolean) = editHide(HideRow.PACK, id) { it.copy(packs = it.packs.toggled(id, on)) }

    fun setPackRule(rule: String, on: Boolean) =
        editHide(HideRow.PACK, HIDE_PACKS.entries.firstOrNull { rule in it.value }?.key) { it.copy(pack_off = it.pack_off.toggled(rule, !on)) }

    fun setApps(ids: List<String>, on: Boolean) = editHide(HideRow.HIDDEN_APPS) { hide ->
        hide.copy(apps = ids.fold(hide.apps) { apps, id -> apps.toggled(id, on) })
    }

    fun setPlayers(ids: List<String>, on: Boolean) {
        act(HideTarget(HideRow.MUSIC)) { agent.editConfig { config -> ids.fold(config) { c, id -> c.withPlayer(id, on, isKnownPlayer(id)) } } }
    }

    fun setShownApps(ids: List<String>, on: Boolean) {
        act(HideTarget(HideRow.APPS)) { agent.editConfig { config -> ids.fold(config) { c, id -> c.withShownApp(id, on) } } }
    }

    fun setDetectDnd(on: Boolean) {
        act(HideTarget(HideRow.DND)) { agent.editConfig { it.copy(detect_dnd = on) } }
    }

    fun leave() {
        if (ui.failed.isNotEmpty()) ui = ui.copy(failed = emptyMap())
    }

    private fun editHide(row: HideRow, pack: String? = null, edit: (HideSettings) -> HideSettings) {
        act(HideTarget(row, pack)) {
            agent.editAccount(null) { content -> content.copy(hide = edit(content.hide ?: HideSettings()).takeUnless { it == HideSettings() }) }
        }
    }

    private fun act(target: HideTarget, action: suspend () -> Unit) {
        ui = ui.copy(failed = ui.failed - target)
        work.launch {
            val thrown = attempt(action).exceptionOrNull() ?: return@launch
            ui = ui.copy(failed = ui.failed + (target to HideFailure(thrown.asClientError(), retryOn(thrown) { act(target, action) })))
        }
    }

    private fun project(model: AppModel): HideView {
        val hide = model.me?.content?.hide
        return HideView(
            rules = hide?.rules.orEmpty(),
            packs = hide?.packs.orEmpty(),
            packOff = hide?.pack_off.orEmpty().toSet(),
            apps = hide?.apps.orEmpty(),
            detectDnd = model.config.detectsDnd,
            players = model.config.players,
            playersOff = model.config.players_off.toSet(),
            shownApps = model.config.shown_apps,
        )
    }
}

internal fun HideSettings.withRule(input: String): HideSettings {
    val rule = input.trim()
    if (rule.isEmpty() || rules.any { it.equals(rule, ignoreCase = true) }) return this
    return copy(rules = rules + rule)
}

internal fun List<String>.toggled(item: String, on: Boolean): List<String> = (this - item).let { if (on) it + item else it }
