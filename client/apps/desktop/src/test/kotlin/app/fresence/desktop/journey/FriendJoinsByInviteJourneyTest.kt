package app.fresence.desktop.journey

import kotlin.test.Test

class FriendJoinsByInviteJourneyTest {
    @Test
    fun aFriendPastesTheInviteAndBothSeeEachOther() = journey("a friend joins by invite", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.invitesAFriend()
        ann.givesTheInviteTo(bob)
        ann.closesTheInvite()
        bob.pastesTheInvite()
        bob.joins()
        ann.seesInTheRoom(bob)
        bob.seesInTheRoom(ann)
    }
}
