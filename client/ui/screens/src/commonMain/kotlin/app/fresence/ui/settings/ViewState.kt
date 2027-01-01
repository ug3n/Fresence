package app.fresence.ui.settings

import app.fresence.model.AccountEditing
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.model.PersonUi
import app.fresence.ui.rooms.ownCardUi
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.ui.viewmodel.retryOn
import app.fresence.uikit.attempt
import fresence.content.v1.TileArt
import fresence.local.v1.Config
import fresence.local.v1.OwnQuickAction
import fresence.local.v1.QuickActions
import fresence.local.v1.RoomCat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Clock

data class ViewView(
    val season: Boolean,
    val cat: Boolean,
    val quick: QuickActions = QuickActions(),
    val own: PersonUi? = null,
    val canvases: Map<CanvasSlot, TileArt> = emptyMap(),
)

enum class ViewRow { SEASON, CAT, QUICK_OWN, QUICK_STICKER }

data class ViewUiState(val view: ViewView, val failure: ClientError? = null, val failedRow: ViewRow? = null, val retry: (() -> Unit)? = null)

private val MainCard = RoomId(ByteString.EMPTY)

class ViewState(
    private val agent: AccountEditing,
    private val clock: Clock = Clock.System,
    canvases: StateFlow<Map<CanvasSlot, TileArt>> = MutableStateFlow(emptyMap()),
) : UiViewModel() {
    private val flow = MutableStateFlow(ViewUiState(project(agent.model.value, canvases.value)))
    val uiState: StateFlow<ViewUiState> = flow.asStateFlow()
    var ui: ViewUiState
        get() = flow.value
        private set(value) {
            flow.value = value
        }

    init {
        work.launch {
            combine(agent.model, canvases, ::project).distinctUntilChanged().collect { ui = ui.copy(view = it) }
        }
    }

    fun setSeason(on: Boolean) = edit(ViewRow.SEASON) { it.copy(season_off = !on) }

    fun setCat(on: Boolean) = edit(ViewRow.CAT) { it.copy(room_cat = (it.room_cat ?: RoomCat()).copy(off = !on)) }

    fun setQuickOwn(action: OwnQuickAction) = editQuick(ViewRow.QUICK_OWN) { it.copy(own = action) }

    fun setQuickSticker(on: Boolean) = editQuick(ViewRow.QUICK_STICKER) { it.copy(sticker = on) }

    private fun editQuick(row: ViewRow, change: (QuickActions) -> QuickActions) =
        edit(row) { it.copy(quick_actions = change(it.quick_actions ?: QuickActions())) }

    private fun edit(row: ViewRow, change: (Config) -> Config) {
        ui = ui.copy(failure = null, failedRow = null, retry = null)
        work.launch {
            val thrown = attempt { agent.editConfig(change) }.exceptionOrNull() ?: return@launch
            ui = ui.copy(failure = thrown.asClientError(), failedRow = row, retry = retryOn(thrown) { edit(row, change) })
        }
    }

    private fun project(model: AppModel, canvases: Map<CanvasSlot, TileArt>): ViewView = ViewView(
        season = !model.config.season_off,
        cat = model.config.room_cat?.off != true,
        quick = model.config.quick_actions ?: QuickActions(),
        own = model.me?.takeIf { it.content.main_card != null }?.let { ownCardUi(model, MainCard, clock.now()) },
        canvases = canvases,
    )
}
