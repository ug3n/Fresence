package app.fresence.desktop.journey

import kotlin.test.Test

class KickAndLeaveJourneyTest {
    @Test
    fun aRemovedFriendAndALeavingOneAreGoneOnBothSides() = journey("a kick and a leave", computer("ann"), phone("bob", song = "Song on repeat")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.sees("Song on repeat")
        ann.removesFromTheRoom(bob)
        bob.isToldOfTheRemovalBy(ann)
        bob.isNoLongerWith(ann)
        ann.hasFriend(bob)
        bob.leavesTheRoom()
        bob.isNoLongerWith(ann)
        ann.isNoLongerWith(bob)
    }
}
