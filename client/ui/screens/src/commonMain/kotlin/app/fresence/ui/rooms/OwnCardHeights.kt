package app.fresence.ui.rooms

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import app.fresence.model.RoomId

@Stable
internal class OwnCardHeights {
    private val byRoom = mutableMapOf<RoomId?, MutableIntState>()

    fun of(room: RoomId?): Int = height(room).intValue

    fun report(room: RoomId?, height: Int) {
        height(room).intValue = height
    }

    private fun height(room: RoomId?) = byRoom.getOrPut(room) { mutableIntStateOf(0) }
}
