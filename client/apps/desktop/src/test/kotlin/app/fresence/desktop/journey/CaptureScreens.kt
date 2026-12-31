package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import fresence.media.v1.Kind
import okio.ByteString
import okio.buffer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val RoomButton = hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
private val Shutter = hasTestTag("capture-shutter")
private val LiveFrame = hasTestTag("capture-frame")
private val Microphone = hasTestTag("capture-sound") and hasClickAction()
private val DeleteTile = hasTestTag("capture-left")
private val Undo = hasText("Undo") and hasClickAction()
private val Edit = hasContentDescription("Edit") and hasClickAction()
private val TrimEnd = hasContentDescription("Clip end")
private val SoundOn = hasText("Sound on") and hasClickAction()
private val SoundOff = hasText("Sound off") and hasClickAction()
private val TRIM_PULL = 120.dp
private val YourPosts = hasContentDescription("Your posts") and hasClickAction()
private val VideoMode = hasText("Video") and hasClickAction()
private val PhotoMode = hasText("Photo") and hasClickAction()
private val FullCamera = RoomButton and hasStateDescription("Delete a post to add a new one")
private val VideoCell = hasContentDescription("Video") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
private val PhotoCell = hasContentDescription("Photo") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
private val HOLD = 1.seconds
private val TAP = 50.milliseconds
private val AFTER_THE_FINGER = 1.seconds
private val MID_MOVE = 100.milliseconds
private val BETWEEN_FAST_TAPS = 100.milliseconds
private val A_LONG_CLIP = 5.seconds

private fun Device.touchesFor(target: SemanticsMatcher, length: Duration, unmerged: Boolean) = onFrames {
    putsAFingerOn(target, unmerged)
    passes(length)
    liftsTheFinger()
    passes(AFTER_THE_FINGER)
}

internal fun opensWithAFriend(device: Device, friend: Device) {
    listOf(device, friend).forEach(Device::opensTheApp)
    device.isCalled("Ann")
    friend.isCalled("Bob")
    device.hasFriend(friend)
}

internal fun Device.closesTheCamera() = step("closes the camera") {
    goesBack()
    await("no camera") { count(Shutter, unmerged = true) == 0 }
}

internal fun Device.opensTheCamera() = step("opens the camera") {
    press(RoomButton)
    await("the camera") { count(Shutter, unmerged = true) == 1 }
}

internal fun Device.goesBackAsTheCameraOpens() = step("goes back while the camera is still opening") {
    onFrames {
        press(RoomButton)
        passes(MID_MOVE)
        await("the camera on its way") { count(Shutter, unmerged = true) == 1 }
        goesBack()
        passes(AFTER_THE_FINGER)
    }
    await("no camera") { count(Shutter, unmerged = true) == 0 }
}

internal fun Device.choosesVideo() = step("chooses video") { press(VideoMode) }

internal fun Device.choosesPhoto() = step("chooses photo") { press(PhotoMode) }

internal fun Device.recordsForAWhile() = step("goes on recording") { passes(A_LONG_CLIP) }

internal fun Device.goesBackWhileHoldingTheShutter() = step("goes back while it holds the shutter") {
    onFrames {
        putsAFingerOn(Shutter, unmerged = true)
        passes(HOLD)
        goesBack()
        passes(AFTER_THE_FINGER)
        liftsTheFinger()
        passes(AFTER_THE_FINGER)
    }
}

internal fun Device.tapsTheShutterFast(times: Int) = step("taps the shutter $times times in a row") {
    onFrames {
        repeat(times) {
            putsAFingerOn(Shutter, unmerged = true)
            passes(TAP)
            liftsTheFinger()
            passes(BETWEEN_FAST_TAPS)
        }
        passes(AFTER_THE_FINGER)
    }
}

internal fun Device.seesTheRoomButtonFull() = step("sees that the camera button asks to delete a post") {
    await("a full camera button") { count(FullCamera) == 1 }
}

internal fun Device.holdsTheRoomButton() = step("holds the camera button of the room and lets go") {
    touchesFor(RoomButton, HOLD, unmerged = false)
    await("the camera left open") { count(Shutter, unmerged = true) == 1 }
}

internal fun Device.pinchesAndTapsTheLiveFrame() = step("pinches the live frame apart and taps its middle") {
    touches(LiveFrame) {
        val apart = Offset(width / 4f, 0f)
        pinch(center - apart / 4f, center - apart, center + apart / 4f, center + apart)
    }
    touches(LiveFrame) { click(center) }
}

internal fun Device.holdsTheShutter() = step("holds the shutter and lets go") { touchesFor(Shutter, HOLD, unmerged = true) }

internal fun Device.tapsTheShutter() = step("taps the shutter") { touchesFor(Shutter, TAP, unmerged = true) }

internal fun Device.tapsTheMicrophone() = step("taps the microphone") { touchesFor(Microphone, TAP, unmerged = true) }

internal fun Device.tapsTheMicrophoneWhileHoldingTheShutter() = step("taps the microphone with a second finger while it holds the shutter") {
    onFrames {
        putsAFingerOn(Shutter, unmerged = true)
        passes(HOLD)
        putsAFingerOn(Microphone, unmerged = true, finger = 1)
        passes(TAP)
        liftsTheFinger(finger = 1)
        passes(HOLD)
        liftsTheFinger()
        passes(AFTER_THE_FINGER)
    }
}

internal fun Device.takesTheLastShotBack() = step("takes the last shot back") {
    press(Undo)
}

internal fun Device.editsTheLastClip() = step("edits the last clip") {
    press(Edit)
    await("the clip editor") { count(TrimEnd) == 1 }
}

internal fun Device.trimsTheEndAndMutes() = step("cuts the end of the clip and mutes it") {
    touches(TrimEnd) { swipe(center, center - Offset(TRIM_PULL.toPx(), 0f)) }
    press(SoundOn)
    await("the sound off") { count(SoundOff) == 1 }
}

internal fun Device.sendsTheEditedClip() = step("sends the edited clip") {
    touchesFor(Shutter, TAP, unmerged = true)
    await("no editor") { count(TrimEnd) == 0 }
}

internal fun Device.deletesTheEditedClip() = step("deletes the clip in the editor") {
    press(DeleteTile)
    await("no editor") { count(TrimEnd) == 0 }
}

internal fun Device.goesBackTwiceFast() = step("goes back twice in a row") {
    onFrames {
        goesBack()
        passes(BETWEEN_FAST_TAPS)
        goesBack()
        passes(AFTER_THE_FINGER)
    }
    await("no camera") { count(Shutter, unmerged = true) == 0 }
}

internal fun Device.hasNoUploadsLeft() = step("has no uploads left") {
    await("no uploads") { model.media.uploads.isEmpty() }
}

internal fun Device.opensItsPosts() = step("opens its posts") { press(YourPosts) }

internal fun Device.opensTheFirstClipOfItsPosts() = step("opens the first clip of its posts") { pressTheFirstOf(VideoCell) }

internal fun Device.deletesTheOpenedShot() = step("deletes the opened shot with two taps") {
    repeat(2) { touchesFor(DeleteTile, TAP, unmerged = true) }
}

internal fun Device.selectsTheOldestShot() = step("selects its oldest shot") { pressTheLastOf(PhotoCell) }

internal fun Device.hasShotsOnThePage(count: Int) = step("has $count shots on the page") {
    await("$count shots") { count(PhotoCell) == count }
}

internal fun Device.showsTheOpenedShotAlsoIn(room: String) = step("shows the opened shot in $room too") {
    press(hasText(room) and hasClickAction())
    await("the shot in $room") { ownPostsIn(room) == 1 }
}

internal fun Device.ownPostsIn(room: String): Int {
    val id = model.rooms.first { it.name.value == room }.id
    return model.media.items[id].orEmpty().count { it.owner == model.me?.account }
}

private fun Device.refsOf(friend: Device, kind: Kind) = model.media.items.values.flatten()
    .filter { it.owner == friend.model.me?.account && it.ref.kind == kind }
    .map { it.ref }
    .distinctBy { it.id }

internal fun Device.photosCountOf(friend: Device): Int = refsOf(friend, Kind.KIND_PHOTO).size

internal fun Device.clipsOf(friend: Device): List<ByteString> = bytesOf(friend, Kind.KIND_CLIP)

internal fun Device.bytesOf(friend: Device, kind: Kind): List<ByteString> =
    refsOf(friend, kind).map { ref -> engine { openMedia(ref).source.buffer().use { it.readByteString() } } }
