package app.fresence.desktop.journey

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText

private val RoomTitle = hasTestTag("room_title")
private val Members = hasText("Members") and hasClickAction()
private val RemoveFromRoom = hasText("Remove from room") and hasClickAction()
private val ConfirmRemove = hasText("Remove") and hasClickAction()
private val LeaveRoom = hasText("Leave room") and hasClickAction()
private val ConfirmLeave = hasText("Leave") and hasClickAction()
private val JoinARoom = hasText("Join a room") and hasClickAction()
private val MemberRow = hasTestTag("member_row")

internal fun Device.removesFromTheRoom(friend: Device) = step("removes $friend from the room") {
    opensTheMembers()
    press(hasText(friend.cardName()) and hasClickAction() and hasAnyAncestor(MemberRow))
    press(RemoveFromRoom)
    press(ConfirmRemove)
    stopsSeeing(friend.cardName())
}

internal fun Device.leavesTheRoom() = step("leaves the room") {
    opensTheMembers()
    press(LeaveRoom)
    press(ConfirmLeave)
}

internal fun Device.isToldOfTheRemovalBy(owner: Device) = step("is told of the removal") {
    seesPassing("You were removed from ${owner.model.rooms.first().name.value}")
}

internal fun Device.isNoLongerWith(other: Device) = step("is no longer in a room with $other") {
    await("rooms without $other") {
        val theirs = other.model.me?.account
        model.rooms.none { room -> room.members.any { it.account == theirs } }
    }
    stopsSeeing(other.cardName())
}

internal fun Device.seesOneCardOf(friend: Device) = step("sees one card of $friend") {
    await("one card of $friend") { count(hasText(friend.cardName())) == 1 }
}

internal fun Device.opensTheCopiedInviteFromTheRoomPanel() = step("opens the copied invite from the room panel") {
    press(RoomTitle)
    press(JoinARoom)
}

private fun Device.opensTheMembers() {
    press(RoomTitle)
    press(Members)
}

private fun Device.cardName(): String = checkNotNull(model.me?.content?.main_card?.name)
