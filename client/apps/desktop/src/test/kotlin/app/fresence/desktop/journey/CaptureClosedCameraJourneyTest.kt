package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CLIP_OF_MANY_CHUNKS = 400_000

private const val CLIP_OVER_HALF_THE_QUOTA = 250 * 1024
private val ROOM_FOR_ONE_CLIP = mapOf("FRESENCE_MEDIA_ACCOUNT_QUOTA" to "${400 * 1024}")

private val SendingButton = hasContentDescription("Connection and sending") and hasClickAction()
private val RetryButton = hasText("Retry") and hasClickAction()

class CaptureClosedCameraJourneyTest {
    @Test
    fun aClipOnAStallingNetworkArrivesWholeWhenTheCameraClosesBeforeItsFileIsWritten() {
        val camera = ShootingCamera(CLIP_OF_MANY_CHUNKS)
        journey("a clip outlives the camera", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.itsNetworkStallsAfter(CLIP_OF_MANY_CHUNKS / 2)
            camera.holdsBackItsFiles()

            ann.holdsTheRoomButton()
            ann.closesTheCamera()
            ann.step("closed before the file was written") { assertEquals(emptyList(), camera.clips.toList()) }
            camera.writesItsFiles()
            ann.itsStalledNetworkFlowsAgain()

            bob.hasPhotosOf(ann, 1)
            bob.step("got the clip whole") { assertEquals(camera.clips.toList(), bob.clipsOf(ann)) }
        }
    }

    @Test
    fun aClipRefusedForLackOfSpaceGoesOutOnceRoomIsFreedThoughTheCameraClosed() {
        val camera = ShootingCamera(CLIP_OVER_HALF_THE_QUOTA)
        val ann = phone("ann", camera = camera)
        journey("a refused clip is retried", ann, computer("bob"), serverEnv = ROOM_FOR_ONE_CLIP) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.holdsTheRoomButton()
            bob.hasPhotosOf(ann, 1)

            ann.holdsTheShutter()
            ann.sees("Retry")
            ann.closesTheCamera()
            ann.step("opens what is being sent") { ann.press(SendingButton) }
            ann.sees("Your storage is full")
            ann.step("retries while still over the quota") { ann.press(RetryButton) }
            ann.stopsSeeing("Your storage is full")
            ann.step("opens what is being sent again") { ann.press(SendingButton) }
            ann.sees("Your storage is full")
            ann.sees("Retry")
            bob.hasPhotosOf(ann, 1)

            val first = ann.model.media.items.values.flatten().first().ref.id
            ann.step("deletes the first clip") { ann.engine { deleteMedia(first) } }

            bob.step("has another clip in its place") {
                bob.await("the second clip") {
                    val ids = bob.model.media.items.values.flatten().map { it.ref.id }.toSet()
                    ids.size == 1 && first !in ids
                }
            }
            bob.step("got the second clip whole") { assertEquals(listOf(camera.clips.last()), bob.clipsOf(ann)) }
        }
    }
}
