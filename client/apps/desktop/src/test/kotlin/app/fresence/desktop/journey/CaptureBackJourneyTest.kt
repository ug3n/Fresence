package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals

class CaptureBackJourneyTest {
    @Test
    fun backSendsAClipStartedByATapAndThrowsAwayAHeldOne() {
        val camera = ShootingCamera()
        journey("back in the middle of a clip", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.opensTheCamera()
            ann.choosesVideo()
            ann.tapsTheShutter()
            ann.recordsForAWhile()
            ann.goesBack()
            ann.sees("Undo")
            bob.hasPhotosOf(ann, 1)
            bob.step("got the clip whole") { assertEquals(camera.clips.toList(), bob.clipsOf(ann)) }

            ann.goesBackWhileHoldingTheShutter()
            ann.choosesPhoto()
            ann.tapsTheShutter()
            bob.hasPhotosOf(ann, 2)
            ann.step("threw the held clip away") { assertEquals(1, camera.clips.size) }
        }
    }
}
