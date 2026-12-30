package app.fresence.desktop

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.fresence.client.CoreGraph
import app.fresence.client.RecordingLog
import app.fresence.client.refresh.RefreshHost
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.desktop.keyring.FileKeyring
import app.fresence.desktop.keyring.KeyringKind
import app.fresence.desktop.keyring.KeyringLock
import app.fresence.desktop.keyring.StateKeyring
import app.fresence.desktop.keyring.newStateKey
import app.fresence.desktop.start.StartStage
import app.fresence.desktop.start.startStages
import app.fresence.model.AVATAR_MAX_BYTES
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.SessionState
import app.fresence.ui.app.AppStage
import app.fresence.ui.platform.KeyringNotice
import fresence.local.v1.Config
import fresence.local.v1.RemovalReason
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class DesktopCoreTest {
    private val scope = CheckedScope()
    private val dir = tempDir("fresence-core")
    private val stateDir = dir.resolve("state")
    private val cores = mutableListOf<DesktopCore>()

    @AfterTest
    fun stop() {
        cores.forEach(DesktopCore::close)
        scope.finish()
    }

    private fun desktopCore(
        log: RecordingLog = RecordingLog("desktop"),
        keyring: (Path) -> StateKeyring = { FileKeyring(it) },
        awaySignal: Flow<Boolean> = emptyFlow(),
    ) = testDesktopCore(dir, scope, log, openKeyring = keyring, awaySignal = awaySignal).also { cores += it }

    @Test
    fun closeReturnsOnlyAfterTheHostWorkItCancelledHasEnded() {
        val collecting = CountDownLatch(1)
        val cleaning = CountDownLatch(1)
        val release = CountDownLatch(1)
        val ended = AtomicBoolean()
        val away = flow<Boolean> {
            collecting.countDown()
            try {
                awaitCancellation()
            } finally {
                cleaning.countDown()
                release.await(20, TimeUnit.SECONDS)
                ended.set(true)
            }
        }
        val desktop = desktopCore(awaySignal = away)
        assertTrue(collecting.await(20, TimeUnit.SECONDS), "the host never began collecting the away signal")
        val endedWhenCloseReturned = CompletableFuture<Boolean>()
        val closing = thread(name = "desktop-core-close") {
            desktop.close()
            endedWhenCloseReturned.complete(ended.get())
        }

        assertTrue(cleaning.await(20, TimeUnit.SECONDS), "close never cancelled the host work")
        assertFalse(endedWhenCloseReturned.isDone, "close returned while the cancelled host work was still running")
        release.countDown()

        assertTrue(endedWhenCloseReturned.get(20, TimeUnit.SECONDS), "close returned before the cancelled host work ended")
        closing.join()
    }

    @Test
    fun aFreshInstallStartsOnHomeWithoutAnAccount(): Unit = runBlocking {
        val desktop = desktopCore()

        desktop.start()
        val client = desktop.awaitClient()

        assertEquals(SessionState.NoAccount, client.core.model.value.session)
        assertEquals(AppStage.Home(""), client.state.ui)
        assertTrue(stateDir.resolve("state.key").exists())
    }

    @Test
    fun startingOverDropsTheAccountFilesAndKeepsTheConfig(): Unit = runBlocking {
        val log = RecordingLog("desktop")
        val desktop = desktopCore(log)
        desktop.start()
        val first = desktop.awaitClient()
        val config = Files.write(stateDir.resolve("config.pb"), ByteArray(0))
        val keys = Files.write(stateDir.resolve("keys.pb"), STALE)
        val sync = Files.write(stateDir.resolve("sync.pb"), STALE)

        desktop.startOver(first.id)

        val second = desktop.awaitClient()
        assertNotSame(first, second)
        assertSame(first.state.linkCarry, second.state.linkCarry, "a code scanned before the account was left is lost")
        assertEquals(SessionState.NoAccount, second.core.model.value.session)
        assertEquals(0, log.count("state_decrypt_failed"), "the next account opened the files of the dropped one")
        assertFalse(keys.holds(STALE))
        assertFalse(sync.holds(STALE))
        assertTrue(config.exists())
    }

    @Test
    fun removingTheAccountTakesTheRequestPicturesWithIt(): Unit = runBlocking {
        val desktop = desktopCore()
        desktop.start()
        val first = desktop.awaitClient()
        val picture = requestPicture()

        desktop.startOver(first.id)

        assertFalse(picture.exists(), "the pictures of the dropped account stayed on disk")
    }

    @Test
    fun aRemovalFinishedAfterARestartTakesTheRequestPicturesWithIt(): Unit = runBlocking {
        val picture = requestPicture()
        val removed = Config(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED)
        Files.write(stateDir.resolve("config.pb"), Config.ADAPTER.encode(removed))
        val desktop = desktopCore()

        desktop.start()
        desktop.awaitClient()

        assertFalse(picture.exists(), "the removal finished at start left the pictures on disk")
    }

    private fun requestPicture(): Path = Files.write(stateDir.resolve("request-pictures/t1").createDirectories().resolve("0.webp"), STALE)

    @Test
    fun aRepeatedStartOverFromTheDroppedAccountIsIgnored(): Unit = runBlocking {
        val desktop = desktopCore()
        desktop.start()
        val first = desktop.awaitClient()
        desktop.startOver(first.id)
        val second = desktop.awaitClient()

        desktop.startOver(first.id)

        assertSame(second, desktop.awaitClient())
    }

    @Test
    fun presenceFollowsTheUserLeavingAndComingBack(): Unit = runBlocking {
        val log = RecordingLog("desktop")
        val away = MutableStateFlow(false)
        val seen = Channel<Boolean>(Channel.UNLIMITED)
        val following = scope.launch { away.followPresence(log) { seen.trySend(it) } }

        assertTrue(withTimeout(20.seconds) { seen.receive() }, "a user at the desk is present from the start")
        away.value = true
        assertFalse(withTimeout(20.seconds) { seen.receive() })
        away.value = false
        assertTrue(withTimeout(20.seconds) { seen.receive() })

        assertEquals(3, log.count("desktop_away_changed"))
        following.cancel()
    }

    @Test
    fun refreshHostIsForegroundWhileTheWindowIsShownAndTrayWhileHidden(): Unit = runBlocking {
        val shown = MutableStateFlow(false)
        val seen = Channel<RefreshHost>(Channel.UNLIMITED)
        val following = scope.launch { shown.followRefreshHost { seen.trySend(it) } }

        assertEquals(RefreshHost.Tray, withTimeout(20.seconds) { seen.receive() }, "the app starts in the tray")
        shown.value = true
        assertEquals(RefreshHost.Foreground, withTimeout(20.seconds) { seen.receive() })
        shown.value = false
        assertEquals(RefreshHost.Tray, withTimeout(20.seconds) { seen.receive() })
        following.cancel()
    }

    @Test
    fun aKeyringThatFailsAtFirstIsRetriedAndReportedOnce(): Unit = runBlocking {
        val log = RecordingLog("desktop")
        val stored = FileKeyring(stateDir.resolve("state.key"))
        var failures = 3
        val flaky = object : StateKeyring by stored {
            override fun get(): ByteArray? = if (failures-- > 0) throw IOException("keyring unavailable") else stored.get()
        }
        val desktop = desktopCore(log, keyring = { flaky })

        desktop.start()
        desktop.awaitClient()

        assertEquals(1, log.count("core_state_key_failed"))
        assertEquals(1, log.count("core_state_key_recovered"))
    }

    @Test
    fun aLockedKeyringHoldsTheClientUntilItIsUnlocked(): Unit = runBlocking {
        val unlock = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val keyring = FakeKeyring(newStateKey(), unlock, asked)
        val opens = AtomicInteger()
        val desktop = desktopCore(keyring = {
            if (opens.incrementAndGet() <= 2) throw IOException("no Secret Service on the session bus")
            keyring
        })

        desktop.start()
        assertTrue(asked.await(20, TimeUnit.SECONDS), "the keyring was never asked for the key")

        assertNull(desktop.client.value)
        assertEquals(3, opens.get())

        unlock.countDown()
        assertNotNull(desktop.awaitClient())
    }

    @Test
    fun stoppingWhileTheKeyringIsLockedPublishesNothing(): Unit = runBlocking {
        val unlock = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val desktop = desktopCore(keyring = { FakeKeyring(newStateKey(), unlock, asked) })
        desktop.start()
        assertTrue(asked.await(20, TimeUnit.SECONDS), "the keyring was never asked for the key")

        desktop.close()
        unlock.countDown()

        assertNull(desktop.client.value)
    }

    @Test
    fun aMissingKeyringProviderIsShownUntilTheKeyIsRead(): Unit = runBlocking {
        val keyring = FakeKeyring(null)
        val missingProvider = AtomicInteger(3)
        val desktop = desktopCore(keyring = {
            if (missingProvider.getAndDecrement() > 0) throw IOException("no Secret Service on the session bus")
            keyring
        })

        desktop.start()

        withTimeout(20.seconds) { desktop.keyringNotice.first { it == KeyringNotice.Unavailable } }
        desktop.awaitClient()
        withTimeout(20.seconds) { desktop.keyringNotice.first { it == null } }
    }

    @Test
    fun aDismissedUnlockPromptOffersToAskAgain(): Unit = runBlocking {
        val keyring = FakeKeyring(newStateKey())
        val desktop = desktopCore(keyring = { keyring })
        desktop.start()
        desktop.awaitClient()

        keyring.locked.value = KeyringLock.DISMISSED
        val notice = withTimeout(20.seconds) { desktop.keyringNotice.filterIsInstance<KeyringNotice.Locked>().first() }
        assertFalse(notice.prompting)
        notice.unlock()
        assertEquals(1, keyring.unlockRequests.get())

        keyring.locked.value = KeyringLock.OPEN
        withTimeout(20.seconds) { desktop.keyringNotice.first { it == null } }
    }

    @Test
    fun aStartOverTheDataOfANewerReleaseSaysSoWithoutAskingTheKeyring(): Unit = runBlocking {
        val state = dir.resolve("state").createDirectories()
        BundledSQLiteDriver().open(state.resolve("mls.db").toString()).use { it.execSQL("PRAGMA user_version = 99") }
        val asked = AtomicInteger()
        val desktop = desktopCore(keyring = {
            asked.incrementAndGet()
            FileKeyring(it)
        })

        desktop.start()

        withTimeout(20.seconds) { desktop.newerData.first { it } }
        assertNull(desktop.client.value)
        assertEquals(0, asked.get())
        assertEquals(listOf("mls.db"), state.listDirectoryEntries().map { it.name })
    }

    @Test
    fun aCoreThatFailsToBuildLeavesTheWaitingScreenAndOpensOnRetry(): Unit = runBlocking {
        val broken = AtomicBoolean(true)
        val graph = CoreGraph(wrapRoomService = { if (broken.get()) error("broken build") else it })
        val desktop = testDesktopCore(dir, scope, graph = graph).also { cores += it }

        desktop.start()

        val stage = withTimeout(20.seconds) { desktop.startStages().first { it != StartStage.Quiet && it !is StartStage.Waiting } }
        assertEquals(StartStage.Failed, stage)
        assertNull(desktop.client.value)
        broken.set(false)
        desktop.retryStart()
        desktop.awaitClient()
    }

    @Test
    fun aRebuildThatFailsOnStartingOverShowsTheFailureAndOpensOnRetry(): Unit = runBlocking {
        val broken = AtomicBoolean(false)
        val graph = CoreGraph(wrapRoomService = { if (broken.get()) error("broken build") else it })
        val desktop = testDesktopCore(dir, scope, graph = graph).also { cores += it }
        desktop.start()
        val first = desktop.awaitClient()

        broken.set(true)
        desktop.startOver(first.id)

        val stage = withTimeout(20.seconds) { desktop.startStages().first { it != StartStage.Quiet && it !is StartStage.Waiting } }
        assertEquals(StartStage.Failed, stage)
        assertNull(desktop.client.value)
        broken.set(false)
        desktop.retryStart()
        desktop.awaitClient()
    }

    @Test
    fun installedAppsAreEmptyWithoutAHelper(): Unit = runBlocking {
        val desktop = desktopCore()

        desktop.start()
        desktop.awaitClient()

        assertEquals(emptyList(), withTimeout(1.seconds) { desktop.installedApps() })
    }

    @Test
    fun photosBecomeWebpsNoLargerThanTheLimit() {
        val jpeg = picture(400, 200, EncodedImageFormat.JPEG)

        val webp = assertNotNull(SkiaPhotoEncoder.encode(jpeg, maxSide = 100, quality = 80, format = PhotoEncoding.WEBP))

        Image.makeFromEncoded(webp).use { assertEquals(100 to 50, it.width to it.height) }
        assertEquals("RIFF" to "WEBP", webp.decodeToString(0, 4) to webp.decodeToString(8, 12))
    }

    @Test
    fun photosAreTurnedUprightByTheirExifOrientation() {
        val sideways = withOrientation(picture(40, 20, EncodedImageFormat.JPEG), ROTATE_90)

        val encoded = assertNotNull(SkiaPhotoEncoder.encode(sideways, maxSide = 1280, quality = 90, format = PhotoEncoding.WEBP))

        Image.makeFromEncoded(encoded).use { upright ->
            assertEquals(20 to 40, upright.width to upright.height)
            Bitmap.makeFromImage(upright).use { pixels ->
                assertTrue(Color.getR(pixels.getColor(10, 5)) > 200, "top is the red left half")
                assertTrue(Color.getB(pixels.getColor(10, 35)) > 200, "bottom is the blue right half")
            }
        }
    }

    @Test
    fun aCropTurnedByQuarterTurnsReadsTheRotatedPhoto() {
        val encoded = assertNotNull(
            SkiaPhotoEncoder.encode(quadrants(), maxSide = 256, quality = 80, crop = CropRect(0, 0, 3000, quarterTurns = 1), format = PhotoEncoding.WEBP),
        )

        Image.makeFromEncoded(encoded).use { turned ->
            assertEquals(256 to 256, turned.width to turned.height)
            Bitmap.makeFromImage(turned).use { pixels ->
                val green = pixels.getColor(16, 16)
                val red = pixels.getColor(240, 16)
                assertTrue(Color.getG(green) > 200 && Color.getR(green) < 50, "a clockwise turn puts the source bottom-left on top-left")
                assertTrue(Color.getR(red) > 200 && Color.getG(red) < 50, "a clockwise turn puts the source top-left on top-right")
            }
        }
    }

    @Test
    fun aCropUsesTheTopLeftOfTheUprightPhotoBeforeScaling() {
        val sideways = withOrientation(quadrants(), ROTATE_90)

        val encoded = assertNotNull(
            SkiaPhotoEncoder.encode(sideways, maxSide = 256, quality = 80, crop = CropRect(0, 0, 384, referenceSide = 1024), format = PhotoEncoding.WEBP),
        )

        assertTrue(encoded.size <= AVATAR_MAX_BYTES)
        assertEquals("WEBP", encoded.decodeToString(8, 12))
        Image.makeFromEncoded(encoded).use { upright ->
            assertEquals(256 to 256, upright.width to upright.height)
            Bitmap.makeFromImage(upright).use { pixels ->
                for ((x, y) in listOf(16 to 16, 240 to 16, 16 to 240, 240 to 240)) {
                    val color = pixels.getColor(x, y)
                    assertTrue(Color.getG(color) > 200 && Color.getR(color) < 50, "the upright top-left square is the green source bottom-left")
                }
            }
        }
    }

    @Test
    fun corePreparesANormalPhotoAsAnUprightPreviewAndASmallSquareAvatar(): Unit = runBlocking {
        val desktop = desktopCore()
        desktop.start()
        val core = desktop.awaitClient().core
        val path = Files.write(dir.resolve("avatar.jpg"), withOrientation(picture(4000, 3000, EncodedImageFormat.JPEG), ROTATE_90))

        val preview = core.avatarPreview(path.toString())
        Image.makeFromEncoded(preview).use { assertEquals(768 to 1024, it.width to it.height) }
        val avatar = core.avatar(path.toString(), CropRect(0, 0, 1500))

        assertTrue(avatar.size <= AVATAR_MAX_BYTES)
        assertEquals("WEBP", avatar.decodeToString(8, 12))
        Image.makeFromEncoded(avatar).use { assertEquals(256 to 256, it.width to it.height) }
        val bad = Files.write(dir.resolve("bad.jpg"), "not a photo".encodeToByteArray())
        assertEquals(ClientError.Failed("photo_unreadable"), assertFailsWith<ClientError.Failed> { core.avatar(bad.toString(), CropRect(0, 0, 100)) })
    }

    @Test
    fun aCropOutsideTheUprightImageIsRefused() {
        val sideways = withOrientation(picture(40, 20, EncodedImageFormat.JPEG), ROTATE_90)

        assertNull(SkiaPhotoEncoder.encode(sideways, maxSide = 256, quality = 80, crop = CropRect(15, 0, 10), format = PhotoEncoding.WEBP))
    }

    @Test
    fun undecodablePhotosGiveNothing() {
        assertNull(SkiaPhotoEncoder.encode("not a picture".encodeToByteArray(), maxSide = 100, quality = 80, format = PhotoEncoding.WEBP))
    }

    private fun quadrants(): ByteArray = Surface.makeRasterN32Premul(4000, 3000).use { surface ->
        Paint().use { paint ->
            for ((color, rect) in listOf(
                Color.RED to Rect.makeXYWH(0f, 0f, 2000f, 1500f),
                Color.BLUE to Rect.makeXYWH(2000f, 0f, 2000f, 1500f),
                Color.GREEN to Rect.makeXYWH(0f, 1500f, 2000f, 1500f),
                Color.YELLOW to Rect.makeXYWH(2000f, 1500f, 2000f, 1500f),
            )) {
                paint.color = color
                surface.canvas.drawRect(rect, paint)
            }
        }
        surface.makeImageSnapshot().use { assertNotNull(it.encodeToData(EncodedImageFormat.JPEG, 95)).bytes }
    }

    private fun picture(width: Int, height: Int, format: EncodedImageFormat): ByteArray = Surface.makeRasterN32Premul(width, height).use { surface ->
        Paint().use { paint ->
            paint.color = Color.RED
            surface.canvas.drawRect(Rect.makeWH(width / 2f, height.toFloat()), paint)
            paint.color = Color.BLUE
            surface.canvas.drawRect(Rect.makeXYWH(width / 2f, 0f, width / 2f, height.toFloat()), paint)
        }
        surface.makeImageSnapshot().use { assertNotNull(it.encodeToData(format, 95)).bytes }
    }

    private fun withOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
        val tiff = byteArrayOf(
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8,
            0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0,
            0, 0, 0, 0,
        )
        val payload = "Exif".encodeToByteArray() + byteArrayOf(0, 0) + tiff
        val length = payload.size + 2
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
        return jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
    }

    private companion object {
        const val ROTATE_90 = 6
        val STALE = byteArrayOf(1, 2, 3)

        fun Path.holds(bytes: ByteArray) = exists() && Files.readAllBytes(this).contentEquals(bytes)
    }

    private class FakeKeyring(
        @Volatile var key: ByteArray?,
        private val unlock: CountDownLatch = CountDownLatch(0),
        private val asked: CountDownLatch = CountDownLatch(0),
    ) : StateKeyring {
        override val kind = KeyringKind.SECRET_SERVICE
        override val locked = MutableStateFlow(KeyringLock.OPEN)
        val unlockRequests = AtomicInteger()

        override fun promptUnlock() {
            unlockRequests.incrementAndGet()
        }

        override fun get(): ByteArray? {
            asked.countDown()
            unlock.await()
            return key
        }

        override fun set(key: ByteArray) {
            this.key = key
        }

        override fun delete() {
            key = null
        }
    }
}
