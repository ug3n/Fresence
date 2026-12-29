package app.fresence.desktop.journey

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.longClick
import app.fresence.model.StickerExchange
import app.fresence.model.stickerStacks
import app.fresence.ui.room.sticker.ASK_CAMERA_TAG
import java.awt.Color

private const val FAST_TAP_GAP_MS = 50L
private const val PANE_SHARE = 0.004
private val FriendCard = SemanticsMatcher("friend card") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "Sticker" }
private val PaperButton = hasContentDescription("Change the kind of sticker") and hasClickAction()
private val ToTheCamera = hasText("Take your photo") and hasClickAction()
private val Shutter = hasContentDescription("Take the photo") and hasClickAction()
private val Retake = hasContentDescription("Retake") and hasClickAction()
private val Stick = hasText("Stick") and hasClickAction()
private val AskFinder = hasTestTag(ASK_CAMERA_TAG)
private val OpenedSticker = hasTestTag("pile-top")

internal fun Device.holdsTheCardOf(name: String) = step("holds the card of $name") {
    touches(FriendCard and (hasText(name) or hasAnyDescendant(hasText(name)))) { longClick() }
    await("the sticker editor") { shows(Stick) }
}

internal fun Device.stepsToTheExchange() = step("steps to the exchange") {
    press(PaperButton)
    await("the exchange") { shows(ToTheCamera) }
}

internal fun Device.asksReady(question: String) = step("asks \"$question\"") { press(hasText(question) and hasClickAction()) }

internal fun Device.cannotStickWithoutAPhoto() = step("cannot stick without a photo") { await("a disabled Stick") { shows(Stick and isNotEnabled()) } }

internal fun Device.opensTheAskCamera() = step("opens the camera of the question") {
    press(ToTheCamera)
    await("the camera") { shows(AskFinder) }
}

internal fun Device.goesBackDuringTheShot() = step("goes back during the shot") {
    val before = lens.shots
    lens.holdsTheNextShot()
    press(Shutter)
    await("a shot on its way") { lens.shots == before + 1 }
    goesBack()
    lens.letsTheShotGo()
    await("closed camera and no file of the shot") { !shows(Shutter) && lens.leftFiles.isEmpty() }
}

internal fun Device.shootsWithADoubleTap() = step("shoots with a double tap") {
    val before = lens.shots
    touches(Shutter) {
        click()
        advanceEventTime(FAST_TAP_GAP_MS)
        click()
    }
    await("closed shutter") { !shows(Shutter) }
    check(lens.shots == before + 1) { "a double tap took ${lens.shots - before} photos" }
}

internal fun Device.opensTheQuestion(question: String) = step("opens the question \"$question\"") {
    touches(hasContentDescription(question, substring = true)) { click() }
    await("an opened sticker") { shows(OpenedSticker) }
}

internal fun Device.tapsTheQuestionToAnswer() = step("taps the question to answer") {
    touches(OpenedSticker) { click() }
    await("the shutter") { shows(Shutter) }
}

internal fun Device.answersWithADoubleTap() = step("answers with a double tap and waits out the retake") {
    onFrames {
        shootsWithADoubleTap()
        await("the retake") { shows(Retake) }
        check(exchange()?.answer == null) { "the answer left before the retake ended" }
        await("the answer on its way") { !shows(Retake) && exchange()?.answer != null }
    }
}

internal fun Device.hasAClosedQuestion() = step("has a closed question") {
    await("a question without an answer") { exchange()?.let { it.answer == null } == true }
}

internal fun Device.seesNeither(vararg photos: Color) = step("sees none of the photos") {
    val shown = picture()
    check(photos.none { shown.share(it) > PANE_SHARE }) { "a closed photo is drawn" }
}

internal fun Device.seesOnlyItsOwn(own: Color, closed: Color) = step("sees only its own photo") {
    await("its own photo") { picture().share(own) > PANE_SHARE }
    check(picture().share(closed) <= PANE_SHARE) { "the closed photo is drawn" }
}

internal fun Device.seesBothOpenTogether(sender: Color, friend: Color) = step("sees both photos open together") {
    await("both photos") {
        val shown = picture()
        val open = listOf(sender, friend).count { shown.share(it) > PANE_SHARE }
        val hidden = listOf(sender, friend).count { shown.share(it) == 0.0 }
        check(open == 0 || hidden == 0) { "one photo is open and the other is not drawn" }
        open == 2
    }
}

internal fun Device.seesBothPhotos(sender: Color, friend: Color) = step("sees both photos") {
    await("both photos") { picture().let { shown -> shown.share(sender) > PANE_SHARE && shown.share(friend) > PANE_SHARE } }
}

internal fun Device.hasNoExchange() = step("has no exchange") { await("no exchange") { exchange() == null } }

internal fun Device.keepsTheAnswerWaiting() = step("keeps the answer waiting for the network") {
    await("a waiting answer") { exchange()?.answer?.pending == true }
}

private fun Device.exchange(): StickerExchange? = model.rooms
    .flatMap { model.stickerStacks(it.id).values }
    .flatMap { it.shown + it.waiting }
    .firstNotNullOfOrNull { it.exchange }
