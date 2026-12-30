package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals

class CaptureSoundJourneyTest {
    @Test
    fun theMicrophoneTurnsTheSoundOffForThisVisitWithAFreeOrASecondFinger() {
        val camera = ShootingCamera()
        journey("clips with the sound off", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.opensTheCamera()
            ann.choosesVideo()
            ann.tapsTheShutter()
            ann.tapsTheMicrophone()
            ann.tapsTheMicrophone()
            ann.tapsTheShutter()
            bob.hasPhotosOf(ann, 1)
            ann.step("had the sound off and on again") { assertEquals(listOf(false, true, false), camera.mutes) }

            ann.tapsTheMicrophoneWhileHoldingTheShutter()
            bob.hasPhotosOf(ann, 2)
            ann.holdsTheShutter()
            bob.hasPhotosOf(ann, 3)
            ann.step("recorded the next clip without sound too") { assertEquals(listOf(false, true, false, true), camera.mutes) }

            ann.closesTheCamera()
            ann.opensTheCamera()
            ann.holdsTheShutter()
            bob.hasPhotosOf(ann, 4)
            ann.step("has the sound back in a new visit") { assertEquals(false, camera.mutes.last()) }
        }
    }
}
