package app.fresence.ui.offer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.platform.ImageClipboard
import app.fresence.ui.platform.Sharing
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.traceFrames
import kotlinx.coroutines.runBlocking
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ANSWER_SETTLE_MS = 400L
private val ACTION_HEIGHT = 56.dp
private const val ANSWER_FRAMES = 30
private const val COPIED_GONE_MS = 2_500L
private const val UNTIL_REVERT_MS = 1_400L
private const val REVERT_FRAMES = 50
private const val SHEET_SETTLE_MS = 1_000L
private const val SHEET_PADDING_DP = 48
private const val READABLE_SHARE = 0.1f
private const val FAINT_SHARE = 0.05f
private const val OWN_INK_SHARE = 0.5f
private const val SIDE_INSET = 12
private const val EDGE_INSET = 8
private const val FILL_INSET = 6

private class CopyingPlatform : BarePlatform() {
    var copied: ImageBitmap? = null
    override val imageClipboard = object : ImageClipboard {
        override fun copy(image: ImageBitmap) {
            copied = image
        }
    }
}

private class SharingPlatform : BarePlatform() {
    override val sharing = object : Sharing {
        override suspend fun share(text: String, image: ImageBitmap) {}

        override fun share(text: String) {}
    }
}

private class Link(val label: String, val copied: String, val locale: Locale)

private val English = Link("Copy link", "Copied", Locale.ENGLISH)
private val Russian = Link("Скопировать ссылку", "Скопировано", Locale.forLanguageTag("ru"))

private fun PixelMap.contrast(button: Rect): List<Float> {
    fun Color.value() = (red + green + blue) / 3
    val fill = this[button.left.roundToInt() + FILL_INSET, button.center.y.roundToInt()].value()
    return (button.top.roundToInt() + EDGE_INSET until button.bottom.roundToInt() - EDGE_INSET).flatMap { y ->
        (button.left.roundToInt() + SIDE_INSET until button.right.roundToInt() - SIDE_INSET).map { x -> this[x, y].value() - fill }
    }
}

private fun strengths(frames: List<PixelMap>, button: Rect, from: PixelMap, to: PixelMap): List<Pair<Float, Float>> {
    val old = from.contrast(button)
    val new = to.contrast(button)
    fun ownInk(mine: List<Float>, other: List<Float>): Pair<List<Int>, Float> {
        val full = mine.maxOf { abs(it) }
        val pixels = mine.indices.filter { abs(mine[it]) > full * OWN_INK_SHARE && abs(other[it]) < full * FAINT_SHARE }
        assertTrue(pixels.isNotEmpty(), "the two labels have no ink of their own")
        return pixels to pixels.map { abs(mine[it]) }.sorted()[pixels.size / 2]
    }
    val (oldInk, oldFull) = ownInk(old, new)
    val (newInk, newFull) = ownInk(new, old)
    return frames.map { frame ->
        val shown = frame.contrast(button)
        fun strength(pixels: List<Int>, full: Float) = pixels.map { abs(shown[it]) }.sorted()[pixels.size / 2] / full
        strength(oldInk, oldFull) to strength(newInk, newFull)
    }
}

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
class OfferTicketTest {
    private fun sheet(link: Link, width: Int, fontScale: Float = 1f, dark: Boolean = true, block: ComposeUiTest.() -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(link.locale)
        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                        MaterialTheme(fallbackColorScheme(dark), MotionScheme.expressive(), typography = fresenceTypography()) {
                            Surface {
                                Box(Modifier.width((width - SHEET_PADDING_DP).dp)) {
                                    WithRunner { OfferTicket("https://fresence.example/join#x", SharingPlatform(), "Invite", "Ann invites you") {} }
                                }
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(SHEET_SETTLE_MS)
                waitForIdle()
                mainClock.autoAdvance = false
                block()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun ComposeUiTest.buttons() = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }

    private fun assertOneLabelAtATime(link: Link, dark: Boolean) = sheet(link, width = 411, dark = dark) {
        val button = buttons()[1]
        onNodeWithText(link.label).performClick()
        val there = traceFrames(ANSWER_FRAMES, pixels = true).images
        mainClock.advanceTimeBy(UNTIL_REVERT_MS)
        val back = traceFrames(REVERT_FRAMES, pixels = true).images
        onNodeWithText(link.label).assertExists()
        for ((way, frames) in listOf("to ${link.copied}" to there, "back to ${link.label}" to back)) {
            val seen = strengths(frames, button, frames.first(), frames.last())
            val doubled = seen.indices.filter { seen[it].first > READABLE_SHARE && seen[it].second > READABLE_SHARE }
            val blank = seen.indices.filter { seen[it].first < FAINT_SHARE && seen[it].second < FAINT_SHARE }
            assertTrue(doubled.isEmpty(), "$way dark=$dark: both labels readable on frames $doubled of $seen")
            assertTrue(blank.isEmpty(), "$way dark=$dark: no label on frames $blank of $seen")
        }
    }

    @Test
    fun theCopyLabelSwapNeverShowsTwoLabelsNorNoneInRussian() {
        assertOneLabelAtATime(Russian, dark = true)
        assertOneLabelAtATime(Russian, dark = false)
    }

    @Test
    fun theCopyLabelSwapNeverShowsTwoLabelsNorNoneInEnglish() {
        assertOneLabelAtATime(English, dark = true)
    }

    @Test
    fun theCopyButtonKeepsItsSizeThroughTheCopiedAnswer() {
        for (link in listOf(English, Russian)) {
            for (width in listOf(360, 411)) {
                for (fontScale in listOf(1f, 1.3f)) {
                    sheet(link, width, fontScale) {
                        val rest = buttons()
                        onNodeWithText(link.label).performClick()
                        val seen = mutableListOf<List<Rect>>()
                        repeat(ANSWER_FRAMES) {
                            mainClock.advanceTimeByFrame()
                            seen += buttons()
                        }
                        onNodeWithText(link.copied).assertExists()
                        mainClock.advanceTimeBy(UNTIL_REVERT_MS)
                        repeat(REVERT_FRAMES) {
                            mainClock.advanceTimeByFrame()
                            seen += buttons()
                        }
                        onNodeWithText(link.label).assertExists()
                        seen.forEachIndexed { frame, bounds -> assertEquals(rest, bounds, "${link.label} $width dp x$fontScale, frame $frame") }
                    }
                }
            }
        }
    }

    @Test
    fun onAPhoneShareIsAnIconBesideAWideCopyLink() = runComposeUiTest {
        setContent { WithRunner { OfferTicket("https://fresence.example/join#x", SharingPlatform(), "Invite", "Ann invites you") {} } }

        val share = onNode(hasContentDescription("Share") and hasClickAction()).assertHeightIsAtLeast(ACTION_HEIGHT).fetchSemanticsNode().boundsInRoot
        val copy = onNode(hasText("Copy link") and hasClickAction()).assertHeightIsAtLeast(ACTION_HEIGHT).fetchSemanticsNode().boundsInRoot
        onNodeWithText("Share").assertDoesNotExist()
        assertEquals(share.height, share.width)
        assertEquals(share.height, copy.height)
        assertTrue(share.right < copy.left, "share $share is not left of copy $copy")
        assertTrue(copy.width > share.width * 2, "copy $copy is not the wide button beside $share")
    }

    @Test
    fun theCopyLinkStaysOnOneLineOnANarrowPhoneInRussian() {
        for (fontScale in listOf(1f, 1.3f)) {
            sheet(Russian, width = 360, fontScale = fontScale) {
                val labels = onAllNodes(hasText(Russian.label), useUnmergedTree = true)
                val layouts = mutableListOf<TextLayoutResult>()
                repeat(labels.fetchSemanticsNodes().size) { labels[it].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> read(layouts) } }
                assertTrue(layouts.isNotEmpty())
                for (layout in layouts) {
                    assertEquals(1, layout.lineCount, "x$fontScale")
                    assertFalse(layout.didOverflowHeight, "x$fontScale: the label is cut")
                }
            }
        }
    }

    @Test
    fun aSharePictureThatFailsShowsNoPictureOnTheCopyButton() = runComposeUiTest {
        mainClock.autoAdvance = false
        lateinit var runner: Runner
        val failing = object : BarePlatform() {
            override val sharing = object : Sharing {
                override suspend fun share(text: String, image: ImageBitmap) = error("share refused")

                override fun share(text: String) {}
            }
        }
        setContent {
            WithRunner {
                runner = LocalRunner.current
                OfferTicket("https://fresence.example/join#x", failing, "Invite", "Ann invites you") {}
            }
        }
        val wide = onNode(hasText("Copy link") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        onNode(hasContentDescription("Share") and hasClickAction()).performClick()
        repeat(2) {
            mainClock.advanceTimeBy(ANSWER_SETTLE_MS)
            waitForIdle()
        }
        assertEquals(wide, onNode(hasText("No picture") and hasClickAction()).fetchSemanticsNode().boundsInRoot)
        assertNull(runner.notices.shown)
        onNode(hasContentDescription("Share") and hasClickAction()).assertExists()
    }

    @Test
    fun onDesktopTheLinkActionsAreTheSameSizeAsOnAPhone() = runComposeUiTest {
        setContent { WithRunner { OfferTicket("https://fresence.example/join#x", CopyingPlatform(), "Invite", "Ann invites you") {} } }

        val copy = onNode(hasText("Copy link") and hasClickAction()).assertHeightIsAtLeast(ACTION_HEIGHT).fetchSemanticsNode().boundsInRoot
        val qr = onNode(hasText("Copy QR") and hasClickAction()).assertHeightIsAtLeast(ACTION_HEIGHT).fetchSemanticsNode().boundsInRoot
        assertEquals(copy.height, qr.height)
        assertEquals(copy.width, qr.width)
    }

    @Test
    fun ticketWithoutShareCopiesItsPicture() = runComposeUiTest {
        val platform = CopyingPlatform()
        setContent {
            WithRunner {
                OfferTicket("https://fresence.example/join#x", platform, "Invite", "Ann invites you") {}
            }
        }
        onNodeWithText("Copy QR").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.copied != null }
        assertTrue(assertNotNull(platform.copied).width > 0)
    }

    @Test
    fun copyingTheLinkTurnsItsButtonIntoCopiedInsteadOfANotice() = runComposeUiTest {
        mainClock.autoAdvance = false
        lateinit var runner: Runner
        setContent {
            WithRunner {
                runner = LocalRunner.current
                OfferTicket("https://fresence.example/join#x", BarePlatform(), "Invite", "Ann invites you") {}
            }
        }
        onNodeWithText("Copy link").performClick()
        mainClock.advanceTimeBy(ANSWER_SETTLE_MS)
        onNode(hasText("Copied") and hasClickAction()).assertExists()
        assertNull(runner.notices.shown)
        mainClock.advanceTimeBy(COPIED_GONE_MS)
        onNodeWithText("Copied").assertDoesNotExist()
        onNodeWithText("Copy link").assertExists()
    }

    @Test
    fun copyingTheLinkMorphsOneButtonInsteadOfFadingTwoThroughEachOther() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            WithRunner { OfferTicket("https://fresence.example/join#x", SharingPlatform(), "Invite", "Ann invites you") {} }
        }
        val before = onAllNodes(hasClickAction()).fetchSemanticsNodes().size
        onNodeWithText("Copy link").performClick()
        repeat(ANSWER_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(before, onAllNodes(hasClickAction()).fetchSemanticsNodes().size, "frame $it")
        }
        mainClock.advanceTimeBy(ANSWER_SETTLE_MS)
        onNode(hasText("Copied") and hasClickAction()).assertExists()
    }

    @Test
    fun aQrPictureThatFailsTurnsItsButtonRedInsteadOfANotice() = runComposeUiTest {
        mainClock.autoAdvance = false
        lateinit var runner: Runner
        val failing = object : BarePlatform() {
            override val imageClipboard = object : ImageClipboard {
                override fun copy(image: ImageBitmap) = error("clipboard refused")
            }
        }
        setContent {
            WithRunner {
                runner = LocalRunner.current
                OfferTicket("https://fresence.example/join#x", failing, "Invite", "Ann invites you") {}
            }
        }
        onNodeWithText("Copy QR").performClick()
        mainClock.advanceTimeBy(ANSWER_SETTLE_MS)
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            onAllNodes(hasText("No picture") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(runner.notices.shown)
        onNodeWithText("Copy link").assertExists()
    }

    @Test
    fun sharedTicketIsOpaqueWithAMarginAroundTheNotches() = runComposeUiTest {
        lateinit var ticket: GraphicsLayer
        lateinit var frame: GraphicsLayer
        setContent {
            ticket = rememberGraphicsLayer()
            frame = rememberGraphicsLayer()
        }
        val density = Density(1f)
        ticket.record(density, LayoutDirection.Ltr, IntSize(300, 500)) {}
        val shared = runBlocking { framed(ticket, frame, Color.DarkGray, margin = 24, density) }
        assertEquals(348, shared.width)
        assertEquals(548, shared.height)
        val pixels = shared.toPixelMap()
        val transparent = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }.count { it.alpha < 1f }
        assertTrue(transparent == 0, "transparent pixels: $transparent")
    }
}
