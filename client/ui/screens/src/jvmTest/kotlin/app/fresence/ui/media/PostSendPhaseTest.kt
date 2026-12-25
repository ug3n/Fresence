package app.fresence.ui.media

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import fresence.media.v1.Kind
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostSendPhaseTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private class Gallery : PhotoSources {
        override val sources = listOf(PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = "/tmp/a.jpg"
    }

    private fun TestScope.post() = closing(PostState(agent, Sample.friends, clock, Gallery())).also { runCurrent() }

    @Test
    fun aPendingPhotoOpensTheSendSheetAndNothingClosesItButTheUser() = runTestOnMain {
        val state = post()
        assertEquals(SendPhase.Idle, state.ui.send)

        state.prepare(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO)
        assertIs<SendPhase.Open>(state.ui.send)

        state.closeSend()
        assertIs<SendPhase.Open>(state.ui.send)
    }

    @Test
    fun aSentPhotoLeavesTheSheetClosingWithTheChoicesItWasSentWith() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO)
        state.toggleNotify()
        state.send()
        runCurrent()

        assertNull(state.ui.pending)
        val closing = assertIs<SendPhase.Closing>(state.ui.send)
        val shown = closing.over(state.ui)
        assertEquals(LocalFile("/tmp/a.jpg"), closing.media.file)
        assertEquals(setOf(Sample.friends), shown.chosen)
        assertTrue(shown.notify)
        assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival)

        state.closeSend()
        assertEquals(SendPhase.Idle, state.ui.send)
    }

    @Test
    fun aFailedSendKeepsTheSheetOpen() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()

        assertIs<SendPhase.Open>(state.ui.send)
        assertFalse(state.ui.submitting)
    }

    @Test
    fun aDismissedPhotoKeepsItsSnapshotAndReleasesItsFileWhenTheSheetCloses() = runTestOnMain {
        val state = post()
        val released = mutableListOf<LocalFile>()
        val file = LocalFile("/tmp/a.jpg")
        backgroundScope.launch {
            state.awaitSend(file, Kind.KIND_PHOTO)
            released += file
        }
        runCurrent()
        val media = checkNotNull(state.ui.pending)

        state.dismissSend(media)
        runCurrent()

        assertNull(state.ui.pending)
        val dismissed = assertIs<SendPhase.Dismissed>(state.ui.send)
        assertEquals(media, dismissed.media)
        assertTrue(released.isEmpty())

        state.closeSend()
        runCurrent()
        assertEquals(SendPhase.Idle, state.ui.send)
        assertEquals(listOf(file), released)
    }

    @Test
    fun aNewPendingPhotoReleasesTheDismissedOneAtOnce() = runTestOnMain {
        val state = post()
        val released = mutableListOf<LocalFile>()
        val file = LocalFile("/tmp/a.jpg")
        backgroundScope.launch {
            state.awaitSend(file, Kind.KIND_PHOTO)
            released += file
        }
        runCurrent()
        state.dismissSend(checkNotNull(state.ui.pending))

        state.prepare(LocalFile("/tmp/b.jpg"), Kind.KIND_PHOTO)
        runCurrent()

        assertEquals(LocalFile("/tmp/b.jpg"), assertIs<SendPhase.Open>(state.ui.send).media.file)
        assertEquals(listOf(file), released)
    }

    @Test
    fun aSubmittingPhotoCannotBeDismissed() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO)
        state.send()
        assertTrue(state.ui.submitting)

        state.dismissSend(checkNotNull(state.ui.pending))

        assertIs<SendPhase.Submitting>(state.ui.send)
        runCurrent()
    }
}
