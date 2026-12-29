package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class CaptureSendsJourneyTest {
    @Test
    fun holdsAndATapAreSentAtOnceAndASentShotCanBeTakenBackDeletedAndShared() {
        val camera = ShootingCamera()
        journey("phone camera shots to a friend", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.hasRoom("Second")

            ann.holdsTheRoomButton()
            bob.hasPhotosOf(ann, 1)
            ann.holdsTheShutter()
            bob.hasPhotosOf(ann, 2)
            bob.step("got both clips whole") { assertEquals(camera.clips.toSet(), bob.clipsOf(ann).toSet()) }
            ann.tapsTheShutter()
            bob.hasPhotosOf(ann, 3)
            bob.step("got the tapped shot as a photo") { assertEquals(1, bob.photosCountOf(ann)) }

            ann.takesTheLastShotBack()
            bob.hasPhotosOf(ann, 2)
            ann.opensItsPosts()
            ann.opensTheFirstClipOfItsPosts()
            ann.deletesTheOpenedShot()
            bob.hasPhotosOf(ann, 1)
            ann.opensTheFirstClipOfItsPosts()
            ann.step("has nothing in Second yet") { assertEquals(0, ann.ownPostsIn("Second")) }
            ann.showsTheOpenedShotAlsoIn("Second")
            bob.step("keeps the other clip") { assertContains(camera.clips, bob.clipsOf(ann).single()) }
        }
    }
}
