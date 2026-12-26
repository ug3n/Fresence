package app.fresence.ui.room

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.saveable.SaverScope
import app.fresence.card.tile.HoldClaims
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HoldMenuStateTest {
    private fun open() = HoldMenu().apply { show() }

    @Test
    fun hideTurnsTheFooterIntoTheDurationsAndKeepsTheMenuOpen() {
        val menu = open()
        menu.pick(HoldItem.HideOptions)
        assertEquals(HoldStep.HIDE, menu.step)
        assertTrue(menu.open)
    }

    @Test
    fun thePencilOnTheStatusLineOpensTheNote() {
        val menu = open()
        menu.pick(HoldItem.HideOptions)
        menu.pick(HoldItem.Note)
        assertEquals(HoldStep.NOTE, menu.step)
        assertTrue(menu.open)
    }

    @Test
    fun backLeavesTheNoteThenTheDurationsThenTheMenu() {
        val menu = open()
        menu.pick(HoldItem.HideOptions)
        menu.pick(HoldItem.Note)
        menu.back(hidden = false)
        assertEquals(HoldStep.HIDE, menu.step)
        menu.back(hidden = false)
        assertEquals(HoldStep.MAIN, menu.step)
        assertTrue(menu.open)
        menu.back(hidden = false)
        assertFalse(menu.open)
    }

    @Test
    fun backFromTheNoteWhileHiddenReturnsToShowingUp() {
        val menu = open()
        menu.pick(HoldItem.Note)
        menu.back(hidden = true)
        assertEquals(HoldStep.MAIN, menu.step)
        assertTrue(menu.open)
    }

    @Test
    fun theNextHoldStartsAtTheFirstStep() {
        val menu = open()
        menu.pick(HoldItem.HideOptions)
        menu.dismiss()
        menu.show()
        assertEquals(HoldStep.MAIN, menu.step)
    }

    @Test
    fun aReopenThatFindsNoCardLeavesTheFooterAHoldPrepared() {
        val saved = checkNotNull(with(HoldMenu.saver()) { SaverScope { true }.save(open()) })
        val restored = checkNotNull(HoldMenu.saver().restore(saved))
        restored.pressDown(HeldCard(restored, HoldClaims())).charge(prepare = true)

        runBlocking(EndlessFrames) { restored.reopen() }

        assertTrue(restored.preparing, "giving up the reopening dropped the footer composed for the held card")
    }

    private object EndlessFrames : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(0L)
    }
}
