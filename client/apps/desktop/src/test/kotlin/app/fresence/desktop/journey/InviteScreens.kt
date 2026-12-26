package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText

private val InviteAFriend = hasText("Invite a friend") and hasClickAction()
private val PasteInvite = hasText("Paste invite") and hasClickAction()
private val Join = hasText("Join") and hasClickAction()
private const val INVITE_SHEET = "Copy link"
private const val JOIN_SHEET = "Not now"

internal fun Device.invitesAFriend() = step("invites a friend") {
    press(InviteAFriend)
    sees(INVITE_SHEET)
}

internal fun Device.givesTheInviteTo(friend: Device) = step("gives the invite to $friend") {
    friend.putsOnTheClipboard(friend.readsTheCodeOf(this))
}

internal fun Device.closesTheInvite() = step("closes the invite") {
    pressesEscapeInTheDialog()
    stopsSeeing(INVITE_SHEET)
}

internal fun Device.pastesTheInvite() = step("pastes the invite") { press(PasteInvite) }

internal fun Device.joins() = step("joins") {
    press(Join)
    stopsSeeing(JOIN_SHEET)
}

internal fun Device.seesInTheRoom(friend: Device) = step("sees $friend in the room") {
    await("room with $friend") {
        val theirs = friend.model.me?.account
        model.rooms.any { room -> !room.joining && room.members.any { it.account == theirs } }
    }
    sees(checkNotNull(friend.model.me?.content?.main_card?.name))
}
