package app.fresence.ui.room.clip

import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipTake
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val length = 23.seconds
private val flip = 9.seconds

private fun edits() = ClipEdits(length, marks = listOf(flip))

class ClipEditTest {
    @Test
    fun freshTakeKeepsEverythingAndHasNothingToUndo() {
        val fresh = edits()
        assertEquals(ClipCut(Duration.ZERO, length), fresh.cut)
        assertFalse(fresh.changed)
        assertFalse(fresh.canUndo)
        assertEquals(fresh, fresh.undo())
    }

    @Test
    fun handlesStayInsideTheClipAndKeepAMinimumBetweenThem() {
        val fresh = edits()
        assertEquals(Duration.ZERO, fresh.startAt((-2).seconds).start)
        assertEquals(ClipCut(length - ClipMinCut, length), fresh.startAt(40.seconds))
        assertEquals(length, fresh.endAt(40.seconds).end)
        assertEquals(ClipCut(Duration.ZERO, ClipMinCut), fresh.endAt((-2).seconds))
    }

    @Test
    fun handlePushedIntoTheMinimumDragsTheOtherOneAlong() {
        val fresh = edits()
        val trimmed = fresh.commit(fresh.startAt(10.seconds))
        assertEquals(ClipCut(3.seconds - ClipMinCut, 3.seconds), trimmed.endAt(3.seconds))
        val shortened = fresh.commit(fresh.endAt(12.seconds))
        assertEquals(ClipCut(15.seconds, 15.seconds + ClipMinCut), shortened.startAt(15.seconds))
    }

    @Test
    fun handleSnapsToACameraFlipOrPauseOnlyWhenClose() {
        val fresh = edits()
        assertEquals(flip, fresh.startAt(flip - 150.milliseconds, snap = 200.milliseconds).start)
        assertEquals(flip - 300.milliseconds, fresh.startAt(flip - 300.milliseconds, snap = 200.milliseconds).start)
        assertEquals(length, fresh.endAt(length - 100.milliseconds, snap = 200.milliseconds).end)
    }

    @Test
    fun undoWalksBackOneEditAtATime() {
        val fresh = edits()
        val trimmed = fresh.commit(fresh.startAt(2.seconds))
        val muted = trimmed.toggleSound()
        assertTrue(muted.cut.muted)
        assertEquals(trimmed.cut, muted.undo().cut)
        assertEquals(fresh.cut, muted.undo().undo().cut)
        assertFalse(muted.undo().undo().canUndo)
    }

    @Test
    fun resetRestoresTheTakeAndCanItselfBeUndone() {
        val fresh = edits()
        val edited = fresh.commit(fresh.endAt(15.seconds)).toggleSound()
        val reset = edited.reset()
        assertEquals(fresh.cut, reset.cut)
        assertFalse(reset.changed)
        assertEquals(edited.cut, reset.undo().cut)
        assertEquals(reset, reset.reset())
    }

    @Test
    fun committingTheSameCutAddsNoUndoStep() {
        val fresh = edits()
        assertEquals(fresh, fresh.commit(fresh.startAt(Duration.ZERO)))
    }

    @Test
    fun clipShorterThanTheMinimumStaysWhole() {
        val short = ClipEdits(500.milliseconds)
        assertEquals(Duration.ZERO, short.startAt(300.milliseconds).start)
        assertEquals(500.milliseconds, short.endAt(100.milliseconds).end)
    }

    @Test
    fun loupeCentersOnTheHandleAndStaysInsideTheClip() {
        assertEquals(8.5.seconds..11.5.seconds, loupeAround(10.seconds, length))
        assertEquals(Duration.ZERO..ClipLoupeSpan, loupeAround(1.seconds, length))
        assertEquals(length - ClipLoupeSpan..length, loupeAround(length, length))
        assertEquals(Duration.ZERO..2.seconds, loupeAround(1.seconds, 2.seconds))
    }

    @Test
    fun aLongVideoStartsWithItsFirstMinute() {
        assertEquals(ClipCut(Duration.ZERO, ClipMaxLength), ClipEdits(10.minutes).cut)
    }

    @Test
    fun aHandleDragsTheOtherOneAlongSoTheCutNeverOutgrowsAMinute() {
        val fresh = ClipEdits(10.minutes)
        val later = fresh.commit(fresh.endAt(5.minutes))
        assertEquals(ClipCut(5.minutes - ClipMaxLength, 5.minutes), later.cut)
        assertEquals(ClipCut(2.minutes, 2.minutes + ClipMaxLength), later.startAt(2.minutes))
        assertEquals(ClipCut(4.minutes + 30.seconds, 5.minutes), later.startAt(4.minutes + 30.seconds))
    }

    @Test
    fun pauseHoldsTheShownFrameInsideTheCutAndResumes() {
        val editor = ClipEditor(ClipTake("take.mp4", length))
        editor.position = 12.seconds
        editor.togglePause()
        assertEquals(12.seconds, editor.pausedAt)
        editor.edits = editor.edits.commit(editor.edits.startAt(15.seconds))
        assertEquals(15.seconds, editor.pausedAt)
        editor.togglePause()
        assertEquals(null, editor.pausedAt)
    }
}
