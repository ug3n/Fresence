package app.fresence.card.tile

import androidx.compose.runtime.snapshots.Snapshot
import app.fresence.card.motion.DrawStartedPlayback
import app.fresence.card.motion.Playback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DrawStartedPlaybackTest {
    private class FakePlayback : Playback {
        val calls = mutableListOf<String>()
        override var isRunning = false

        override fun start() {
            calls += "start"
            isRunning = true
        }

        override fun stop() {
            calls += "stop"
            isRunning = false
        }
    }

    private val fake = FakePlayback()
    private val playback = DrawStartedPlayback(fake)

    @Test
    fun acquiringDoesNotStartOutsideDraw() {
        playback.runners.acquire()
        assertEquals(emptyList(), fake.calls)
    }

    @Test
    fun startsInsideTheNextDraw() {
        playback.runners.acquire()
        playback.beforeDraw()
        assertEquals(listOf("start"), fake.calls)
    }

    @Test
    fun drawingAgainDoesNotRestartARunningAnimation() {
        playback.runners.acquire()
        playback.beforeDraw()
        playback.beforeDraw()
        assertEquals(listOf("start"), fake.calls)
    }

    @Test
    fun stopsAtOnceWithoutWaitingForDraw() {
        playback.runners.acquire()
        playback.beforeDraw()
        playback.runners.release()
        assertEquals(listOf("start", "stop"), fake.calls)
    }

    @Test
    fun drawAfterTheLastUserLeftDoesNotStart() {
        playback.runners.acquire()
        playback.runners.release()
        playback.beforeDraw()
        assertEquals(listOf("stop"), fake.calls)
    }

    @Test
    fun drawReadsSnapshotStateSoThePainterRedrawsWhenItFlips() {
        var reads = 0
        val snapshot = Snapshot.takeSnapshot(readObserver = { reads++ })
        snapshot.enter { playback.beforeDraw() }
        snapshot.dispose()
        assertTrue(reads > 0)
    }
}
