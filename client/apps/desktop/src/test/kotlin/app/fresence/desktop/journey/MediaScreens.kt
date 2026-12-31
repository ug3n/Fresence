package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.swipe
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.unfold.cardMediaThumbTag
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.desktop.tempDir
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.PendingKind
import fresence.local.v1.QuickActions
import java.awt.Color
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs

private val PhotosAndClips = hasContentDescription("Photos and clips") and hasClickAction()
private val ChooseAFile = hasText("Choose a file") and hasClickAction()
private val Send = hasText("Send") and hasClickAction()
private val Sticker = hasContentDescription("Sticker") and hasClickAction()
private val CloseViewer = hasContentDescription("Close") and hasClickAction()
private val Stick = hasText("Stick") and hasClickAction()
private val NewPhoto = hasText("New photo") and hasClickAction()
private val OwnPhoto = hasText("Photo") and hasClickAction()
private val SendingQueue = hasContentDescription("Connection and sending") and hasClickAction()
private val WaitsForTheNetwork = hasText("Waits for the network")
private val TwoPhotos = hasText("2 photos") and hasClickAction()
private val PhotoInTheMenu = hasContentDescription("Photo, ", substring = true) and hasClickAction()
private val DeletePhoto = hasContentDescription("Delete photo") and hasClickAction()
private val SeenIn = SemanticsMatcher("seen in") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Seen in" }
private val Cancel = hasText("Cancel") and hasClickAction()
private val DeleteAgain = hasContentDescription("Tap again to delete") and hasClickAction()
private val Segments = hasTestTag(VIEWER_DOTS)
private val FivePhotos = hasText("5 photos") and hasClickAction()
private val Thumbnail = SemanticsMatcher("is a thumbnail of the card viewer") { node ->
    node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(cardMediaThumbTag(""))
}
private const val NEXT_FRIEND = "Next:"
private val NextFriend = SemanticsMatcher("offers a screen reader the next friend") { node ->
    node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label.startsWith(NEXT_FRIEND) }
}
private val PhotoColor = Color.ORANGE
private const val COLOR_SLACK = 40
private const val PHOTO_SHARE = 0.03

internal fun Device.sendsAPhoto(fill: Color = PhotoColor) = step("sends a photo") {
    choosesNext(somePhoto(fill))
    press(PhotosAndClips)
    press(ChooseAFile)
    press(Send)
    await("closed send sheet") { !shows(Send) }
}

internal fun Device.opensTheNewPhoto() = step("opens the new photo") { press(NewPhoto) }

internal fun Device.opensTheTopNewPhoto() = step("opens the top new photo") {
    await("two new photos") { count(NewPhoto) == 2 }
    pressTheFirstOf(NewPhoto)
}

private fun pillOf(friend: String) = hasTestTag(POST_RING_NAME) and hasContentDescription(friend)

internal fun Device.swipesToTheNextFriend(friend: String) = step("swipes to the next friend, $friend") {
    await("the next friend in the panel") { !hides(NextFriend) }
    touches(isRoot()) { swipe(onThePicture, onThePicture - Offset(width * 0.4f, 0f), durationMillis = 120) }
    await("the pill of $friend") { shows(pillOf(friend)) }
}

internal fun Device.swipesBackToTheFriendBefore(friend: String) = step("swipes back to the friend before, $friend") {
    touches(isRoot()) { swipe(onThePicture, onThePicture + Offset(width * 0.4f, 0f), durationMillis = 120) }
    await("the pill of $friend") { shows(pillOf(friend)) }
}

internal fun Device.goesToTheNextFriendByAScreenReader(friend: String) = step("goes to the next friend, $friend, by a screen reader") {
    await("the next friend in the header") { !hides(NextFriend) }
    runsAction(NextFriend, NEXT_FRIEND)
    await("the pill of $friend") { shows(pillOf(friend)) }
}

internal fun Device.hasNoNewPhotos() = step("has no new photos") { await("no new photos") { !shows(NewPhoto) } }

internal fun Device.seesThePicture() = step("sees the picture") { await("the picture") { picture().share(PhotoColor) > PHOTO_SHARE } }

internal fun Device.closesThePicture() = step("closes the picture") { press(CloseViewer) }

internal fun Device.opensItsPhotoOnTheCard() = step("opens its photo on the card") { press(OwnPhoto) }

internal fun Device.opensItsTwoPhotos() = step("opens its two photos") { press(TwoPhotos) }

internal fun Device.opensItsFivePhotos() = step("opens its five photos") {
    press(FivePhotos)
    await("five thumbnails") { count(Thumbnail) == 5 }
}

internal fun Device.picksTheOldestThumbnail(photo: Color) = step("picks the oldest thumbnail, on the first line") {
    check(picture().share(photo) < PHOTO_SHARE) { "the oldest photo is on screen before it is picked" }
    pressTheFirstOf(Thumbnail)
    await("the oldest photo") { picture().share(photo) > PHOTO_SHARE }
}

internal fun Device.swipesToTheOtherPhoto() = step("swipes to the other photo") {
    val onTheFirst = shows(Segments and stands("1 / 2"))
    touches(isRoot()) { swipe(onThePicture, onThePicture + Offset(width * if (onTheFirst) -0.4f else 0.4f, 0f), durationMillis = 120) }
    await("the other photo") { shows(Segments and stands(if (onTheFirst) "2 / 2" else "1 / 2")) }
}

internal fun Device.tapsThePictureAndKeepsTheControls() = step("taps the picture and keeps the controls") {
    touches(isRoot()) { click(onThePicture) }
    await("the controls") { !hides(CloseViewer) }
}

internal fun Device.throwsThePictureUpAndAway() = step("throws the picture up and away") {
    touches(isRoot() and hasAnyDescendant(CloseViewer)) { swipe(onThePicture, onThePicture - Offset(0f, height * 0.35f), durationMillis = 120) }
    await("the closed viewer") { !shows(CloseViewer) }
}

private fun stands(at: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, at)

private val TouchInjectionScope.onThePicture get() = Offset(width / 2f, height / 2f)

internal fun Device.opensItsPhotoFromTheCameraMenu() = step("opens its photo from the camera menu") {
    press(PhotosAndClips)
    press(PhotoInTheMenu)
}

internal fun Device.deletesTheShownPhoto() = step("deletes the shown photo") {
    onFrames {
        press(DeletePhoto)
        press(DeleteAgain)
        await("the disarmed trash") { !shows(DeleteAgain) }
    }
}

internal fun Device.showsThePhotoInOneMoreRoom(room: String) = step("shows the photo in $room too") {
    press(SeenIn)
    press(hasText(room) and hasClickAction() and isToggleable())
    await("the photo in $room") {
        val id = model.rooms.first { it.name.value == room }.id
        model.media.items[id].orEmpty().any { it.owner == model.me?.account }
    }
    await("rooms folded back") { shows(SeenIn and hasText(room, substring = true)) }
}

internal fun Device.hasPhotosOf(friend: Device, count: Int) = step("has $count photos of $friend") {
    await("$count photos") {
        val live = model.media.items.values.flatten().filter { it.owner == friend.model.me?.account && it.expiresAt > clock.now() }
        live.distinctBy { it.ref.id }.size == count
    }
}

internal fun Device.turnsOnTheStickerButton() = step("turns on the sticker button") {
    engine { editConfig { it.copy(quick_actions = (it.quick_actions ?: QuickActions()).copy(sticker = true)) } }
}

internal fun Device.sticksANote(words: String) = step("sticks a note") {
    press(Sticker)
    type(words)
    press(Stick)
}

internal fun Device.keepsOnePhotoWaiting() = step("keeps one photo waiting for the network") {
    press(SendingQueue)
    await("one waiting photo") { count(WaitsForTheNetwork) == 1 }
}

internal fun Device.hasNothingLeftToSend() = step("has nothing left to send") {
    await("empty outbox") { model.pending.none { it.kind == PendingKind.Photo } }
}

internal fun Device.hasNoPhotoOf(friend: Device) = step("has no photo of $friend") {
    check(photosOf(friend).isEmpty()) { "${photosOf(friend)} arrived from a device without network" }
}

internal fun Device.hasOnePhotoOf(friend: Device) = step("has one photo of $friend") {
    await("one photo of $friend") { photosOf(friend).size == 1 }
}

private fun Device.photosOf(friend: Device): Set<String> {
    val author = friend.model.me?.account
    return model.cards.values.flatMap { room -> room[author]?.elements?.values.orEmpty() }
        .flatMap { it.keys }.map { it.value }.filter { it.startsWith(PHOTO_PREFIX) }.toSet()
}

internal fun Device.seesInTheSendStep(photo: Color) = step("sees the next photo in the send step") {
    await("the photo in the send step") { shows(Send) && picture().share(photo) > PHOTO_SHARE }
}

internal fun Device.sendsWhatIsOpen() = step("sends what is open") { press(Send) }

internal fun Device.cancelsWhatIsOpen() = step("cancels what is open") { press(Cancel) }

internal fun Device.hasNoSendStep() = step("has no send step") { await("closed send sheet") { !shows(Send) } }

internal fun somePhoto(fill: Color = PhotoColor): String {
    val image = BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB)
    image.createGraphics().apply {
        color = fill
        fillRect(0, 0, image.width, image.height)
        color = Color.BLUE
        fillOval(160, 80, 320, 320)
        dispose()
    }
    val file = tempDir("fresence-photo").resolve("photo.png").toFile()
    ImageIO.write(image, "png", file)
    return file.absolutePath
}

internal fun BufferedImage.share(color: Color): Double {
    val pixels = getRGB(0, 0, width, height, null, 0, width)
    return pixels.count { Color(it).isNear(color) }.toDouble() / pixels.size
}

private fun Color.isNear(other: Color) = abs(red - other.red) <= COLOR_SLACK && abs(green - other.green) <= COLOR_SLACK && abs(blue - other.blue) <= COLOR_SLACK
