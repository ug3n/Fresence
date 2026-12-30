package app.fresence.desktop.journey

import java.awt.Color
import kotlin.test.Test

private const val ROOM = "Lisbon trip"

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
            ann.swipesToTheOtherPhoto()
            ann.tapsThePictureAndKeepsTheControls()
            ann.swipesToTheOtherPhoto()
            ann.deletesTheShownPhoto()
            ann.takesTheDeleteBack()
            ann.deletesTheShownPhoto()
            bob.hasPhotosOf(ann, 1)
            ann.throwsThePictureUpAndAway()
        }

    @Test
    fun onAComputerThePhotoOpenInTheCardChangesItsRoomsAndIsDeleted() =
        journey("changing and deleting an own photo in the card on a computer", computer("ann"), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.hasRoom(ROOM)
            ann.sendsAPhoto()
            ann.sendsAPhoto()
            bob.hasPhotosOf(ann, 2)
            ann.opensItsTwoPhotos()
            ann.showsThePhotoInOneMoreRoom(ROOM)
            ann.deletesTheShownPhoto()
            ann.takesTheDeleteBack()
            ann.deletesTheShownPhoto()
            bob.hasPhotosOf(ann, 1)
            ann.closesThePicture()
        }

    @Test
    fun onAComputerAPhotoIsPickedFromTheThumbnailLinesInTheCard() =
        journey("picking a photo from the thumbnail lines in the card", computer("ann"), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.sendsAPhoto(Color.GREEN)
            repeat(4) { ann.sendsAPhoto() }
            bob.hasPhotosOf(ann, 5)
            ann.opensItsFivePhotos()
            ann.picksTheOldestThumbnail(Color.GREEN)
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
