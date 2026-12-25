package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.UpdateDownload
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.ui.room.NoMotion
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Now = Instant.parse("2026-10-01T12:00:00Z")
private const val CHANGE_FRAMES = 3
private const val ROUNDING_PX = 1f

private fun Rect.near(other: Rect) = listOf(left - other.left, top - other.top, right - other.right, bottom - other.bottom).all { abs(it) <= ROUNDING_PX }

@OptIn(ExperimentalTestApi::class)
class SettingsMotionTest : MainClockTest() {
    private fun ComposeUiTest.drawnBounds(node: () -> SemanticsNodeInteraction): Rect? =
        runCatching { node().fetchSemanticsNode().boundsInRoot }.getOrNull()?.takeIf { !it.isEmpty }

    private fun ComposeUiTest.framesAfterTheChange(node: () -> SemanticsNodeInteraction): List<Rect?> = List(CHANGE_FRAMES) {
        mainClock.advanceTimeByFrame()
        drawnBounds(node)
    }

    private fun ComposeUiTest.atRestAfterOneFrame(node: () -> SemanticsNodeInteraction) {
        val frames = framesAfterTheChange(node)
        mainClock.advanceTimeBy(1_000)
        val rest = drawnBounds(node)
        val drawn = frames.filterNotNull()
        assertTrue(rest != null && drawn.isNotEmpty() && drawn.all { it.near(rest) }, "every drawn frame after the change is the end state $rest: $frames")
    }

    private fun ComposeUiTest.goneAfterOneFrame(node: () -> SemanticsNodeInteraction) {
        val before = drawnBounds(node)
        val frames = framesAfterTheChange(node)
        assertEquals<Rect?>(null, frames.last(), "gone within $CHANGE_FRAMES frames: $frames")
        assertEquals<List<Rect>>(listOfNotNull(before), frames.filterNotNull().distinct(), "no frame between shown and gone: $frames")
    }

    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        mainClock.autoAdvance = false
        setContent { MaterialTheme { TileTime(Now) { content() } } }
        mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun atScaleZeroTheClosedReportsOpenAndCloseAtOnce() = runOnMainClock(effectContext = NoMotion) {
        val fixed = SentReport(
            "K7QX",
            FeedbackKind.BUG,
            "Card stuck",
            Now,
            claimed = true,
            seenAt = Now,
            server = FeedbackReport(code = "K7QX", kind = "bug", title = "Card stuck", status = FeedbackReportStatus.DONE, createdAt = Now, updatedAt = Now),
        )
        show { ReportsScreen(listOf(fixed), onOpen = {}, onReadAll = {}, onBack = {}) }

        onNodeWithText("Closed").performClick()
        atRestAfterOneFrame { onNodeWithText(fixed.message) }

        onNodeWithText("Closed").performClick()
        goneAfterOneFrame { onNodeWithText(fixed.message) }
    }

    @Test
    fun atScaleZeroTheUpdateControlSwapsAtOnce() = runOnMainClock(effectContext = NoMotion) {
        var checking by mutableStateOf(false)
        var download by mutableStateOf<UpdateDownload?>(null)
        var ready by mutableStateOf<ReadyUpdate?>(null)
        show { AboutHeader("Version 1.0", ready, download, canCheck = true, checking = checking, onCheck = {}) }
        onNodeWithText("Check for updates").fetchSemanticsNode()

        checking = true
        goneAfterOneFrame { onNodeWithText("Check for updates") }

        download = UpdateDownload(received = 1_048_576, total = 4_194_304)
        atRestAfterOneFrame { onNodeWithText("1 of 4 MB", substring = true) }

        ready = ReadyUpdate(blocked = false, summary = "Version 1.1 is ready", action = "Restart", onClick = {})
        goneAfterOneFrame { onNodeWithText("1 of 4 MB", substring = true) }
        onNodeWithText("Restart").assertExists()
    }

    @Test
    fun anUpdateUnderwayShowsItsVersionAndABarInPlaceOfTheCheckButton() = runOnMainClock(effectContext = NoMotion) {
        var updatingTo by mutableStateOf<String?>(null)
        var ready by mutableStateOf<ReadyUpdate?>(null)
        val bar = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        show { AboutHeader("Version 1.0", ready, null, canCheck = true, checking = false, onCheck = {}, updatingTo = updatingTo) }
        onNodeWithText("Check for updates").fetchSemanticsNode()
        onAllNodes(bar).assertCountEquals(0)

        updatingTo = "1.1"
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Check for updates").assertDoesNotExist()
        onNodeWithText("Updating to version 1.1").assertExists()
        onNodeWithText("Version 1.0").assertDoesNotExist()
        onAllNodes(bar).assertCountEquals(1)

        ready = ReadyUpdate(blocked = false, summary = "Version 1.1 is ready", action = "Restart", onClick = {})
        atRestAfterOneFrame { onNodeWithText("Restart") }
        onNodeWithText("Updating to version 1.1").assertDoesNotExist()
        onAllNodes(bar).assertCountEquals(0)
    }

    @Test
    fun atScaleZeroAWordRuleAndTheAddButtonAppearAndLeaveAtOnce() = runOnMainClock(effectContext = NoMotion) {
        var rules by mutableStateOf(emptyList<String>())
        show { Words(rules, onAdd = {}, onRemove = {}) }

        rules = listOf("tinder")
        atRestAfterOneFrame { onNodeWithText("tinder") }
        rules = emptyList()
        goneAfterOneFrame { onNodeWithText("tinder") }

        onNode(hasSetTextAction()).performTextInput("slack")
        atRestAfterOneFrame { onNodeWithContentDescription("Add") }
        onNode(hasSetTextAction()).performTextClearance()
        goneAfterOneFrame { onNodeWithContentDescription("Add") }
    }

    @Test
    fun theAvatarEditorStaysUnderTheProfilePageUntilItIsOpaque() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        mainClock.autoAdvance = false
        setContent { MaterialTheme { WithRunner { ProfilePage(state, BarePlatform(), onBack = {}) } } }
        mainClock.advanceTimeBy(1_000)
        state.avatar.start()
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Profile photo").assertExists()

        state.avatar.cancel()
        repeat(3) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Profile photo").assertExists()
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Profile photo").assertDoesNotExist()
    }

    @Test
    fun atScaleZeroThePickPromptTurnsIntoTheAppCountAtOnce() = runOnMainClock(effectContext = NoMotion) {
        var chosen by mutableStateOf(emptyList<String>())
        show { HiddenApps(chosen) {} }

        chosen = listOf("slack")
        atRestAfterOneFrame { onNodeWithText("1 app") }
        onNodeWithText("Choose apps").assertDoesNotExist()
    }
}
