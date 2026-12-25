package app.fresence.ui.platform

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class FakeClipSessionTest {
    private var now = Duration.ZERO
    private val session = FakeClipSession { now }

    private suspend fun record(length: Duration) {
        session.start()
        now += length
    }

    @Test
    fun theTakeGrowsOnlyWhileRecording() = runBlocking {
        record(2.seconds)
        assertEquals(ClipCapture.Recording(2.seconds), session.capture)
        session.pause()
        assertEquals(ClipCapture.Idle, session.capture)
        now += 5.seconds
        record(1.seconds)
        assertEquals(ClipCapture.Recording(3.seconds), session.capture)
        assertEquals(3.seconds, (session.pause() as ClipResult.Done).value.length)
    }

    @Test
    fun nothingRecordedIsEmptyAndAFailureKeepsTheTake() = runBlocking {
        assertEquals(ClipResult.Empty, session.pause())
        assertEquals(ClipResult.Empty, session.finish(null))

        record(2.seconds)
        session.failingPauses = 1
        session.failingFinishes = 1
        assertEquals(ClipResult.Failed, session.pause())
        assertEquals(ClipResult.Failed, session.finish(null))
        assertEquals(ClipResult.Done("clip-sent.mp4"), session.finish(null))
        assertEquals(2.seconds, session.finishedLength)
        session.delivered()
        assertEquals(ClipResult.Empty, session.pause())
    }

    @Test
    fun aFailedStartRecordsNothing() = runBlocking {
        session.starts = false
        assertEquals(ClipOutcome.FAILED, session.start())
        assertEquals(ClipCapture.Idle, session.capture)
        session.opens = false
        assertEquals(ClipOutcome.FAILED, session.use(ClipCamera.BACK))
    }
}
