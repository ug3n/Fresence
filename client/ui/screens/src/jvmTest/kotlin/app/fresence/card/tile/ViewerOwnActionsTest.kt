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
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_NOTIFY
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.traceFrames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerOwnActionsTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val jpeg = photoOf("photo_jpeg", start + 1.hours, start).toShot("/files/photo_jpeg")
    private val deleted = mutableListOf<String>()
    private val notifiedIds = mutableListOf<String>()
    private var notified by mutableStateOf(false)

    private val actions = OwnPostActions(
        notified = { notified },
        notify = {
            notifiedIds += it.id
            notified = true
        },
        delete = { deleted += it.id },
    )

    @Test
    fun theBellNotifiesFriendsOfTheShownPostInOneTapAndStaysOnAsAMark() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        onNodeWithTag(VIEWER_NOTIFY).assertIsEnabled().performClick()
        frames()
        assertEquals(listOf(jpeg.id), notifiedIds)
        onNodeWithTag(VIEWER_NOTIFY).assertIsNotEnabled()
    }

    @Test
    fun deleteAsksForASecondTapBeforeItDeletes() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        onNodeWithContentDescription("Delete photo").performClick()
        frames()
        assertEquals(emptyList(), deleted)
        onNodeWithText("Delete").performClick()
        frames()
        assertEquals(listOf(jpeg.id), deleted)
    }

    @Test
    fun theDeleteAskTurnsTheTrashIntoThePillWithoutAJumpOfPixels() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        val bell = onNodeWithTag(VIEWER_NOTIFY).fetchSemanticsNode().boundsInRoot
        val close = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot
        val bar = Rect(bell.left, bell.top, close.right, bell.bottom)
        val trace = traceFrames(ASK_FRAMES, pixels = true) { if (it == 0) onNodeWithContentDescription("Delete photo").performClick() }
        trace.assertNoPop("the delete ask in the bottom bar", bar, popShare = ASK_POP_SHARE)
    }

    @Test
    fun theBellStaysPutWhileTheDeleteAskGrows() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        val bellLefts = mutableListOf<Float>()
        repeat(ASK_FRAMES) {
            if (it == 0) onNodeWithContentDescription("Delete photo").performClick()
            mainClock.advanceTimeByFrame()
            bellLefts += onNodeWithTag(VIEWER_NOTIFY).fetchSemanticsNode().boundsInRoot.left
        }
        assertTrue(bellLefts.max() - bellLefts.min() <= 1f, "the bell moved: $bellLefts")
    }

    @Test
    fun theDeleteAskGoesBackWhenNobodyConfirms() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        onNodeWithContentDescription("Delete photo").performClick()
        frames()
        mainClock.advanceTimeBy(5000)
        frames()
        onNodeWithContentDescription("Delete photo").assertExists()
        assertEquals(emptyList(), deleted)
    }

    @Test
    fun theOwnActionsSitInTheBottomBarBesideShareAndCloseInsideThePhoneWidth() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        val close = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot
        val bell = onNodeWithTag(VIEWER_NOTIFY).fetchSemanticsNode().boundsInRoot
        val delete = onNodeWithTag(VIEWER_DELETE).fetchSemanticsNode().boundsInRoot
        val age = onNodeWithTag(POST_RING_AGE).fetchSemanticsNode().boundsInRoot
        assertTrue(bell.top > age.bottom && delete.top > age.bottom, "own actions left the header")
        assertTrue(bell.left >= 0f && delete.right <= close.left, "own actions sit left of close")
        assertTrue(close.right <= PhoneWindow.width, "the bar overflows the phone width")
        onNodeWithContentDescription("Delete photo").performClick()
        frames()
        val pill = onNodeWithTag(VIEWER_DELETE).fetchSemanticsNode().boundsInRoot
        assertTrue(pill.left >= bell.right && pill.right <= close.left, "the confirm pill overflows the bar")
    }

    @Test
    fun aViewerWithoutOwnActionsHasNeitherButton() = runSkikoComposeUiTest(PhoneWindow) {
        show(null)
        onAllNodesWithTag(VIEWER_NOTIFY).assertCountEquals(0)
        onAllNodesWithTag(VIEWER_DELETE).assertCountEquals(0)
    }

    private fun ComposeUiTest.frames() = repeat(FRAMES) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.show(own: OwnPostActions?) {
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme(lightColorScheme(primary = Color.Black)) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF304050))) {
                            MediaScreenLayout {
                                val series = TileSeries(listOf(jpeg), emptySet(), ownActions = own)
                                val origin = Rect(40f, 40f, 120f, 120f)
                                HostedViewer(series, 0, origin, onFullscreen = {}, onDismiss = {})
                            }
                        }
                    }
                }
            }
        }
        frames()
    }

    private companion object {
        const val FRAMES = 60
        const val ASK_FRAMES = 30
        const val ASK_POP_SHARE = 0.13f
    }
}
