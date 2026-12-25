package app.fresence.ui.settings

import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import fresence.local.v1.Config
import fresence.local.v1.RoomCat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class ViewView(val season: Boolean, val cat: Boolean)

enum class ViewRow { SEASON, CAT }

data class ViewUiState(val view: ViewView, val failure: ClientError? = null, val failedRow: ViewRow? = null, val retry: (() -> Unit)? = null)

class ViewState(private val agent: AccountEditing) : UiViewModel() {
    private val flow = MutableStateFlow(ViewUiState(project(agent.model.value)))
    val uiState: StateFlow<ViewUiState> = flow.asStateFlow()
    var ui: ViewUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { ui = ui.copy(view = it) }
        }
    }

    fun setSeason(on: Boolean) = edit(ViewRow.SEASON) { it.copy(season_off = !on) }

    fun setCat(on: Boolean) = edit(ViewRow.CAT) { it.copy(room_cat = (it.room_cat ?: RoomCat()).copy(off = !on)) }

    private fun edit(row: ViewRow, change: (Config) -> Config) {
        ui = ui.copy(failure = null, failedRow = null, retry = null)
        work.launch {
            val thrown = attempt { agent.editConfig(change) }.exceptionOrNull() ?: return@launch
            ui = ui.copy(failure = thrown.asClientError(), failedRow = row, retry = retryOn(thrown) { edit(row, change) })
        }
    }

    private fun project(model: AppModel): ViewView = ViewView(season = !model.config.season_off, cat = model.config.room_cat?.off != true)
}
