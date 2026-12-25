package app.fresence.card.tile

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.MediaFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class PostWithoutFileTest {
    private val clock = DemoClock()
    private val state = MutableStateFlow(sampleModel(clock.now()))
    private val agent = object : Agent by SampleAgent(clock) {
        override val model: StateFlow<AppModel> = state
    }
    private val id = MediaId(ByteArray(16) { 7 }.toByteString())
    private val clip = clipOf("ignored", clock.now() + 1.hours, clock.now()).copy(media_id = id.bytes)

    private fun TestScope.files() = MediaFiles(agent, backgroundScope).also { runCurrent() }

    private fun item(files: MediaFiles): SeriesItem {
        val post = id.bytes.hex()
        return SeriesItem.Reel(ClipPost(post, clip), files.file(post), files.unavailable(post))
    }

    @Test
    fun aPostWithoutItsFileOpensWhenItArrives() = runTest {
        val files = files()
        val waiting = item(files)
        assertTrue(waiting.notDownloaded)
        assertEquals(null, waiting.file)

        state.update { it.copy(media = it.media.copy(files = it.media.files + (id to "/data/media/${id.bytes.hex()}"))) }
        runCurrent()

        val playable = item(files)
        assertFalse(playable.notDownloaded)
        assertEquals("/data/media/${id.bytes.hex()}", playable.file)
    }

    @Test
    fun aPostTheServerNoLongerHasIsNotWaitingForItsFile() = runTest {
        val files = files()
        state.update { it.copy(media = it.media.copy(unavailable = setOf(id))) }
        runCurrent()

        val gone = item(files)
        assertTrue(gone.unavailable)
        assertFalse(gone.notDownloaded)
    }
}
