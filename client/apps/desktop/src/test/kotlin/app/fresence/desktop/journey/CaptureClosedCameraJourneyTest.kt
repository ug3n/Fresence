package app.fresence.desktop.journey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

private const val CLIP_OF_MANY_CHUNKS = 400_000
private val SLOW_CHUNK = 40.milliseconds

class CaptureClosedCameraJourneyTest {
    @Test
    fun aClipOnASlowNetworkArrivesWholeWhenTheCameraClosesBeforeItsFileIsWritten() {
        val camera = ShootingCamera(CLIP_OF_MANY_CHUNKS)
        journey("a clip outlives the camera", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.getsASlowNetwork(SLOW_CHUNK)
            camera.holdsBackItsFiles()

            ann.holdsTheRoomButton()
            ann.closesTheCamera()
            ann.step("closed before the file was written") { assertEquals(emptyList(), camera.clips.toList()) }
            camera.writesItsFiles()

            bob.hasPhotosOf(ann, 1)
            bob.step("got the clip whole") { assertEquals(camera.clips.toList(), bob.clipsOf(ann)) }
        }
    }
}
