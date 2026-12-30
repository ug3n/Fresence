package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val POSTS_A_PERSON_HOLDS = 10

class CaptureFullJourneyTest {
    @Test
    fun fastShotsStopAtTheLastFreePostAndAFullCameraOpensWithoutShooting() {
        val camera = ShootingCamera()
        journey("the camera fills up", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.goesBackAsTheCameraOpens()
            ann.opensTheCamera()
            ann.tapsTheShutterFast(POSTS_A_PERSON_HOLDS + 2)
            bob.hasPhotosOf(ann, POSTS_A_PERSON_HOLDS)
            ann.step("shot no more than it can post") { assertEquals(POSTS_A_PERSON_HOLDS, camera.stills.get()) }

            ann.closesTheCamera()
            ann.seesTheRoomButtonFull()
            ann.opensTheCamera()
            ann.sees("Delete a post to add a new one")
            ann.step("has the camera off") { assertFalse(camera.on) }
            ann.tapsTheShutter()
            ann.step("took no shot with a full camera") { assertEquals(POSTS_A_PERSON_HOLDS, camera.stills.get()) }
        }
    }
}
