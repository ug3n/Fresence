@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Layout
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CardEditorUndoTest : MainClockTest() {
    private class Applied(val state: EditorState, val undoLabel: String, val before: Layout)

    private fun withAppliedSet(check: ComposeUiTest.(Applied) -> Unit) {
        lateinit var state: EditorState
        val undoLabel = runBlocking { getString(Res.string.action_undo) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(SampleAgent(DemoClock()), listOf("battery", "cpu"), Sample.friends)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme {
                        Box {
                            CardEditor(state, TestPlatform, onBack = {})
                            NoticeHost(runner.notices)
                        }
                    }
                }
            }
            waitUntil("the starter sets are loaded", UI_WAIT_MS) { state.sets.any { it.id == "coder" } }
            waitForIdle()
            val before = state.ui.layout
            mainClock.autoAdvance = false
            runOnIdle { state.applySet("coder") }
            waitUntil("the set is applied", UI_WAIT_MS) { state.ui.layout != before }
            mainClock.advanceTimeBy(NOTICE_SETTLE_MS)
            check(Applied(state, undoLabel, before))
        }
        state.close()
    }

    @Test
    fun theSetAppliedUndoSitsInTheEditorLineNotInAFloatingNotice() = withAppliedSet { applied ->
        onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
        val line = onNodeWithText("now uses", substring = true).fetchSemanticsNode().boundsInRoot
        val undo = onNodeWithText(applied.undoLabel).fetchSemanticsNode().boundsInRoot
        assertTrue(undo.top < line.bottom && undo.bottom > line.top, "undo $undo is off the line $line")
    }

    @Test
    fun theUndoActionRestoresTheCard() = withAppliedSet { applied ->
        onNodeWithText(applied.undoLabel).performClick()
        mainClock.advanceTimeBy(NOTICE_SETTLE_MS)
        waitUntil("the old card is back", UI_WAIT_MS) { applied.state.ui.layout == applied.before }
        assertNull(applied.state.ui.undo)
    }

    @Test
    fun theSetAppliedUndoStaysUntilTheNextEdit() = withAppliedSet { applied ->
        mainClock.advanceTimeBy(UNDO_WINDOW_MS)
        onNodeWithText(applied.undoLabel).assertExists()
        runOnIdle { applied.state.editBy { it.copy(row = it.row.drop(1)) } }
        mainClock.advanceTimeBy(NOTICE_SETTLE_MS)
        assertNull(applied.state.ui.undo)
        onNodeWithText(applied.undoLabel).assertDoesNotExist()
        assertNotEquals(applied.before, applied.state.ui.layout)
    }

    private companion object {
        const val NOTICE_SETTLE_MS = 500L
        const val UNDO_WINDOW_MS = 8_000L
    }
}
