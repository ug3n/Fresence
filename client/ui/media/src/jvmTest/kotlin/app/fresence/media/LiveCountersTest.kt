package app.fresence.media

import app.fresence.uikit.ClosedAfterFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LiveCountersTest {
    @Test
    fun aClipPlayerIsLiveFromItsCreationUntilItsFirstRelease() {
        val before = LiveCounters.snapshot().getValue(Live.Player)
        val player = Leases.player("a.mp4")
        assertEquals(before + 1, LiveCounters.snapshot().getValue(Live.Player))
        player.release()
        player.release()
        assertEquals(before, LiveCounters.snapshot().getValue(Live.Player))
    }

    @Test
    fun aFlowThatLeavesAPlayerOpenFailsTheClosedAfterFlowCheck() {
        val flow = ClosedAfterFlow()
        val leaked = Leases.player("a.mp4")
        assertFailsWith<AssertionError> { flow.assertClosed("test") }
        leaked.release()
        flow.assertClosed("test")
    }

    @Test
    fun aPlayerTheFlowLeavesOpenOnPurposeIsAllowed() {
        val flow = ClosedAfterFlow(mapOf(Live.Player to 1))
        val kept = Leases.player("a.mp4")
        flow.assertClosed("test")
        kept.release()
    }
}
