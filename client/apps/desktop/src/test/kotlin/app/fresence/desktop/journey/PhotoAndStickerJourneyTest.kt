package app.fresence.desktop.journey

import kotlin.test.Test

class PhotoAndStickerJourneyTest {
    @Test
    fun aPhotoAndANoteReachTheFriendsScreen() = journey("a photo and a sticker to a friend", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.sendsAPhoto()
        bob.opensTheNewPhoto()
        bob.seesThePicture()
        bob.closesThePicture()
        ann.turnsOnTheStickerButton()
        ann.sticksANote("lunch at one")
        bob.sees("lunch at one")
    }
}
