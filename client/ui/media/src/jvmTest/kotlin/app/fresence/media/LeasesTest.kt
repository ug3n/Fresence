package app.fresence.media

import app.fresence.uikit.ClosedAfterFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LeasesTest {
    private fun live(kind: Live) = LiveCounters.snapshot().getValue(kind)

    @Test
    fun anAcquiredLeaseIsCountedUntilItIsClosed() {
        val before = live(Live.Decoder)
        val lease = Leases.acquire(Live.Decoder, "decoder") {}
        assertEquals(before + 1, live(Live.Decoder))
        assertFalse(lease.isClosed)
        lease.close()
        assertEquals(before, live(Live.Decoder))
        assertTrue(lease.isClosed)
    }

    @Test
    fun closingALeaseTwiceReleasesItsValueOnceAndCountsOnce() {
        val before = live(Live.Decoder)
        var released = 0
        val lease = Leases.acquire(Live.Decoder, "decoder") { released++ }
        lease.close()
        lease.close()
        assertEquals(1, released)
        assertEquals(before, live(Live.Decoder))
    }

    @Test
    fun aReleaseThatThrowsStillClosesTheLease() {
        val before = live(Live.Decoder)
        val lease = Leases.acquire(Live.Decoder, "decoder") { error("release_failed") }
        assertFailsWith<IllegalStateException> { lease.close() }
        assertEquals(before, live(Live.Decoder))
        lease.close()
    }

    @Test
    fun aLeaseNobodyClosedFailsTheClosedAfterFlowCheck() {
        val flow = ClosedAfterFlow()
        val leaked = Leases.acquire(Live.Decoder, "decoder") {}
        assertFailsWith<AssertionError> { flow.assertClosed("leaked") }
        leaked.close()
        flow.assertClosed("closed")
    }

    @Test
    fun aPlayerLeaseReleasesItsEngineOnceAndRefusesALateEngine() {
        val before = live(Live.Player)
        val player = Leases.player("a.mp4")
        val first = CountingEngine()
        player.engine = first
        assertEquals(before + 1, live(Live.Player))
        player.release()
        player.release()
        assertEquals(1, first.released)
        assertEquals(before, live(Live.Player))
        val late = CountingEngine()
        player.engine = late
        assertEquals(1, late.released)
        assertEquals(null, player.engine)
    }

    @Test
    fun twoPlacesLendingOnePlayerAtOnceBuildOneEngineAndItIsReleasedWithThePlayer() = runTest {
        val player = Leases.player("a.mp4")
        val built = mutableListOf<CountingEngine>()
        val build = CompletableDeferred<Unit>()
        val prepared = async {
            player.lend {
                build.await()
                CountingEngine().also { built += it }
            }
        }
        val steered = async { player.lend { CountingEngine().also { built += it } } }
        runCurrent()
        build.complete(Unit)
        assertSame(prepared.await(), steered.await())
        assertEquals(1, built.size)
        player.release()
        assertEquals(1, built.single().released)
    }

    private class CountingEngine : ClipEngine {
        var released = 0

        override fun release() {
            released++
        }
    }
}
