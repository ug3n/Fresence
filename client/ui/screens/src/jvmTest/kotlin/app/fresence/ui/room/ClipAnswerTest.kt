package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_app_only
import app.fresence.ui.resources.outbox_reason_unreadable
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.ClipStartDelay
import app.fresence.ui.room.clip.fill
import app.fresence.ui.room.clip.ink
import app.fresence.uikit.Answer
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

private const val FAB = "Photos and clips"
private const val DENIED = "Needs camera and mic"
private const val COULD_NOT = "Could not record"
private const val LONGEST_REFUSAL = "The file is gone from this device"
private const val FRAME_MS = 16L
private const val FAILED_HOLD_MS = 4000L
private const val DENIED_HOLD_MS = 6000L
private const val SETTLE_MS = 800L
private const val LARGE_FONT = 1.3f
private const val DOUBLE_FONT = 2f

@OptIn(ExperimentalTestApi::class)
class ClipAnswerTest : MainClockTest() {
    private val control = ClipControl(initialHints = ClipHints.Learned)
    private val post by lazy { testPost() }
    private var permitted = true
    private lateinit var runner: Runner

    private val session = FakeClipSession { control.now }.apply { still = ImageBitmap(2, 2) }

    private val recorder = object : ClipRecorder {
        override val permitted get() = this@ClipAnswerTest.permitted

        override suspend fun requestPermissions() = false

        @Composable
        override fun rememberSession(): ClipSession = session
    }

    private fun ComposeUiTest.screen(fontScale: Float = 1f) {
        mainClock.autoAdvance = false
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    WithRunner {
                        runner = LocalRunner.current
                        Box(Modifier.size(360.dp, 760.dp)) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) {
                                ClipFab(recorder, control, menuOpen = false, onTap = {})
                            }
                            ClipOverlay(recorder, control, post)
                        }
                    }
                }
            }
        }
        frames(SETTLE_MS)
    }

    private fun ComposeUiTest.assertWhole(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertFalse(layouts.single().hasVisualOverflow, "$text is cut to ${layouts.single().lineCount} lines")
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt() + 1) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.holdTheButton() {
        onNodeWithContentDescription(FAB).performTouchInput { down(center) }
        frames(ClipStartDelay.inWholeMilliseconds + 100)
        onNodeWithContentDescription(FAB).performTouchInput { up() }
        frames(SETTLE_MS)
    }

    private fun ComposeUiTest.recordAndSend() {
        control.press()
        frames(ClipStartDelay.inWholeMilliseconds + 2000)
        control.release()
        frames(SETTLE_MS)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        onNode(hasContentDescription("Stop")).performTouchInput { click() }
        frames(1500)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        onNode(hasText("Send") and hasClickAction()).performClick()
        frames(2000)
    }

    @Test
    fun aRefusedCameraPermissionTurnsTheClipButtonIntoItsReasonAndBackAfterSixSeconds() = runOnMainClock {
        permitted = false
        screen()
        onAllNodesWithText(DENIED).assertCountEquals(0)

        holdTheButton()
        onNodeWithText(DENIED).assertExists()
        assertNull(runner.notices.shown)

        frames(DENIED_HOLD_MS - SETTLE_MS * 2)
        onNodeWithText(DENIED).assertExists()
        frames(SETTLE_MS * 3)
        onAllNodesWithText(DENIED).assertCountEquals(0)
        onNodeWithContentDescription(FAB).assertExists()
    }

    @Test
    fun aClipThatCannotBeFinishedTurnsTheClipButtonIntoCouldNotRecordAndBackAfterFourSeconds() = runOnMainClock {
        session.failingFinishes = 1
        screen()
        recordAndSend()
        onNodeWithText(COULD_NOT).assertExists()
        assertNull(runner.notices.shown)

        frames(FAILED_HOLD_MS + SETTLE_MS)
        onAllNodesWithText(COULD_NOT).assertCountEquals(0)
    }

    @Test
    fun theClipButtonAnswerFitsTheWindowAtTheLargestFontScale() = runOnMainClock {
        permitted = false
        screen(LARGE_FONT)
        holdTheButton()
        onNodeWithText(DENIED).assertExists()
        assertInsideWindow(hasText(DENIED))
        assertTextsLaidOut(hasText(DENIED))
    }

    @Test
    fun aLongRefusalOnTheClipButtonWrapsInsteadOfClippingAtDoubleFont() = runOnMainClock {
        screen(DOUBLE_FONT)
        runOnIdle { control.answer.show(ClipAnswer.refused(Res.string.outbox_reason_unreadable)) }
        frames(SETTLE_MS)
        onNodeWithText(LONGEST_REFUSAL).assertExists()
        assertInsideWindow(hasText(LONGEST_REFUSAL))
        assertTextsLaidOut(hasText(LONGEST_REFUSAL))
        assertWhole(LONGEST_REFUSAL)
    }

    @Test
    fun aLongRefusalOnThePhotoButtonWrapsInsteadOfClippingAtDoubleFont() = runOnMainClock {
        mainClock.autoAdvance = false
        val answer = Answer<ClipAnswer> { it.hold }
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, DOUBLE_FONT)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.size(360.dp, 760.dp)) {
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) { PhotoFab(answer) {} }
                    }
                }
            }
        }
        frames(SETTLE_MS)
        runOnIdle { answer.show(ClipAnswer.refused(Res.string.outbox_reason_unreadable)) }
        frames(SETTLE_MS)
        onNodeWithText(LONGEST_REFUSAL).assertExists()
        assertInsideWindow(hasText(LONGEST_REFUSAL))
        assertTextsLaidOut(hasText(LONGEST_REFUSAL))
        assertWhole(LONGEST_REFUSAL)
    }

    @Test
    fun aLockedAnswerIsNeutralAndARefusalStaysRed() {
        val scheme = darkColorScheme()
        val locked = ClipAnswer.locked(Res.string.demo_app_only)
        assertEquals(scheme.inverseSurface to scheme.inverseOnSurface, locked.fill(scheme) to locked.ink(scheme))
        assertEquals(scheme.errorContainer to scheme.onErrorContainer, ClipAnswer.DENIED.fill(scheme) to ClipAnswer.DENIED.ink(scheme))
    }

    @Test
    fun aSecondHoldAfterTheAnswerLeftShowsItAgain() = runOnMainClock {
        permitted = false
        screen()
        holdTheButton()
        frames(DENIED_HOLD_MS + SETTLE_MS)
        onAllNodesWithText(DENIED).assertCountEquals(0)
        holdTheButton()
        onNodeWithText(DENIED).assertExists()
    }
}
