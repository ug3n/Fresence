package app.fresence.client

import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.MAX_PHOTO_SOURCE_BYTES
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.store.Stores
import app.fresence.model.AVATAR_MAX_BYTES
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import app.fresence.model.SessionState
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.local.v1.Config
import fresence.local.v1.RememberedJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import org.junit.ClassRule
import org.junit.runner.RunWith
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val key = aesKey()

private fun TestScope.build(dir: File, photos: PhotoEncoder? = null, updater: Updater? = null): Triple<CoreEnv, Stores, Core> {
    val env = testEnv()
    val stores = Stores.open(env, dir) { key }
    val device = DeviceInfo(DeviceName("test"), DeviceKind.DEVICE_KIND_DESKTOP)
    val platform = CorePlatform("desktop-linux", "0.0.0", updater = updater, device = device, origin = "http://127.0.0.1:1", mediaDir = File(dir, "media"))
    return Triple(env, stores, Core(env, stores, platform, photos = photos))
}

@RunWith(SeededRunner::class)
class CoreTest {
    private fun photo(dir: File): File = File(dir, "source.jpg").also { file ->
        val image = BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) image.setRGB(x, y, ((x % 256) shl 16) or ((y % 256) shl 8) or 120)
        }
        check(ImageIO.write(image, "jpeg", file))
    }

    @Test
    fun aCoreThatFailsToBuildClosesTheStoresItOpened() = runTest {
        val dir = tempDir()
        var opened: Stores? = null

        assertFailsWith<IllegalStateException> {
            CoreGraph().core(testEnv(), dir, emptyList(), File(dir, "media"), key = { key }, platform = {
                opened = it
                error("broken build")
            })
        }

        assertFailsWith<CancellationException> { checkNotNull(opened).config.edit { it } }
    }

    @Test
    fun leavingTheUpdatesScreenDoesNotStopTheDownload() = runTest {
        val release = CompletableDeferred<String>()
        var installed: String? = null
        val updater = object : Updater {
            override val download = MutableStateFlow<UpdateDownload?>(null)

            override suspend fun update(): String = release.await().also { installed = it }
        }
        val (_, _, core) = build(tempDir(), updater = updater)
        val screen = launch { checkNotNull(core.updater).update() }
        runCurrent()

        screen.cancel()
        release.complete("1.0.0")
        runCurrent()

        assertEquals("1.0.0", installed)
        core.close()
    }

    @Test
    fun pressingUpdateAgainAfterComingBackInstallsOnce() = runTest {
        val release = CompletableDeferred<String>()
        var runs = 0
        val updater = object : Updater {
            override val download = MutableStateFlow<UpdateDownload?>(null)

            override suspend fun update(): String {
                runs++
                return release.await()
            }
        }
        val (_, _, core) = build(tempDir(), updater = updater)
        val shown = checkNotNull(core.updater)
        val first = launch { shown.update() }
        runCurrent()
        first.cancel()

        val second = async { shown.update() }
        runCurrent()
        assertTrue(shown.running)
        release.complete("1.0.0")

        assertEquals("1.0.0", second.await())
        assertEquals(1, runs)
        assertFalse(shown.running)
        core.close()
    }

    @Test
    fun aSettingWrittenLateByAClosedCoreDoesNotReachTheConfigOfTheNextOne() = runTest {
        val dir = tempDir()
        val (_, _, core) = build(dir)
        core.editConfig { it.copy(first_room = "old") }
        core.close()
        val next = Stores.open(testEnv(), dir) { key }
        next.config.edit { it.copy(first_room = "new") }

        assertFailsWith<CancellationException> { core.editConfig { it.copy(detect_dnd = true) } }

        assertEquals(next.config.state.value, Stores.open(testEnv(), dir) { key }.config.state.value)
    }

    @Test
    fun aWriteLeftFromAClosedCoreDoesNotBringTheErasedAccountBack() = runTest {
        val dir = tempDir()
        val (_, stores, core) = build(dir)
        core.close()
        Stores.eraseAccount(dir)
        val late = listOf<suspend () -> Unit>(
            { stores.outbox.edit { it.copy(joins = listOf(RememberedJoin(link = "old"))) } },
            { stores.keys.edit { it.copy(server = "https://old.test") } },
            { stores.pushed.edit { mapOf("old" to Element(id = "old")) } },
            { stores.sync.flush() },
            { stores.server.save(byteArrayOf(1)) },
        )

        val refused = late.map { write -> runCatching { write() }.exceptionOrNull() is CancellationException }

        assertFalse(Stores.holdsSealedState(dir))
        assertEquals(late.map { true }, refused)
    }

    @Test
    fun `an undecodable avatar is refused`() = runTest {
        val dir = tempDir()
        val (_, _, core) = build(dir, photos = { _, _, _, _, _ -> null })
        val path = File(dir, "broken.jpg").apply { writeText("not a picture") }.path

        assertEquals(ClientError.Failed("photo_unreadable"), assertFailsWith<ClientError.Failed> { core.avatar(path, CropRect(0, 0, 100)) })
        assertEquals(ClientError.Failed("photo_unreadable"), assertFailsWith<ClientError.Failed> { core.avatarPreview(path) })
        assertEquals(
            ClientError.Failed("photo_unreadable"),
            assertFailsWith<ClientError.Failed> { core.avatar(File(dir, "missing.jpg").path, CropRect(0, 0, 100)) },
        )
    }

    @Test
    fun `an avatar which cannot fit even the smallest size is refused`() = runTest {
        val dir = tempDir()
        val sides = mutableListOf<Int>()
        val (_, _, core) = build(dir, photos = { _, side, _, _, _ ->
            sides += side
            ByteArray(AVATAR_MAX_BYTES + 1)
        })

        assertEquals(ClientError.Limit("avatar_too_large", null), assertFailsWith<ClientError.Limit> { core.avatar(photo(dir).path, CropRect(0, 0, 600)) })

        assertEquals(listOf(256, 256, 256, 256, 256, 192, 128, 96, 64), sides)
    }

    @Test
    fun `a detailed photo too big at 256 pixels is saved at a smaller size instead of refused`() = runTest {
        val dir = tempDir()
        val sides = mutableListOf<Int>()
        val (_, _, core) = build(dir, photos = { _, side, _, _, _ ->
            sides += side
            ByteArray(if (side > 128) AVATAR_MAX_BYTES + 1 else AVATAR_MAX_BYTES)
        })

        val avatar = core.avatar(photo(dir).path, CropRect(0, 0, 600))

        assertTrue(avatar.size <= AVATAR_MAX_BYTES)
        assertEquals(128, sides.last())
    }

    @Test
    fun `a normal photo uses the first encoding which fits and the chosen crop`() = runTest {
        val dir = tempDir()
        val source = photo(dir)
        val original = source.readBytes()
        val encoded = assertNotNull(javaClass.getResource("/photos/avatar.webp")).readBytes()
        val crop = CropRect(30, 20, 500)
        val qualities = mutableListOf<Int>()
        val (_, _, core) = build(dir, photos = { bytes, maxSide, quality, rect, format ->
            assertEquals(PhotoEncoding.WEBP, format)
            assertContentEquals(original, bytes)
            assertEquals(256, maxSide)
            assertEquals(crop, rect)
            qualities += quality
            if (quality == 80) ByteArray(AVATAR_MAX_BYTES + 1) else encoded
        })

        val avatar = core.avatar(source.path, crop)

        assertContentEquals(encoded, avatar)
        assertTrue(avatar.size <= AVATAR_MAX_BYTES)
        assertEquals(listOf(80, 70), qualities)
    }

    @Test
    fun `the preview is upright without a crop at 1024 pixels and quality 90`() = runTest {
        val dir = tempDir()
        val source = photo(dir)
        val original = source.readBytes()
        val encoded = byteArrayOf(1, 2, 3)
        val (_, _, core) = build(dir, photos = { bytes, maxSide, quality, crop, format ->
            assertEquals(PhotoEncoding.WEBP, format)
            assertContentEquals(original, bytes)
            assertEquals(1024, maxSide)
            assertEquals(90, quality)
            assertNull(crop)
            encoded
        })

        assertContentEquals(encoded, core.avatarPreview(source.path))
    }

    @Test
    fun `an oversized source is refused before decoding`() = runTest {
        val dir = tempDir()
        val source = File(dir, "huge.jpg")
        RandomAccessFile(source, "rw").use { it.setLength(MAX_PHOTO_SOURCE_BYTES.toLong() + 1) }
        val (_, _, core) = build(dir, photos = { _, _, _, _, _ -> error("must not decode an oversized source") })

        assertEquals(ClientError.Limit("avatar_too_large", null), assertFailsWith<ClientError.Limit> { core.avatar(source.path, CropRect(0, 0, 100)) })
    }

    @Test
    fun `a fresh core has no account and the local config`() = runTest {
        val (_, _, core) = build(tempDir())

        assertEquals(AppModel.initial(Config()).copy(server = "http://127.0.0.1:1"), core.model.value)
        assertEquals(SessionState.NoAccount, core.model.value.session)
        assertNull(core.updater)
    }

    @Test
    fun `editConfig reaches the model and survives a restart`() = runTest {
        val dir = tempDir()
        val (_, _, core) = build(dir)

        core.editConfig { it.copy(detect_dnd = true) }
        runCurrent()

        assertEquals(true, core.model.value.config.detect_dnd)
        assertEquals(true, build(dir).third.model.value.config.detect_dnd)
    }

    @Test
    fun `close flushes the sync cache once and stops the scope`() = runTest {
        val dir = tempDir()
        val (env, stores, core) = build(dir)
        stores.sync.update { it.copy(synced_at = wireOf(TestEpoch)) }

        core.close()
        core.close()

        assertFalse(env.scope.isActive)
        assertEquals(wireOf(TestEpoch), build(dir).second.sync.state.value.synced_at)
    }

    @Test
    fun `close leaves no model collector that could read the closed mls store`() = runTest {
        val (env, _, core) = build(tempDir())
        runCurrent()

        core.close()

        assertTrue(env.scope.coroutineContext.job.children.all { it.isCompleted })
    }

    @Test
    fun `close called from inside the core scope does not wait for itself`() = runTest {
        val (env, stores, core) = build(tempDir())
        runCurrent()

        val closing = env.scope.launch { core.close() }
        runCurrent()

        assertTrue(closing.isCompleted, "close() from a core coroutine hangs on its own join")
        assertFalse(env.scope.isActive)
        assertFailsWith<IllegalStateException>("the mls store stays open") { stores.mls.putRow("cursor", ByteString.EMPTY, ByteString.EMPTY) }
    }

    @Test
    fun `a core which was never started closes with a stored account and without one`() = scenario {
        val fresh = harness.device("Cara", start = false)
        assertEquals(SessionState.NoAccount, fresh.model.value.session)
        fresh.stop()

        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        ann.awaitModel { it.me != null && it.pending.isEmpty() }
        ann.stop()

        val back = harness.device("Ann", start = false, home = ann.home)
        assertNotNull(back.model.value.me)
        back.awaitModel { it.me?.content?.main_card?.name == "Ann" }
        back.stop()

        assertEquals(emptyList(), fresh.log.problems() + back.log.problems())
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness()
    }
}
