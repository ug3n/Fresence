package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.crypto.instantOf
import app.fresence.client.scenario
import app.fresence.client.store.UPLOAD_DIR
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val LIFE = 3.seconds

class LateUploadScenarioTest {
    @Test
    fun aPhotoFoundStoredAfterItsLifetimeLeavesTheOutbox() = scenario {
        val lostAnswers = MutableStateFlow(0)
        lateinit var ann: TestDevice
        ann = harness.device("Ann", wrapMediaHttp = { media ->
            media.newBuilder().addInterceptor { chain ->
                val finishing = ann.core.stores.outbox.state.value.uploads.singleOrNull()?.finishing_at
                val answer = chain.proceed(chain.request())
                if (finishing != null && ann.core.serverClock.now() < instantOf(finishing) + LIFE) {
                    answer.close()
                    lostAnswers.value++
                    throw IOException("the answer is lost")
                }
                answer
            }.build()
        })
        ann.createAccount("Ann")
        val room = ann.createRoom("Home")

        ann.post(LocalFile(photo().path), MediaKind.KIND_PHOTO, setOf(room), LIFE, notify = false)

        harness.awaitOutside("the photo gone from the outbox", 10.seconds, { ann.core.stores.outbox.state.value }) { box ->
            box.uploads.isEmpty() && box.media.isEmpty()
        }
        assertTrue(lostAnswers.value > 0, "the upload was answered in time")
    }

    @Test
    fun aLivePostIsKeptAndShownAgainAfterAStartWithTheClockAhead() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        ann.post(LocalFile(photo().path), MediaKind.KIND_PHOTO, setOf(room), 1.days, notify = false)
        ann.awaitModel { m -> m.media.items[room].orEmpty().size == 1 && m.media.uploads.isEmpty() }
        ann.stop()

        val again = harness.device("Ann", home = ann.home, clock = WallJumpClock().apply { by = 2.days })
        again.core.serverClock.heard.first { it }

        again.awaitModel { m -> m.media.items[room].orEmpty().size == 1 }
        assertEquals(1, again.core.stores.outbox.state.value.media.size)
    }

    @Test
    fun aPhotoPostedWhileTheServerRefusesTheDeviceIsSentOnceItIsAcceptedAgain() = scenario {
        val refusing = MutableStateFlow(true)
        val ann = harness.device("Ann", wrapMediaHttp = { media ->
            media.newBuilder().addInterceptor { chain ->
                val answer = chain.proceed(chain.request())
                if (refusing.value) answer.newBuilder().code(HTTP_UNAUTHORIZED).build() else answer
            }.build()
        })
        ann.createAccount("Ann")
        val room = ann.createRoom("Home")

        ann.post(LocalFile(photo().path), MediaKind.KIND_PHOTO, setOf(room), 1.days, notify = false)
        ann.log.awaitCount(1, "warn:identity_server_refused")
        refusing.value = false

        ann.awaitModel { m -> m.media.items[room].orEmpty().size == 1 && m.media.uploads.isEmpty() }
        assertEquals(emptyList(), ann.log.fields("warn:media_upload_failed"))
    }

    @Test
    fun aPhotoPostedWhileTheCoreClosesLeavesNoFile() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")
        ann.core.stores.outbox.close()

        val refused = runCatching { ann.post(LocalFile(photo().path), MediaKind.KIND_PHOTO, setOf(room), 1.days, notify = false) }

        assertIs<CancellationException>(refused.exceptionOrNull())
        assertEquals(emptyList(), File(ann.home.dir, UPLOAD_DIR).list().orEmpty().toList())
    }

    private fun photo(): File {
        val head = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
        )
        return File.createTempFile("fresence-media", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(head + ByteArray(20_000)) }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
