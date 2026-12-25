package app.fresence.ui.rooms

import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomItem

internal sealed interface HomeMode {
    data object NoRoom : HomeMode

    sealed interface InRoom : HomeMode {
        val room: RoomItem
    }

    data class Cards(override val room: RoomItem) : InRoom

    data class InviteFirst(override val room: RoomItem, val beside: Boolean) : InRoom

    data class Handoff(override val room: RoomItem, val friend: PersonUi) : InRoom

    data class HandedOff(override val room: RoomItem) : InRoom
}

internal fun homeMode(room: RoomItem?, samples: Boolean, wide: Boolean, friend: PersonUi? = null, handedOff: Boolean = false): HomeMode = when {
    room == null -> HomeMode.NoRoom
    friend != null && !wide -> HomeMode.Handoff(room, friend)
    handedOff && !wide -> HomeMode.HandedOff(room)
    samples && room.alone && room.canInvite -> HomeMode.InviteFirst(room, beside = wide)
    else -> HomeMode.Cards(room)
}
