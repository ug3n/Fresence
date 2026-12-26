package app.fresence.ui.rooms

import app.fresence.model.AppModel
import app.fresence.model.RoomId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

class AwaitedJoin {
    private val wait = MutableStateFlow<RoomId?>(null)
    private val sheetsFromLinks = MutableStateFlow(0)

    val linkSheets: StateFlow<Int> = sheetsFromLinks.asStateFlow()

    fun linkSheetOpened() {
        sheetsFromLinks.update { it + 1 }
    }

    fun <T> endedBy(requests: Flow<T>): Flow<T> = requests.onEach { end() }

    fun hold(room: RoomId) {
        wait.value = room
    }

    fun end() {
        wait.value = null
    }

    fun listed(model: Flow<AppModel>): Flow<RoomId?> =
        combine(model, wait) { now, held -> held?.takeIf { now.rooms.any { room -> room.id == held && !room.refused } } }

    fun take(room: RoomId): Boolean = wait.compareAndSet(room, null)
}
