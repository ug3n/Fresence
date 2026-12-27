package app.fresence.desktop.journey

import kotlin.test.Test

class OfflinePhotoJourneyTest {
    @Test
    fun aPhotoPostedOfflineSurvivesARestartAndArrivesOnce() = journey("a photo posted offline", phone("ann"), computer("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.losesTheNetwork()
        ann.sendsAPhoto()
        ann.restartsTheApp()
        ann.keepsOnePhotoWaiting()
        bob.hasNoPhotoOf(ann)
        ann.getsTheNetworkBack()
        bob.opensTheNewPhoto()
        bob.seesThePicture()
        ann.hasNothingLeftToSend()
        bob.hasOnePhotoOf(ann)
    }
}
