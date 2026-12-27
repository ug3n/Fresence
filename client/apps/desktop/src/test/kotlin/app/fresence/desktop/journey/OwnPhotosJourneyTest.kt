package app.fresence.desktop.journey

import kotlin.test.Test

class OwnPhotosJourneyTest {
    @Test
    fun aPhotoIsDeletedFromTheCardAndTheFriendLosesItOnlyAfterUndo() =
        journey("deleting an own photo from the card", phone("ann"), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.sendsAPhoto()
            ann.sendsAPhoto()
            bob.hasPhotosOf(ann, 2)
            ann.opensItsTwoPhotos()
            ann.deletesTheShownPhoto()
            ann.takesTheDeleteBack()
            ann.deletesTheShownPhoto()
            bob.hasPhotosOf(ann, 1)
            ann.closesThePicture()
        }

    @Test
    fun aPhotoIsDeletedInTwoTapsFromTheCameraMenu() = journey("deleting an own photo from the camera menu", phone("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.sendsAPhoto()
        bob.hasPhotosOf(ann, 1)
        ann.opensItsPhotoFromTheCameraMenu()
        ann.seesThePicture()
        ann.deletesTheShownPhoto()
        bob.hasPhotosOf(ann, 0)
    }
}
