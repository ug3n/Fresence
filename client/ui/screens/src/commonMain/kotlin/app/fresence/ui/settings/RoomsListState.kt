package app.fresence.ui.settings

import app.fresence.model.AppModel
import app.fresence.model.ModelSource
import app.fresence.model.RoomId
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.Names
import app.fresence.ui.model.presenceOf
import app.fresence.ui.viewmodel.UiViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

// online: the other members seen online now, null for one with no card name yet.
data class RoomListRow(val id: RoomId, val name: String, val online: List<String?>, val broken: Boolean = false)

data class RoomsListUiState(val rows: List<RoomListRow>)

class RoomsListState(agent: ModelSource, private val clock: Clock) : UiViewModel() {
    private val flow = MutableStateFlow(RoomsListUiState(roomListRows(agent.model.value, clock.now())))
    val uiState: StateFlow<RoomsListUiState> = flow.asStateFlow()

    init {
        work.launch {
            agent.model.map { roomListRows(it, clock.now()) }.distinctUntilChanged().collect { flow.value = RoomsListUiState(it) }
        }
    }
}

fun roomListRows(model: AppModel, now: Instant): List<RoomListRow> {
    val me = model.me?.account
    return model.rooms.filterNot { it.joining }.map { room ->
        val names = Names(model, room.id)
        val online = room.members.filter { it.account != me && !it.gone && presenceOf(model, room.id, it.account, now) == MemberPresence.Online }
        RoomListRow(room.id, room.name.value, online.map { names[it.account] }, room.broken != null)
    }
}
