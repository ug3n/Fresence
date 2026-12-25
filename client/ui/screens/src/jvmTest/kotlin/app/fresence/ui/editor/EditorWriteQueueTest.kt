package app.fresence.ui.editor

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.TextTile
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val Typed = WireWidget(text = TextTile(text = "")).at(col = 0, row = 0)

class EditorWriteQueueTest : MainClockTest() {
    private val sample = SampleAgent(DemoClock())
    private val held = HeldAgent(sample)

    private fun TestScope.state() = closing(EditorState(held, emptyList(), null)).also { runCurrent() }

    private fun EditorState.type(text: String) = editBy { layout -> layout.copy(detail = listOf(Typed.copy(text = TextTile(text = text)))) }

    private fun texts() = held.written.map { it.main_card!!.layout!!.detail.single().text!!.text }

    @Test
    fun editsMadeDuringASaveAreCoalescedAndReachTheAgentInOrder() = runTestOnMain {
        val editor = state()
        held.hold()
        editor.type("a")
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        editor.type("ab")
        editor.type("abc")
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertEquals(1, held.started, "only the first write is in flight")
        assertEquals("abc", editor.ui.layout.detail.single().text!!.text, "typing shows at once")
        assertTrue(editor.saves.working)

        held.release()
        runCurrent()

        assertEquals(1, held.mostOpen)
        assertEquals(listOf("a", "abc"), texts())
        assertFalse(editor.saves.working)
    }

    @Test
    fun aRefusedWriteKeepsTheLatestEditAndShowsTheReason() = runTestOnMain {
        val editor = state()
        val before = sample.layout()
        held.hold()
        editor.type("a")
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        editor.type("ab")
        editor.type("abc")
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        held.failHeld(ClientError.Offline)
        runCurrent()

        assertEquals(1, held.started, "the queued edits never reach the agent")
        assertEquals(emptyList(), held.written)
        assertEquals(before, sample.layout())
        assertEquals("abc", editor.ui.layout.detail.single().text!!.text)
        assertEquals(ClientError.Offline, editor.ui.refusal)
        assertTrue(editor.saves.working)
    }
}
