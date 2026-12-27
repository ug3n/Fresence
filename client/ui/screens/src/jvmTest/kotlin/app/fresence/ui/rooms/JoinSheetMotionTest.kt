package app.fresence.ui.rooms

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.AccountName
import app.fresence.model.InvitePreviewView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.WithRunner
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.offer.TicketTint
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import okio.ByteString
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val SETTLED_MS = 800L
private const val HOST_TAG = "join_host"
private const val JUMP_SHARE = 0.6f
private const val MIN_MOVE_PX = 8f
private const val TWO_ROUNDED_SECTIONS_PX = 2f
private const val NANOS_PER_MS = 1_000_000L
private const val SWAP_PEEK_FRAMES = 3
private const val MAX_PEEK_FRAMES = 12
private val WIDE_SHEET = 640.dp
private const val LABEL_CLEAR_OF_SPINNER = 0.4f
private val PREVIEW = InvitePreviewView("https://fresence.example", RoomName("Friends"), AccountName("Alex"))

@OptIn(ExperimentalTestApi::class)
class JoinSheetMotionTest {
    private val ui = mutableStateOf(JoinUiState(null))

    private fun ComposeUiTest.sheet(start: JoinUiState, width: Dp = 400.dp) {
        ui.value = start
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                Column(Modifier.width(width).background(MaterialTheme.colorScheme.surface).testTag(HOST_TAG).padding(horizontal = 24.dp)) {
                    JoinSheetContent(ui.value, monoTint(), onJoin = {}, onDismiss = {})
                }
            }
        }
        frames((SETTLED_MS / FRAME_MS).toInt())
    }

    private fun ComposeUiTest.frames(count: Int, each: () -> Unit = {}) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    private fun ComposeUiTest.hostHeight() = onNodeWithTag(HOST_TAG).fetchSemanticsNode().boundsInRoot.height

    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.peakOf(text: String, rightShare: Float = 1f): Float {
        val image = onNodeWithText(text, useUnmergedTree = true).captureToImage().toPixelMap()
        val background = image[0, 0]
        var peak = 0f
        for (x in (image.width * (1 - rightShare)).toInt() until image.width) {
            for (y in 0 until image.height) {
                val pixel = image[x, y]
                peak = maxOf(peak, abs(pixel.red - background.red) + abs(pixel.green - background.green) + abs(pixel.blue - background.blue))
            }
        }
        return peak
    }

    private fun assertGlides(name: String, heights: List<Float>) {
        val moved = abs(heights.last() - heights.first())
        val biggest = heights.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(moved > MIN_MOVE_PX, "$name: the sheet did not change height: $heights")
        assertTrue(biggest < moved * JUMP_SHARE, "$name: the sheet jumped $biggest of $moved in one frame: $heights")
    }

    @Test
    fun theRoomAndInviterFadeInAndGrowTheSheetInsteadOfAppearingInOneFrame() = runComposeUiTest {
        sheet(JoinUiState(null))
        val heights = mutableListOf(hostHeight())
        ui.value = JoinUiState(PREVIEW)
        frames(SWAP_PEEK_FRAMES)
        var midInk: Float? = null
        repeat(MAX_PEEK_FRAMES) {
            if (midInk == null) {
                frames(1)
                midInk = runCatching { peakOf("Alex") }.getOrNull()
            }
        }
        val midHeight = hostHeight()
        heights += midHeight
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }
        val endInk = peakOf("Alex")

        val mid = midInk
        assertTrue(mid != null && mid < endInk * 0.9f, "the inviter name was already fully drawn mid-transition: $midInk of $endInk")
        assertTrue(midHeight > heights.first() && midHeight < heights.last(), "the sheet height was not between old and new mid-transition: $heights")
        assertGlides("preview in", heights)
    }

    @Test
    fun aFailedJoinShowsTwoTextLinesUnderTheHandleNotThree() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW, JoinPhase.Joining))
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Failed))
        frames((SETTLED_MS / FRAME_MS).toInt())

        val buttonTop = onNodeWithText("Retry").fetchSemanticsNode().boundsInRoot.top
        val above = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes().filter { it.boundsInRoot.bottom <= buttonTop }
        assertTrue(above.size == 2, "expected the inviter and one line above the stub, got ${above.map { it.config[SemanticsProperties.Text] }}")
        assertTrue(count("invited you to") == 0, "the inviter line stayed next to the error")
        assertTrue(count("Something went wrong") == 1, "the error is not shown once")
    }

    @Test
    fun aOneLineErrorOnAWideSheetTakesTheInviterLineWithoutMovingTheButtons() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW), WIDE_SHEET)
        val heights = mutableListOf(hostHeight())
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Failed))
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertTrue(heights.max() - heights.min() < 1f, "the sheet moved for a one-line error: $heights")
    }

    @Test
    fun aWrappingErrorGrowsTheSheetInsteadOfPushingTheButtonsDownInOneFrame() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW))
        val heights = mutableListOf(hostHeight())
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Gone))
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertGlides("error in", heights)
    }

    @Test
    fun anExpiredInviteCollapsesThePreviewAndTheJoinButtonInsteadOfCuttingThem() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW))
        val heights = mutableListOf(hostHeight())
        val buttons = onNodeWithTag(HOST_TAG).fetchSemanticsNode().boundsInRoot.bottom -
            onNode(hasText("Join") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Gone))
        frames((SETTLED_MS / FRAME_MS).toInt()) { heights += hostHeight() }

        assertTrue(count("Join") == 0, "the join button stayed")
        assertTrue(count("Close") == 0, "an info state kept a Close button")
        val limit = discloseStep(buttons) + TWO_ROUNDED_SECTIONS_PX
        assertTrue(heights.zipWithNext().all { (a, b) -> abs(b - a) <= limit }, "the sheet jumped past $limit: $heights")
    }

    private fun discloseStep(height: Float): Float {
        val spring = Motion.disclose<Float>().vectorize(Float.VectorConverter)
        val still = AnimationVector1D(0f)
        return (0..(SETTLED_MS / FRAME_MS).toInt())
            .map { spring.getValueFromNanos(it * FRAME_MS * NANOS_PER_MS, AnimationVector1D(height), still, still).value }
            .zipWithNext { a, b -> a - b }
            .max()
    }

    @Test
    fun theJoinLabelStaysForTheFadeOutInsteadOfBecomingTheSpinnerAtOnce() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW))
        assertTrue(count("Join") > 0, "no join label to start from")
        ui.value = JoinUiState(PREVIEW, JoinPhase.Joining)
        frames(1)
        frames(SWAP_PEEK_FRAMES)

        assertTrue(count("Join") > 0, "the label was gone mid-swap")
        frames((SETTLED_MS / FRAME_MS).toInt())
        assertTrue(count("Join") == 0, "the label never left")
    }

    @Test
    fun theRetryLabelFadesInAfterAFailureWithoutAJump() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW, JoinPhase.Joining))
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Failed))
        frames(1)
        frames(SWAP_PEEK_FRAMES)
        val midInk = peakOf("Retry", LABEL_CLEAR_OF_SPINNER)
        val midWhole = peakOf("Retry")
        frames((SETTLED_MS / FRAME_MS).toInt())
        val endInk = peakOf("Retry", LABEL_CLEAR_OF_SPINNER)

        assertTrue(midInk < endInk * 0.9f, "the label was already fully drawn mid-swap: $midInk of $endInk (whole box $midWhole)")
    }

    @Test
    fun notNowIsAFullWidthTonalButtonAsTallAsAnActionSheetButton() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW))

        onNode(hasText("Not now") and hasClickAction()).assertWidthIsEqualTo(352.dp).assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun theNotNowLabelStaysForTheFadeOutWhenTheInviteTurnsOutExpired() = runComposeUiTest {
        sheet(JoinUiState(PREVIEW))
        ui.value = JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Gone))
        frames(1)
        frames(SWAP_PEEK_FRAMES)

        assertTrue(count("Not now") > 0, "Not now was cut in one frame")
        frames((SETTLED_MS / FRAME_MS).toInt())
        assertTrue(count("Not now") == 0 && count("Close") == 0, "an info state kept a button")
        onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun anInfoInviteHasNoButtonAndStillClosesByAClickOutside() = runComposeUiTest {
        var dismisses = 0
        setContent {
            MaterialTheme {
                WithRunner {
                    Box(Modifier.fillMaxSize())
                    FresenceSheet(onDismiss = { dismisses++ }, dialog = true) {
                        JoinSheetContent(JoinUiState(PREVIEW, JoinPhase.Failed(JoinProblem.Gone)), monoTint(), onJoin = {}, onDismiss = { dismisses++ })
                    }
                }
            }
        }
        waitForIdle()

        onAllNodes(hasClickAction()).assertCountEquals(0)
        onNodeWithText("Join", substring = true).assertDoesNotExist()
        onNodeWithText("Invite expired", substring = true).assertExists()
        onAllNodes(isRoot()).onFirst().performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        assertTrue(dismisses == 1, "a click outside did not close the info sheet: $dismisses")
    }
}

@OptIn(ExperimentalTestApi::class)
class JoinSheetLineTest {
    @Test
    fun anInviteToAnUnnamedRoomSaysInvitedYouWithoutADanglingTo() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Column { JoinSheetContent(JoinUiState(PREVIEW.copy(roomName = RoomName(""))), monoTint(), onJoin = {}, onDismiss = {}) }
            }
        }
        onNodeWithText("invited you", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aSuccessfulJoinKeepsTheSpinnerWhileTheSheetClosesInsteadOfShowingJoinAgain() = runComposeUiTest {
        val ui = mutableStateOf(JoinUiState(PREVIEW, JoinPhase.Joining))
        setContent {
            MaterialTheme {
                Column { JoinSheetContent(ui.value, monoTint(), onJoin = {}, onDismiss = {}) }
            }
        }
        ui.value = JoinUiState(PREVIEW, JoinPhase.Joined(RoomId(ByteString.EMPTY)))
        waitForIdle()
        onAllNodesWithText("Join", useUnmergedTree = true).assertCountEquals(0)
    }
}

@Composable
private fun monoTint(): TicketTint = with(MaterialTheme.colorScheme) {
    TicketTint(surfaceContainerHigh, onSurface, onSurfaceVariant, outlineVariant, outlineVariant)
}
