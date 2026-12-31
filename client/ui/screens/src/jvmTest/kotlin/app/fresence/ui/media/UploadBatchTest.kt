package app.fresence.ui.media

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaPosting
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.media.v1.Kind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class UploadBatchTest {
    private val demo = SampleAgent(DemoClock())
    private val model = MutableStateFlow(demo.model.value.let { it.copy(media = it.media.copy(uploads = emptyList())) })
    private val agent = object : MediaPosting by demo {
        override val model = this@UploadBatchTest.model
    }
    private val lines = mutableListOf<Pair<Any?, Float>>()

    private fun TestScope.outbox() = closing(OutboxState(agent)).also { runCurrent() }

    private fun TestScope.seen(outbox: OutboxState) {
        runCurrent()
        if (outbox.ui.underWay || outbox.ui.sendingProgress > 0f) lines += outbox.ui.ringSend to outbox.ui.sendingProgress
    }

    private fun uploads(change: (List<UploadView>) -> List<UploadView>) {
        model.value = model.value.let { it.copy(media = it.media.copy(uploads = change(it.media.uploads))) }
    }

    private fun take(id: String) = uploads {
        it + UploadView(UploadId(id), Kind.KIND_PHOTO, emptySet(), UploadStatus.Queued)
    }

    private fun send(id: String, sent: Long) = uploads { views ->
        views.map { if (it.id.value == id) it.copy(status = UploadStatus.Uploading(sent, 100)) else it }
    }

    private fun cancel(id: String) = uploads { views -> views.filterNot { it.id.value == id } }

    private fun fail(id: String) = uploads { views ->
        views.map { if (it.id.value == id) it.copy(status = UploadStatus.Failed(ClientError.Failed("refused"))) else it }
    }

    private fun arrive(id: String) {
        model.value = model.value.let { it.copy(media = it.media.copy(postIds = it.media.postIds + (UploadId(id) to MediaId(id.encodeUtf8())))) }
        cancel(id)
    }

    private fun flying(id: String): PostUiState {
        val sent = MediaEvent.Sent(PendingMedia(LocalFile(id), Kind.KIND_PHOTO), emptyList(), UploadId(id))
        return PostUiState(flow = PostFlow(PostPhase.Closed(ArrivalPhase.Flying(sent, ArrivalStage.LANDED))))
    }

    private fun assertOneLineThatNeverFalls() {
        assertEquals(1, lines.map { it.first }.distinct().size, "the ring restarted: $lines")
        assertTrue(lines.zipWithNext().all { (a, b) -> b.second >= a.second }, "the ring fell: ${lines.map { it.second }}")
    }

    @Test
    fun theRingDoesNotRestartForEveryPhotoOfTenTakenInARow() = runTestOnMain {
        val outbox = outbox()
        repeat(10) { n ->
            take("p$n")
            seen(outbox)
            send("p$n", 3)
            seen(outbox)
            advanceTimeBy(100)
            if (n > 0) arrive("p${n - 1}")
            seen(outbox)
        }
        arrive("p9")
        seen(outbox)

        assertOneLineThatNeverFalls()
        assertEquals(0.95f, lines.last().second, 0.001f)
    }

    @Test
    fun theRingDoesNotGoBackWhenAPhotoJoins() = runTestOnMain {
        val outbox = outbox()
        take("a")
        send("a", 80)
        seen(outbox)
        take("b")
        seen(outbox)
        send("b", 100)
        seen(outbox)

        assertOneLineThatNeverFalls()
    }

    @Test
    fun theRingDoesNotGoOutBetweenTwoUploads() = runTestOnMain {
        val outbox = outbox()
        take("a")
        seen(outbox)
        arrive("a")
        seen(outbox)
        advanceTimeBy(400)
        runCurrent()
        assertTrue(outbox.ui.ringUp, "the ring went out before the next upload")
        take("b")
        seen(outbox)

        assertOneLineThatNeverFalls()
    }

    @Test
    fun theRingEndsOnceAtFull() = runTestOnMain {
        val outbox = outbox()
        take("a")
        send("a", 30)
        seen(outbox)
        arrive("a")
        seen(outbox)
        assertEquals(0.95f, outbox.ui.sendingProgress, 0.001f)
        advanceTimeBy(700)
        runCurrent()
        assertTrue(outbox.ui.ringUp)
        assertEquals(1f, outbox.ui.sendingProgress)
        assertFalse(outbox.ui.ringChecked, "the check came before the ring closed")
        advanceTimeBy(1_100)
        runCurrent()
        assertTrue(outbox.ui.ringChecked)
        advanceTimeBy(800)
        runCurrent()
        assertFalse(outbox.ui.ringUp)
    }

    @Test
    fun aShotTakenAfterTheRingClosedDoesNotShowFull() = runTestOnMain {
        val outbox = outbox()
        take("a")
        seen(outbox)
        arrive("a")
        seen(outbox)
        advanceTimeBy(700)
        take("b")
        runCurrent()

        assertEquals(0f, outbox.ui.sendingProgress)
        assertEquals(1, outbox.ui.ringParts)
    }

    @Test
    fun theCheckIsNotHiddenByAPictureStillInFlight() = runTestOnMain {
        val outbox = outbox()
        take("a")
        seen(outbox)
        arrive("a")
        seen(outbox)
        advanceTimeBy(1_800)
        runCurrent()

        val landing = outbox.ui.landingOn(flying("a"), null)

        assertTrue(outbox.ui.fabUpload(arriving = true).checked)
    }

    @Test
    fun aPictureInFlightDoesNotRingFullOverAFailedUpload() = runTestOnMain {
        val outbox = outbox()
        take("a")
        take("b")
        seen(outbox)
        fail("a")
        arrive("b")
        seen(outbox)

        repeat(30) {
            assertFalse(outbox.ui.landingOn(flying("b"), null).ringsIt, "a full ring over a failed upload after ${it * 100} ms")
            advanceTimeBy(100)
            runCurrent()
        }
    }

    @Test
    fun theRingOfACancelledUploadDoesNotFill() = runTestOnMain {
        val outbox = outbox()
        take("a")
        send("a", 30)
        seen(outbox)
        cancel("a")
        seen(outbox)

        assertFalse(outbox.ui.ringUp)
        assertTrue(lines.all { it.second < 0.5f }, "$lines")
    }

    @Test
    fun aFailedUploadDoesNotEndTheRingInACheck() = runTestOnMain {
        val outbox = outbox()
        take("a")
        take("b")
        seen(outbox)
        fail("a")
        seen(outbox)
        arrive("b")
        seen(outbox)
        var checked = false
        var most = 0f
        repeat(40) {
            advanceTimeBy(100)
            runCurrent()
            checked = checked || outbox.ui.ringChecked
            most = maxOf(most, outbox.ui.sendingProgress)
        }

        assertFalse(checked, "a check over a failed upload")
        assertTrue(most < 1f, "the ring filled over a failed upload")
        assertFalse(outbox.ui.ringUp)
    }

    @Test
    fun theRingDoesNotCheckWhileARetriedUploadIsStillSent() = runTestOnMain {
        val outbox = outbox()
        take("a")
        take("b")
        seen(outbox)
        fail("a")
        seen(outbox)
        send("a", 10)
        seen(outbox)
        arrive("b")
        seen(outbox)
        advanceTimeBy(1_800)
        runCurrent()
        assertFalse(outbox.ui.ringChecked, "checked with the retry still going")
        arrive("a")
        seen(outbox)
        advanceTimeBy(1_800)
        runCurrent()

        assertTrue(outbox.ui.ringChecked)
    }

    @Test
    fun theRingIsNotShownOffline() = runTestOnMain {
        val outbox = outbox()
        take("a")
        runCurrent()
        model.value = model.value.copy(session = SessionState.Offline(Instant.fromEpochSeconds(0)))
        runCurrent()

        assertFalse(outbox.ui.ringUp)
        assertTrue(outbox.ui.held)
    }

    @Test
    fun aClipThatFailsToBeMadeIsNotCountedAsSent() {
        val clip = Any()
        val making = null.next(emptyList(), listOf(ClipSending(clip)), emptySet())
        val over = making.next(emptyList(), listOf(ClipSending(clip, failed = true)), emptySet()).next(emptyList(), emptyList(), emptySet())

        assertEquals(listOf(UploadOutcome.FAILED), over?.items?.map { it.outcome })
    }

    @Test
    fun aClipAndItsRowDoNotCountTwice() {
        val clip = Any()
        val row = OutboxRow(UploadId("c"), Kind.KIND_CLIP, emptyList(), OutboxPhase.Sending(0f))
        val listed = null.next(listOf(row), listOf(ClipSending(clip, made = 1f)), emptySet())
        val named = listed.next(listOf(row), listOf(ClipSending(clip, made = 1f, upload = row.id)), emptySet())

        assertEquals(1, named?.items?.size)
    }
}
