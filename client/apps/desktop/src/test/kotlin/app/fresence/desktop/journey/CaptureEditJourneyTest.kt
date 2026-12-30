package app.fresence.desktop.journey

import app.fresence.desktop.ffmpeg.FfmpegClipMaker
import app.fresence.desktop.tempDir
import kotlinx.coroutines.runBlocking
import okio.ByteString
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val TRIMMED_AT_MOST = 2.5.seconds

private fun lengthOf(clip: ByteString): Duration {
    val file = tempDir("fresence-edited").resolve("clip.mp4").apply { writeBytes(clip.toByteArray()) }
    return runBlocking { checkNotNull(FfmpegClipMaker.open(file.toString())).length }
}

private fun Device.gotTheCutClip(friend: Device, camera: ShootingCamera) = step("got the cut clip of $friend alone") {
    val got = clipsOf(friend).single()
    assertTrue(got !in camera.clips, "the clip arrived as it was shot")
    val length = lengthOf(got)
    assertTrue(length <= TRIMMED_AT_MOST, "the clip arrived $length long")
}

class CaptureEditJourneyTest {
    @Test
    fun aSentClipIsEditedSentAsItWasOrDeletedAndTheFriendEndsWithOnePostForEachKept() {
        val camera = ShootingCamera()
        journey("edit of a sent clip", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.holdsTheRoomButton()
            bob.hasPhotosOf(ann, 1)

            ann.editsTheLastClip()
            bob.hasPhotosOf(ann, 0)
            ann.trimsTheEndAndMutes()
            ann.sendsTheEditedClip()
            bob.hasPhotosOf(ann, 1)
            bob.gotTheCutClip(ann, camera)

            ann.holdsTheShutter()
            bob.hasPhotosOf(ann, 2)
            ann.editsTheLastClip()
            bob.hasPhotosOf(ann, 1)
            ann.trimsTheEndAndMutes()
            ann.goesBackTwiceFast()
            bob.hasPhotosOf(ann, 2)
            bob.step("got the second clip as it was shot") { assertTrue(camera.clips.last() in bob.clipsOf(ann)) }

            ann.opensTheCamera()
            ann.holdsTheShutter()
            bob.hasPhotosOf(ann, 3)
            ann.editsTheLastClip()
            bob.hasPhotosOf(ann, 2)
            ann.deletesTheEditedClip()
            ann.restartsTheApp()
            ann.holdsTheRoomButton()
            bob.hasPhotosOf(ann, 3)
            bob.step("never got the deleted clip back") {
                val got = bob.clipsOf(ann)
                assertTrue(camera.clips[2] !in got && camera.clips.last() in got)
            }
        }
    }

    @Test
    fun aClipStillQueuedIsEditedAndOnlyTheCutOneGoesOut() {
        val camera = ShootingCamera()
        journey("edit of a queued clip", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.losesTheNetwork()
            ann.holdsTheRoomButton()
            ann.editsTheLastClip()
            ann.trimsTheEndAndMutes()
            ann.sendsTheEditedClip()
            ann.getsTheNetworkBack()

            bob.hasPhotosOf(ann, 1)
            ann.hasNoUploadsLeft()
            bob.hasPhotosOf(ann, 1)
            bob.gotTheCutClip(ann, camera)
        }
    }

    @Test
    fun aClipUnderEditWhenTheAppClosesIsSentAsItWasOnce() {
        val camera = ShootingCamera()
        journey("app closed during a clip edit", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.holdsTheRoomButton()
            bob.hasPhotosOf(ann, 1)
            ann.editsTheLastClip()
            bob.hasPhotosOf(ann, 0)
            ann.trimsTheEndAndMutes()

            ann.closesTheApp()
            ann.opensTheAppAgain()

            bob.hasPhotosOf(ann, 1)
            ann.hasNoUploadsLeft()
            bob.hasPhotosOf(ann, 1)
            bob.step("got the clip as it was shot") { assertEquals(camera.clips.toList(), bob.clipsOf(ann)) }
        }
    }
}
