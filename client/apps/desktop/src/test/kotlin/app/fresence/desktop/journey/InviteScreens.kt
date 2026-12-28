package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.ui.rooms.JOIN_LINK_TAG

private val InviteAFriend = hasText("Invite a friend") and hasClickAction()
private val HaveInvite = hasText("I have an invite") and hasClickAction()
private val Join = hasText("Join") and hasClickAction()
private const val INVITE_SHEET = "Copy link"
private const val JOIN_SHEET = "Not now"

internal fun Device.invitesAFriend() = step("invites a friend") {
    press(InviteAFriend)
    sees(INVITE_SHEET)
}

internal fun Device.invitesFromTheRoomPanel() = step("invites from the room panel") {
    press(hasTestTag("room_title"))
    press(hasText("Invite") and hasClickAction())
    sees(INVITE_SHEET)
}

internal fun Device.givesTheInviteTo(friend: Device) = step("gives the invite to $friend") {
    friend.putsOnTheClipboard(friend.readsTheCodeOf(this))
}

internal fun Device.closesTheInvite() = step("closes the invite") {
    pressesEscapeInTheDialog()
    stopsSeeing(INVITE_SHEET)
}

internal fun Device.pastesTheInvite() = step("pastes the invite") {
    press(HaveInvite)
    pastesIntoTheField(JOIN_LINK_TAG)
}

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
