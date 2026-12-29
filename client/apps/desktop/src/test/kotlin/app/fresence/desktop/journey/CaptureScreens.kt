package app.fresence.desktop.journey

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import fresence.media.v1.Kind
import okio.ByteString
import okio.buffer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val RoomButton = hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
private val Shutter = hasTestTag("capture-shutter")
private val DeleteTile = hasTestTag("capture-left")
private val Undo = hasText("Undo") and hasClickAction()
private val YourPosts = hasContentDescription("Your posts") and hasClickAction()
private val VideoCell = hasContentDescription("Video") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
private val HOLD = 1.seconds
private val TAP = 50.milliseconds
private val AFTER_THE_FINGER = 1.seconds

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

internal fun Device.holdsTheRoomButton() = step("holds the camera button of the room and lets go") {
    touchesFor(RoomButton, HOLD, unmerged = false)
    await("the camera left open") { count(Shutter, unmerged = true) == 1 }
}

internal fun Device.holdsTheShutter() = step("holds the shutter and lets go") { touchesFor(Shutter, HOLD, unmerged = true) }

internal fun Device.tapsTheShutter() = step("taps the shutter") { touchesFor(Shutter, TAP, unmerged = true) }

internal fun Device.takesTheLastShotBack() = step("takes the last shot back") {
    press(Undo)
}

internal fun Device.opensItsPosts() = step("opens its posts") { press(YourPosts) }

internal fun Device.opensTheFirstClipOfItsPosts() = step("opens the first clip of its posts") { pressTheFirstOf(VideoCell) }

internal fun Device.deletesTheOpenedShot() = step("deletes the opened shot") { press(DeleteTile) }

internal fun Device.showsTheOpenedShotAlsoIn(room: String) = step("shows the opened shot in $room too") {
    press(hasText(room) and hasClickAction())
    await("the shot in $room") { ownPostsIn(room) == 1 }
}

private fun Device.ownPostsIn(room: String): Int {
    val id = model.rooms.first { it.name.value == room }.id
    return model.media.items[id].orEmpty().count { it.owner == model.me?.account }
}

internal fun Device.clipsOf(friend: Device): List<ByteString> {
    val author = friend.model.me?.account
    val refs = model.media.items.values.flatten().filter { it.owner == author && it.ref.kind == Kind.KIND_CLIP }.map { it.ref }.distinctBy { it.id }
    return refs.map { ref -> engine { openMedia(ref).source.buffer().use { it.readByteString() } } }
}
