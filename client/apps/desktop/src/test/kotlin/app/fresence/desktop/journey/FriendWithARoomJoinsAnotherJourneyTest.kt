package app.fresence.desktop.journey

import kotlin.test.Test

class FriendWithARoomJoinsAnotherJourneyTest {
    @Test
    fun aFriendWithARoomJoinsAnotherFromTheRoomPanel() = journey("a friend with a room joins another", computer("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        bob.invitesAFriend()
        bob.closesTheInvite()
        ann.invitesAFriend()
        ann.givesTheInviteTo(bob)
        ann.closesTheInvite()
        bob.opensTheCopiedInviteFromTheRoomPanel()
        bob.joins()
        ann.seesInTheRoom(bob)
        bob.seesInTheRoom(ann)
    }
}
