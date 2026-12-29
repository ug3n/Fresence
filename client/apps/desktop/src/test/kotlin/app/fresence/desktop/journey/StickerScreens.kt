package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipe
import app.fresence.model.PendingKind
import app.fresence.model.stickerStacks
import app.fresence.model.unpackStrokes
import app.fresence.ui.room.sticker.PLACE_PAPER_TAG
import fresence.content.v1.Paper
import fresence.content.v1.Sticker

private val FriendCard = SemanticsMatcher("friend card") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "Sticker" }
private val Canvas = hasTestTag("sticker-canvas") or hasTestTag(PLACE_PAPER_TAG)
private val Marker = hasContentDescription("Marker") and hasClickAction()
private val Stick = hasText("Stick") and hasClickAction()

internal fun Device.holdsTheFriendsCard() = step("holds the friend's card") {
    touches(FriendCard) { longClick() }
    await("the sticker editor") { shows(Stick) }
}

internal fun Device.drawsAStroke() = step("draws a stroke") {
    press(Marker)
    strokesTheCanvas()
}

private fun Device.strokesTheCanvas() = touches(Canvas) { swipe(Offset(width * 0.25f, height * 0.75f), Offset(width * 0.75f, height * 0.8f)) }

internal fun Device.takesASecondStrokeBackWithTwoFingers() = step("takes a second stroke back with two fingers") {
    touches(Canvas) { swipe(Offset(width * 0.25f, height * 0.2f), Offset(width * 0.75f, height * 0.25f)) }
    touches(Canvas) {
        down(0, Offset(width * 0.35f, height * 0.5f))
        down(1, Offset(width * 0.6f, height * 0.5f))
        advanceEventTime(FAST_TAP_GAP_MS)
        up(0)
        up(1)
    }
}

internal fun Device.cannotStick() = step("cannot stick an empty sticker") {
    await("a disabled Stick") { shows(Stick and isNotEnabled()) }
    touches(Stick) { click() }
    check(shows(Stick)) { "the editor closed on an empty sticker" }
}

internal fun Device.takesPaper(name: String) = step("takes the $name paper") {
    press(hasContentDescription("$name paper") and hasClickAction())
}

internal fun Device.sticks() = step("sticks") {
    press(Stick)
    await("closed editor") { !shows(Stick) }
}

internal fun Device.sticksWithTwoFastTaps() = step("sticks with two fast taps") {
    touches(Stick) {
        click()
        advanceEventTime(FAST_TAP_GAP_MS)
        click()
    }
    await("closed editor") { !shows(Stick) }
}

private val DrawOn = hasText("Draw on it") and hasClickAction()
private val StickBack = hasText("Stick back") and hasClickAction()
private val RestoreDraft = hasText("Restore draft") and hasClickAction()

internal fun Device.opensTheSticker(words: String) = step("opens the sticker \"$words\"") {
    touches(hasContentDescription(words, substring = true)) { click() }
    await("an opened sticker") { shows(hasTestTag("pile-top")) }
}

internal fun Device.takesItToDraw() = step("takes it to draw") {
    press(DrawOn)
    await("the sticker editor") { shows(StickBack) || shows(RestoreDraft) }
}

internal fun Device.drawsOverIt() = step("draws over it") { strokesTheCanvas() }

internal fun Device.leavesTheDrawing() = step("leaves the drawing") {
    goesBack()
    await("the opened sticker") { !shows(StickBack) && shows(DrawOn) }
}

internal fun Device.restoresTheDrawing() = step("restores the drawing") {
    press(RestoreDraft)
    await("Stick back over the restored drawing") { shows(StickBack and isEnabled()) }
}

internal fun Device.sticksBack() = step("sticks back") {
    press(StickBack)
    await("closed editor and sticker") { !shows(StickBack) && !shows(DrawOn) }
}

internal fun Device.hasItBackWithAStroke(words: String) = step("has \"$words\" back with a stroke") {
    await("a stroke over \"$words\"") {
        stickersOn(this).any { it.words() == words && it.strokeCount() == 1 && it.owner_items == it.items.size - 1 }
    }
}

private const val FAST_TAP_GAP_MS = 50L

private fun Device.stickersOn(owner: Device): List<Sticker> {
    val account = checkNotNull(owner.model.me?.account)
    return model.stickerStacks(model.rooms.first().id)[account]?.let { it.shown + it.waiting }.orEmpty().map { it.sticker }
}

internal fun Device.hasStickers(vararg words: String) = step("has stickers ${words.toList()}") {
    await("stickers ${words.toList()}") { stickersOn(this).map(Sticker::words).sorted() == words.sorted() }
}

internal fun Device.hasNoStickerLeftToSend() = step("has no sticker left to send") {
    await("no waiting sticker") { model.pending.none { it.kind == PendingKind.Sticker } }
}

internal fun Device.hasADrawnSticker(words: String) = step("has a drawn sticker \"$words\"") {
    await("a stroke under \"$words\"") { stickersOn(this).any { it.words() == words && it.strokeCount() == 1 } }
}

internal fun Device.hasAStickerOnPaper(words: String, paper: Paper) = step("has \"$words\" on $paper") {
    await("$paper under \"$words\"") { stickersOn(this).any { it.words() == words && it.paper == paper } }
}

private fun Sticker.words() = items.mapNotNull { it.text?.text }.joinToString(" ").split(Regex("\\s+")).joinToString(" ").trim()

private fun Sticker.strokeCount() = items.sumOf { item -> item.strokes?.let(::unpackStrokes)?.size ?: 0 }
