@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.card.media.VIEWER_SHARE_ANSWER
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import fresence.content.v1.PhotoMime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerShareTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val shared = mutableListOf<Pair<String, String>>()
    private var result = MediaShared.SENT
    private val platform = object : MediaShare {
        override suspend fun share(file: String, mime: String): MediaShared {
            shared += file to mime
            return result
        }
    }
    private var viewerOpen by mutableStateOf(true)

    private val jpeg = photoOf("photo_jpeg", start + 1.hours, start).toShot("/files/photo_jpeg")
    private val webp = photoOf("photo_webp", start + 1.hours, start).copy(mime = PhotoMime.PHOTO_MIME_WEBP).toShot("/files/photo_webp")
    private val clip = clipOf("clip_0", start + 1.hours, start).toReel("/files/clip_0.mp4")

    @Test
    fun sharingAPhotoHandsItsFileToThePlatformAsAnImage() = runSkikoComposeUiTest(PhoneWindow) {
        show(listOf(jpeg), platform)
        share()
        assertEquals(listOf("/files/photo_jpeg" to "image/jpeg"), shared)
    }

    @Test
    fun sharingAWebpPhotoKeepsItsMime() = runSkikoComposeUiTest(PhoneWindow) {
        show(listOf(webp), platform)
        share()
        assertEquals(listOf("/files/photo_webp" to "image/webp"), shared)
    }

    @Test
    fun anAvifPhotoIsSharedAsAvif() = runSkikoComposeUiTest(PhoneWindow) {
        val avif = photoOf("photo_avif", start + 1.hours, start).copy(mime = PhotoMime.PHOTO_MIME_AVIF).toShot("/files/photo_avif")
        show(listOf(avif), platform)
        share()
        assertEquals(listOf("/files/photo_avif" to "image/avif"), shared)
    }

    @Test
    fun sharingAClipHandsItsFileToThePlatformAsVideo() = runSkikoComposeUiTest(PhoneWindow) {
        show(listOf(clip), platform)
        share()
        assertEquals(listOf("/files/clip_0.mp4" to "video/mp4"), shared)
    }

    @Test
    fun aViewerOnAPlatformWithoutSharingHasNoShareButton() = runSkikoComposeUiTest(PhoneWindow) {
        show(listOf(jpeg), null)
        assertEquals(0, onAllShareButtons())
    }

    @Test
    fun aCopiedPhotoIsAnsweredWithCopiedForTwoSeconds() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.COPIED
        show(listOf(jpeg), platform)
        share()
        onNodeWithTag(VIEWER_SHARE_ANSWER).assertTextContains("Copied")
        onAllNodesWithText("paste it into the chat", substring = true).assertCountEquals(0)
        mainClock.advanceTimeBy(ANSWER_MS + SETTLE_MS)
        onNodeWithTag(VIEWER_SHARE).assertExists()
        onAllNodesWithTag(VIEWER_SHARE_ANSWER).assertCountEquals(0)
    }

    @Test
    fun aSavedFileTurnsTheShareButtonIntoSaved() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.SAVED
        show(listOf(jpeg), platform)
        share()
        onNodeWithTag(VIEWER_SHARE_ANSWER).assertTextContains("Saved")
    }

    @Test
    fun closeAndTheSegmentsStayInTheirPlaceWhileTheAnswerShows() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.SAVED
        show(listOf(jpeg, webp), platform)
        fun fixed() = listOf(VIEWER_CLOSE, VIEWER_DOTS).map { onNodeWithTag(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val before = fixed()
        share()
        assertEquals(before, fixed())
        mainClock.advanceTimeBy(ANSWER_MS + SETTLE_MS)
        assertEquals(before, fixed())
    }

    @Test
    fun theAnswerStandsAboveTheRowAndCoversNeitherThePreviewsNorTheClipControls() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.COPIED
        show(listOf(clip, jpeg, webp), platform)
        fun bounds(node: SemanticsNodeInteraction) = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val row = bounds(onNodeWithTag(VIEWER_DOTS))
        val button = bounds(onNodeWithTag(VIEWER_SHARE))
        val window = onRoot().fetchSemanticsNode().boundsInRoot
        share()
        val answer = bounds(onNodeWithTag(VIEWER_SHARE_ANSWER))
        assertTrue(answer.bottom <= row.top, "the answer $answer covers the row $row")
        assertTrue(answer.left >= CLIP_TIME_END, "the answer $answer covers the time of the clip")
        assertTrue(answer.right <= window.right - CLIP_SOUND_WIDTH, "the answer $answer covers the sound toggle of the clip")
        assertEquals(row, bounds(onNodeWithTag(VIEWER_DOTS)))
        assertEquals(button, bounds(onNodeWithTag(VIEWER_SHARE)))
    }

    @Test
    fun aSharedFileLeavesTheButtonAsItWas() = runSkikoComposeUiTest(PhoneWindow) {
        show(listOf(jpeg), platform)
        share()
        onNodeWithTag(VIEWER_SHARE).assertExists()
        onAllNodesWithTag(VIEWER_SHARE_ANSWER).assertCountEquals(0)
    }

    @Test
    fun sharingAgainWhileCopiedRestartsTheTwoSeconds() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.COPIED
        show(listOf(jpeg), platform)
        share()
        mainClock.advanceTimeBy(RESTART_BEFORE_END_MS)
        onNodeWithTag(VIEWER_SHARE_ANSWER).performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(ANSWER_MS - 500)
        onNodeWithTag(VIEWER_SHARE_ANSWER).assertExists()
        mainClock.advanceTimeBy(ANSWER_MS + SETTLE_MS)
        onAllNodesWithTag(VIEWER_SHARE_ANSWER).assertCountEquals(0)
        assertEquals(2, shared.size)
    }

    @Test
    fun aPressedAnswerPillKeepsItsStateLayerInsideItsRoundedShape() = runSkikoComposeUiTest(PhoneWindow) {
        result = MediaShared.COPIED
        show(listOf(jpeg), platform)
        share()
        val node = onNodeWithTag(VIEWER_SHARE_ANSWER)
        node.performMouseInput {
            moveTo(center)
            press()
        }
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val pixels = onRoot().captureToImage().toPixelMap()
        val y = bounds.top.toInt() + 1
        assertEquals(pixels[bounds.right.toInt() + 4, y], pixels[bounds.right.toInt() - 2, y])
    }

    private fun ComposeUiTest.onAllShareButtons() = onAllNodesWithContentDescription("Share").fetchSemanticsNodes().size

    private fun ComposeUiTest.share() {
        onNodeWithContentDescription("Share").performClick()
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.show(items: List<SeriesItem>, sharing: MediaShare?) {
        mainClock.autoAdvance = false
        setContent {
            WithRunner {
                val onShare = rememberMediaShare(sharing)
                TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
                    MaterialTheme(lightColorScheme(primary = Color.Black)) {
                        CompositionLocalProvider(LocalContentColor provides Color.White) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF304050))) {
                                MediaScreenLayout {
                                    if (viewerOpen) {
                                        HostedViewer(TileSeries(items, emptySet(), onShare = onShare), 0, Rect(40f, 40f, 120f, 120f), {
                                        }, {
                                            viewerOpen =
                                                false
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
    }

    private companion object {
        const val FRAMES = 60
        const val ANSWER_MS = 2000L
        const val SETTLE_MS = 1000L
        const val RESTART_BEFORE_END_MS = 600L
        const val CLIP_TIME_END = 100f
        const val CLIP_SOUND_WIDTH = 60f
    }
}
