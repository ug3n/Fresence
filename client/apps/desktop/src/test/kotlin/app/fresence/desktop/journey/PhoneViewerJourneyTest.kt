package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_FIGURE
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import kotlin.test.Test
import kotlin.time.Duration.Companion.days

private const val PHOTOS = 8
private const val POSTS = PHOTOS + 1
private const val CLIP_POST = 1
private const val CLIP_SECONDS = 30
private const val SEEK_TO = 0.8f
private const val SOUGHT_AT_LEAST = 20f
private const val DRAG_MOVES = 8
private const val SCRUBS_FROM = 0.85f
private val BesideTheFilm = 28.dp

private val OwnPosts = hasText("Photo and clip") and hasClickAction()
private val Row = hasTestTag(VIEWER_DOTS)
private val Film = hasTestTag(VIEWER_METER)
private val Figure = hasTestTag(VIEWER_FIGURE)
private val Close = hasContentDescription("Close")

class PhoneViewerJourneyTest {
    @Test
    fun theOwnPostsAreScrubbedSoughtPausedAndDeletedOnTheWayToAFriendAndBack() =
        journey("walking the own posts on the row of the phone viewer", phone("ann"), computer("bob")) { (ann, bob) ->
            listOf(ann, bob).forEach(Device::opensTheApp)
            ann.isCalled("Ann")
            bob.isCalled("Bob")
            ann.hasFriend(bob)
            ann.postsAClipAndThenPhotos()
            bob.hasPhotosOf(ann, POSTS)
            bob.sendsAPhoto()
            ann.hasPhotosOf(bob, 1)

            ann.opensItsPostsOnTheCard()
            ann.scrubsTheRowTo(CLIP_POST)
            ann.seeksTheFilm()
            ann.pausesByTheFigure()
            ann.tapsThePreviewBesideTheFilm()
            ann.scrubsTheRowTo(POSTS)
            ann.swipesToTheNextFriend("Bob")
            ann.swipesBackToTheFriendBefore("Ann")
            ann.seesOnlyTheNameOf("Ann", not = "Bob")
            ann.standsAt(POSTS, of = POSTS)
            ann.deletesTheShownPhoto()
            ann.standsAt(POSTS - 1, of = POSTS - 1)
            bob.hasPhotosOf(ann, POSTS - 1)
            ann.closesTheViewerForGood()
        }
}

private fun Device.postsAClipAndThenPhotos() = step("posts a clip and then $PHOTOS photos") {
    val room = model.rooms.first().id
    val files = listOf(someVideo(CLIP_SECONDS) to MediaKind.KIND_CLIP) + List(PHOTOS) { somePhoto() to MediaKind.KIND_PHOTO }
    files.forEachIndexed { index, (path, kind) ->
        engine { post(LocalFile(path), kind, setOf(room), 1.days, false) }
        await("post ${index + 1}") {
            model.media.items.values.flatten().filter { it.owner == model.me?.account }.distinctBy { it.ref.id }.size == index + 1
        }
    }
}

private fun nameOver(friend: String) = hasTestTag(POST_RING_NAME) and hasContentDescription(friend)

private fun Device.seesOnlyTheNameOf(friend: String, not: String) = step("sees only the name of $friend over the picture") {
    await("$friend over the picture, not $not") { shows(nameOver(friend)) && !shows(nameOver(not)) }
}

private fun Device.opensItsPostsOnTheCard() = step("opens its posts on the card") {
    press(OwnPosts)
    await("the own name over the picture") { shows(nameOver("Ann")) }
    await("the newest of $POSTS posts") { shows(postStands(POSTS, POSTS)) }
}

private fun postStands(at: Int, of: Int) = Row and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$at / $of")

private fun Device.standsAt(post: Int, of: Int) = step("stands at post $post of $of") { await("post $post of $of") { shows(postStands(post, of)) } }

private fun Device.tapsThePreviewBesideTheFilm() = step("taps the preview beside the film") {
    touches(Film) { click(centerRight + Offset(BesideTheFilm.toPx(), 0f)) }
    await("the post after the clip") { shows(postStands(CLIP_POST + 1, POSTS)) }
}

private fun Device.scrubsTheRowTo(end: Int) = step("scrubs the row to post $end") {
    touches(Row) {
        val from = percentOffset(SCRUBS_FROM, 0.5f)
        val edge = if (end == CLIP_POST) centerLeft else centerRight
        down(from)
        repeat(DRAG_MOVES) { moveBy((edge - from) / DRAG_MOVES.toFloat(), delayMillis = 32) }
    }
    await("post $end under the finger held at the edge") { shows(postStands(end, POSTS)) }
    touches(Row) { up() }
    await("post $end") { shows(postStands(end, POSTS)) }
    await(if (end == CLIP_POST) "the film of the clip" else "no film on a photo") { hides(Film) != (end == CLIP_POST) }
}

private val Sought = SemanticsMatcher("played past $SOUGHT_AT_LEAST s") {
    (it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current ?: 0f) >= SOUGHT_AT_LEAST
}

private fun Device.seeksTheFilm() = step("seeks the film") {
    touches(Film) {
        down(Offset(width * (1 - SEEK_TO), height / 2f))
        repeat(DRAG_MOVES) { moveBy(Offset(width * (2 * SEEK_TO - 1) / DRAG_MOVES, 0f), delayMillis = 32) }
        up()
    }
    await("the sought place") { shows(Film and Sought) }
}

private fun offers(action: String) = SemanticsMatcher("offers $action") { it.config.getOrNull(SemanticsActions.OnClick)?.label == action }

private fun Device.pausesByTheFigure() = step("pauses by the figure") {
    await("a playing clip") { shows(Film and offers("Pause")) }
    touchesInMotion(Figure) { click() }
    await("a paused clip") { shows(Film and offers("Play") and Sought) }
}

private fun Device.closesTheViewerForGood() = step("closes the viewer") {
    closesThePicture()
    await("no viewer") { !shows(Close) && !shows(Row) }
}
