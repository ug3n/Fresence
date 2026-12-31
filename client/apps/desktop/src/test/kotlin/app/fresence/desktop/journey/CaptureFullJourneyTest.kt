package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import app.fresence.desktop.ffmpeg.ffmpegPhoto
import fresence.media.v1.Kind
import okio.ByteString
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val POSTS_A_PERSON_HOLDS = 10
private const val HALF_OF_A_SENT_PHOTO = 4_000
private const val DARKEST_LEVEL = 40
private const val LEVEL_STEP = 90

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

    @Test
    fun shotsDeletedAndTakenBackWhileTheyUploadNeverReachTheRoomAndTheRestAllDo() {
        val camera = ShootingCamera()
        journey("shooting fast on a slow network", phone("ann", camera = camera), computer("bob")) { (ann, bob) ->
            opensWithAFriend(ann, bob)
            ann.itsNetworkStallsAfter(HALF_OF_A_SENT_PHOTO)
            ann.opensTheCamera()
            ann.tapsTheShutterFast(POSTS_A_PERSON_HOLDS)
            ann.step("shot ten times") { assertEquals(POSTS_A_PERSON_HOLDS, camera.stills.get()) }
            ann.closesTheCamera()
            ann.opensTheCamera()
            ann.sees("Delete a post to add a new one")
            ann.step("offers no undo for a shot of the last visit") { assertEquals(0, ann.count(hasText("Undo") and hasClickAction())) }

            ann.opensItsPosts()
            ann.hasShotsOnThePage(POSTS_A_PERSON_HOLDS)
            ann.selectsTheOldestShot()
            ann.deletesTheOpenedShot()
            ann.hasShotsOnThePage(POSTS_A_PERSON_HOLDS - 1)
            ann.deletesTheOpenedShot()
            ann.hasShotsOnThePage(POSTS_A_PERSON_HOLDS - 2)

            ann.goesBack()
            ann.step("turns the camera on once there is room") { ann.await("the camera on") { camera.on } }
            ann.tapsTheShutterFast(2)
            ann.takesTheLastShotBack()
            ann.step("shot into the two free posts") { assertEquals(POSTS_A_PERSON_HOLDS + 2, camera.stills.get()) }
            ann.step("counts the kept posts") { ann.await("a count of 9") { ann.count(hasText("9"), unmerged = true) == 1 } }
            ann.closesTheCamera()

            bob.step("got none while ann's network stalls") { assertEquals(0, bob.photosCountOf(ann)) }
            ann.itsStalledNetworkFlowsAgain()
            ann.hasNoUploadsLeft()
            bob.hasPhotosOf(ann, POSTS_A_PERSON_HOLDS - 1)
            bob.step("got exactly the kept shots") { assertEquals((2..9).toList() + 11, bob.shotNumbersOf(ann)) }

            ann.opensTheCamera()
            ann.opensItsPosts()
            ann.hasShotsOnThePage(POSTS_A_PERSON_HOLDS - 1)
        }
    }
}

internal fun shotColor(number: Int): Color {
    fun level(digit: Int) = DARKEST_LEVEL + LEVEL_STEP * (digit % 3)
    return Color(level(number), level(number / 3), level(number / 9))
}

private fun Color.shotNumber(): Int {
    fun digit(level: Int) = ((level - DARKEST_LEVEL) / LEVEL_STEP.toFloat()).roundToInt()
    return digit(red) + 3 * digit(green) + 9 * digit(blue)
}

private fun Device.shotNumbersOf(friend: Device): List<Int> = bytesOf(friend, Kind.KIND_PHOTO)
    .map { bytes -> Color(decodedShot(bytes).getRGB(5, 5)).shotNumber() }
    .sorted()

private fun decodedShot(bytes: ByteString): BufferedImage {
    val file = File.createTempFile("fresence-shot-", ".avif")
    return try {
        file.writeBytes(bytes.toByteArray())
        checkNotNull(ffmpegPhoto(file)) { "no picture in ${bytes.size} bytes starting ${bytes.substring(0, minOf(bytes.size, 16)).hex()}" }
    } finally {
        file.delete()
    }
}
