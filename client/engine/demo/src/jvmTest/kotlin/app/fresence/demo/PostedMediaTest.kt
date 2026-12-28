package app.fresence.demo

import app.fresence.model.LocalFile
import app.fresence.model.RoomId
import app.fresence.ui.onboarding.sample.Sample
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import okio.buffer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

class PostedMediaTest {
    @Test
    fun aPostedClipStillPlaysAfterThePickedFileIsDeleted() = runTest {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val picked = File.createTempFile("picked", ".mp4").apply { writeBytes(bytes) }
        val agent = SampleAgent(DemoClock(), readFile = { path -> File(path).takeIf { it.exists() }?.readBytes() })
        val room: RoomId = Sample.friends
        val before = agent.model.value.media.items.getValue(room).map { it.ref.id }.toSet()

        agent.post(LocalFile(picked.path), Kind.KIND_CLIP, setOf(room), 1.hours, notify = false)
        picked.delete()

        val posted = agent.model.value.media.items.getValue(room).single { it.ref.id !in before }.ref
        assertEquals(bytes.toByteString(), agent.openMedia(posted).source.buffer().readByteString())
        agent.mediaOnScreen(setOf(posted.id))
        val shown = agent.model.first { posted.id in it.media.files }.media.files.getValue(posted.id)
        assertEquals(bytes.toByteString(), File(shown).readBytes().toByteString())
    }
}
