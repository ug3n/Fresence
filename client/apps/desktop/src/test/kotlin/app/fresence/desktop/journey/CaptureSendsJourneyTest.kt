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

            ann.takesTheLastShotBack()
            bob.hasPhotosOf(ann, 2)
            ann.opensItsPosts()
            ann.opensTheFirstClipOfItsPosts()
            ann.deletesTheOpenedShot()
            bob.hasPhotosOf(ann, 1)
            ann.opensTheFirstClipOfItsPosts()
            ann.showsTheOpenedShotAlsoIn("Second")
            bob.step("keeps the other clip") { assertContains(camera.clips, bob.clipsOf(ann).single()) }
        }
    }
}
