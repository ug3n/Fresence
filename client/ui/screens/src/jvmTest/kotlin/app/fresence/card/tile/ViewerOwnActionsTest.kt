@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_NOTIFY
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.card.media.VIEWER_SHARE_ANSWER
import app.fresence.ui.app.TileTime
import app.fresence.uikit.Answer
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertNoOverlap
import app.fresence.uikit.runSkikoComposeUiTest
import java.util.Locale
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
    fun theTrashDeletesInOneTap() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        onNodeWithContentDescription("Delete photo").performClick()
        frames()
        assertEquals(listOf(jpeg.id), deleted)
    }

    @Test
    fun theOwnActionsStandAtTheBottomOfThePhoneAndTheHeaderKeepsTheAgeAndTheClose() = runSkikoComposeUiTest(PhoneWindow) {
        show(actions)
        val close = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot
        val bell = onNodeWithTag(VIEWER_NOTIFY).fetchSemanticsNode().boundsInRoot
        val delete = onNodeWithTag(VIEWER_DELETE).fetchSemanticsNode().boundsInRoot
        val age = onNodeWithTag(POST_RING_AGE).fetchSemanticsNode().boundsInRoot
        assertTrue(minOf(bell.top, delete.top) > maxOf(age.bottom, close.bottom), "own actions stand in the header")
        assertTrue(minOf(bell.top, delete.top) > PhoneWindow.height / 2, "own actions left the bottom of the screen")
        assertTrue(maxOf(bell.bottom, delete.bottom) <= PhoneWindow.height, "own actions overflow the phone height")
        assertTrue(bell.left >= 0f && delete.right <= PhoneWindow.width, "own actions overflow the phone width")
        assertTrue(age.right <= close.left && close.right <= PhoneWindow.width, "the header overflows the phone width")
    }

    @Test
    fun aViewerWithoutOwnActionsHasNeitherButton() = runSkikoComposeUiTest(PhoneWindow) {
        show(null)
        onAllNodesWithTag(VIEWER_NOTIFY).assertCountEquals(0)
        onAllNodesWithTag(VIEWER_DELETE).assertCountEquals(0)
    }

    @Test
    fun everyOwnControlStandsWholeAndApartOnANarrowPhoneInEnglish() = everyOwnControlStandsWholeAndApart(NarrowPhone, "en", "Copied")

    @Test
    fun everyOwnControlStandsWholeAndApartOnANarrowPhoneInRussian() = everyOwnControlStandsWholeAndApart(NarrowPhone, "ru", "Скопировано")

    @Test
    fun everyOwnControlStandsWholeAndApartInTheSmallestLightbox() = everyOwnControlStandsWholeAndApart(SmallestLightbox, "ru", "Скопировано")

    private fun everyOwnControlStandsWholeAndApart(window: Size, language: String, copied: String) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            runSkikoComposeUiTest(window) {
                var case by mutableStateOf(OwnCase(1, 1f, false))
                val reply = Answer<ShareReply> { 1.hours }
                val share = ShareAction(reply) {}
                val fullscreen = mutableIntStateOf(0)
                val rooms = OwnPostActions({ false }, {}, {}) { _, _ -> Box(Modifier.fillMaxWidth().height(48.dp).testTag(ROOMS)) }
                mainClock.autoAdvance = false
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(1f, case.fontScale)) {
                        key(case) {
                            val items = List(case.pages) { reel("clip$it", it + 1, start) }
                            Viewer(TileSeries(items, emptySet(), own = true, onShare = share, ownActions = rooms)) {
                                fullscreen.intValue = if (it) 1 else 0
                            }
                        }
                    }
                }
                val failures = mutableListOf<String>()
                for (fontScale in listOf(1f, 1.3f)) {
                    for (pages in listOf(1, 7, 8, 12)) {
                        for (answered in listOf(false, true)) {
                            if (answered) reply.show(ShareReply.COPIED) else reply.clear()
                            case = OwnCase(pages, fontScale, answered)
                            frames()
                            val stripGivesWay = window == NarrowPhone && answered
                            runCatching { assertOwnControls(case, copied, pager = pages > 1 && !stripGivesWay) }
                                .onFailure { failures += "$case: ${it.message}" }
                            onNodeWithTag(VIEWER_CLOSE).performClick()
                            frames()
                            if (fullscreen.intValue != 0) failures += "$case: Close did not answer"
                        }
                    }
                }
                assertEquals("", failures.joinToString("\n"))
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun ComposeUiTest.assertOwnControls(case: OwnCase, copied: String, pager: Boolean) {
        val tags = listOfNotNull(
            VIEWER_NOTIFY,
            VIEWER_DELETE,
            VIEWER_CLOSE,
            VIEWER_METER,
            ROOMS,
            if (case.answered) VIEWER_SHARE_ANSWER else VIEWER_SHARE,
            VIEWER_DOTS.takeIf { pager },
        )
        if (case.answered) onNodeWithText(copied, useUnmergedTree = true).assertExists()
        val matchers = tags.map { hasTestTag(it) }.toTypedArray()
        assertInsideWindow(*matchers)
        assertNoOverlap(*matchers)
        tags.forEach {
            val target = onNodeWithTag(it).fetchSemanticsNode().touchBoundsInRoot
            val tall = if (it == VIEWER_DOTS) target.height + STRIP_REACH * 2 else target.height
            assertTrue(target.width >= TARGET && tall >= TARGET, "$it is $target")
        }
        if (pager && NarrowPhone.width == onRoot().fetchSemanticsNode().size.width.toFloat()) assertStripTakesATapAboveIt()
    }

    private fun ComposeUiTest.assertStripTakesATapAboveIt() {
        val before = shownAge()
        onNodeWithTag(VIEWER_DOTS).performTouchInput { click(Offset(width - STRIP_REACH, -STRIP_REACH + 0.5f)) }
        frames()
        assertTrue(shownAge() != before, "the strip did not take a tap above it")
    }

    private fun ComposeUiTest.shownAge(): String {
        val age = onNodeWithTag(POST_RING_AGE, useUnmergedTree = true).fetchSemanticsNode()
        return age.config[SemanticsProperties.Text].joinToString()
    }

    private fun ComposeUiTest.frames() = repeat(FRAMES) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.show(own: OwnPostActions?) {
        mainClock.autoAdvance = false
        setContent { Viewer(TileSeries(listOf(jpeg), emptySet(), ownActions = own)) }
        frames()
    }

    @Composable
    private fun Viewer(series: TileSeries, onFullscreen: (Boolean) -> Unit = {}) {
        TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
            MaterialTheme(lightColorScheme(primary = Color.Black)) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF304050))) {
                        MediaScreenLayout {
                            val origin = Rect(40f, 40f, 120f, 120f)
                            HostedViewer(series, 0, origin, onFullscreen = onFullscreen, onDismiss = {})
                        }
                    }
                }
            }
        }
    }

    private data class OwnCase(val pages: Int, val fontScale: Float, val answered: Boolean)

    private companion object {
        val NarrowPhone = Size(320f, 640f)
        val SmallestLightbox = Size(840f, 700f)
        const val ROOMS = "rooms_slot"
        const val TARGET = 48f
        const val STRIP_REACH = 4f
        const val FRAMES = 60
    }
}
