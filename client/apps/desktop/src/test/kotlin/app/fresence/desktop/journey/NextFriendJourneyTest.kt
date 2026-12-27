package app.fresence.desktop.journey

import kotlin.test.Test

class NextFriendJourneyTest {
    @Test
    fun theNewPhotosOfTwoFriendsAreSeenInOneGo() =
        journey("going from the photo of one friend to the next", phone("ann"), computer("bob"), computer("cid")) { (ann, bob, cid) ->
            listOf(ann, bob, cid).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            cid.isCalled("Cid")
            ann.hasFriend(bob)
            ann.hasFriend(cid)
            listOf(bob, cid).forEach { friend ->
                friend.sendsAPhoto()
                ann.hasPhotosOf(friend, 1)
            }
            ann.opensTheTopNewPhoto()
            ann.seesThePicture()
            ann.swipesToTheNextFriend()
            ann.swipesBackToTheFriendBefore()
            ann.goesToTheNextFriendByTheirAvatar()
            ann.seesThePicture()
            ann.closesThePicture()
            ann.hasNoNewPhotos()
        }
}
