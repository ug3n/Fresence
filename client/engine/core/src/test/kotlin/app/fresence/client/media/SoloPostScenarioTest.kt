package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.crypto.instantOf
import app.fresence.client.scenario
import app.fresence.model.AppModel
import app.fresence.model.LocalFile
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withContext
import okio.buffer
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val TTL = 1.days

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private fun jpeg(size: Int, width: Int = 640, height: Int = 480, seed: Int = 1): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
        (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    return head + Random(seed).nextBytes(size - head.size)
}

private fun file(bytes: ByteArray): LocalFile =
    LocalFile(File.createTempFile("fresence-media", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(bytes) }.path)

private fun AppModel.items(room: RoomId): List<MediaItem> = media.items[room].orEmpty()

private suspend fun TestDevice.read(item: MediaItem): ByteArray = withContext(Dispatchers.IO) { openMedia(item.ref).source.buffer().readByteArray() }

class SoloPostScenarioTest {
    @Test
    fun aPostMadeAfterAFriendJoinedReachesTheFriend() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")

        val bob = harness.person("Bob")
        bob.join(ann.invite(room, 1, TTL))
        bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
        val bytes = jpeg(40_000)
        ann.post(file(bytes), MediaKind.KIND_PHOTO, setOf(room), 1.days, notify = false)

        val own = ann.awaitModel { it.items(room).size == 1 && it.media.uploads.isEmpty() }.items(room).single()
        val seen = bob.awaitModel { m -> m.items(room).any { it.ref.id == own.ref.id } }.items(room).single()
        assertContentEquals(bytes, bob.read(seen))
    }

    @Test
    fun aPhotoWhoseLastChunkFailedLivesFromTheTryThatWentThrough() = scenario {
        val tries = MutableStateFlow(emptyList<Instant>())
        lateinit var ann: TestDevice
        ann = harness.device("Ann", wrapMediaHttp = { media ->
            media.newBuilder().addInterceptor { chain ->
                if (chain.request().method == "PATCH") {
                    val finishing = ann.core.stores.outbox.state.value.uploads.single().finishing_at
                    if (tries.updateAndGet { it + instantOf(checkNotNull(finishing)) }.size == 1) throw IOException("the line is gone")
                }
                chain.proceed(chain.request())
            }.build()
        })
        ann.createAccount("Ann")
        val room = ann.createRoom("Home")

        ann.post(file(jpeg(40_000)), MediaKind.KIND_PHOTO, setOf(room), 1.days, notify = false)

        val own = ann.awaitModel { it.items(room).size == 1 }.items(room).single()
        val (lost, stored) = tries.value
        assertTrue(stored > lost, "the second try kept the time of the first")
        assertEquals(stored, own.postedAt)
        assertEquals(stored + 1.days, own.expiresAt)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
