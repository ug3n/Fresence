package app.fresence.client.selfupdate

import app.fresence.client.FakeReleaseHost
import app.fresence.client.RELEASES
import app.fresence.client.RELEASE_TAG
import app.fresence.client.crypto.sha256
import app.fresence.model.UpdateDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val APK = "fresence-android.apk"
private const val DESKTOP = "fresence-desktop-linux-amd64.tar.gz"
private const val LATEST = "$RELEASES/latest"
private const val DOWNLOAD = "$RELEASES/download/$RELEASE_TAG"
private const val OLDER = "1.1.0"

private class InlineExecutor : AbstractExecutorService() {
    override fun execute(command: Runnable) = command.run()
    override fun shutdown() = Unit
    override fun shutdownNow(): List<Runnable> = emptyList()
    override fun isShutdown() = false
    override fun isTerminated() = false
    override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
}

class ReleaseUpdaterTest {
    private val host = FakeReleaseHost()
    private val apk = Random.nextBytes(2 shl 20)
    private val base = host.url
    private val dir = Files.createTempDirectory("fresence-updates").toFile()
    private val installed = mutableListOf<Pair<File, String>>()
    private val desktop = Random.nextBytes(3 shl 20)
    private val desktopAsset = ReleaseAsset(DESKTOP, minBytes = 1L shl 20, maxBytes = 8L shl 20) { "fresence-desktop-$it.tar.gz" }
    private val unreachable = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { "http://127.0.0.1:${it.localPort}" }

    private fun updater(asset: ReleaseAsset = ANDROID_APK, bases: List<String> = listOf(base), current: String = OLDER) = ReleaseUpdater(
        OkHttpClient(),
        dir,
        { file, version -> installed += file to version },
        current,
        Dispatchers.IO,
        bases,
        asset,
        host.keys.publicKey,
    )

    private fun publish(
        binaries: Map<String, ByteArray> = mapOf(APK to apk),
        checksums: String = host.listed(binaries),
        sig: ByteArray? = null,
        served: Map<String, ByteArray> = binaries,
        tag: String = RELEASE_TAG,
    ) = if (sig == null) host.publish(binaries, checksums, served = served, tag = tag) else host.publish(binaries, checksums, sig, served, tag)

    private fun signedByAnotherKey(checksums: String) = host.signedByAnotherKey(checksums)

    @AfterTest
    fun stop() {
        host.close()
        dir.deleteRecursively()
    }

    @Test
    fun updateInstallsTheVerifiedApkAndReturnsItsVersion() = runTest {
        publish()

        assertEquals("1.2.0", updater().update())

        val (file, version) = installed.single()
        assertEquals("1.2.0", version)
        assertContentEquals(apk, file.readBytes())
        assertEquals("fresence-1.2.0.apk", file.name)
    }

    @Test
    fun updateWithTheNewestVersionInstallsNothing() = runTest {
        publish()

        assertEquals("1.2.0", updater(current = "1.2.0").update())

        assertTrue(installed.isEmpty())
        assertNull(host.requests["$DOWNLOAD/$APK"])
    }

    @Test
    fun reusesTheVerifiedApkOfTheSameReleaseAfterARestart() = runTest {
        publish()
        updater().update()

        updater().update()

        assertEquals(1, host.requests["$DOWNLOAD/$APK"], "the apk is downloaded once")
        assertEquals(listOf("1.2.0", "1.2.0"), installed.map { it.second })
        assertContentEquals(apk, installed.last().first.readBytes())
    }

    @Test
    fun aSecondCheckDuringADownloadDoesNotDownloadTheSameReleaseAgain() = runTest {
        publish()
        val inline = OkHttpClient.Builder().dispatcher(Dispatcher(InlineExecutor())).build()
        val subject = ReleaseUpdater(
            inline,
            dir,
            { file, version -> installed += file to version },
            OLDER,
            StandardTestDispatcher(testScheduler),
            listOf(base),
            ANDROID_APK,
            host.keys.publicKey,
        )

        val checks = List(2) { async { subject.update() } }

        assertEquals(listOf("1.2.0", "1.2.0"), checks.awaitAll())
        assertEquals(1, host.requests["$DOWNLOAD/$APK"])
        assertContentEquals(apk, installed.last().first.readBytes())
    }

    @Test
    fun downloadsAgainOverAKeptApkThatDoesNotMatchTheChecksum() = runTest {
        publish()
        dir.mkdirs()
        File(dir, "fresence-1.2.0.apk").writeBytes(apk.copyOf().also { it[0] = (it[0] + 1).toByte() })

        updater().update()

        assertEquals(1, host.requests["$DOWNLOAD/$APK"])
        assertContentEquals(apk, installed.single().first.readBytes())
    }

    @Test
    fun reportsDownloadProgressUpToTheAssetSizeAndClearsItAfterwards() = runTest {
        publish()
        val subject = updater()
        val seen = mutableListOf<UpdateDownload>()
        val watcher = launch(UnconfinedTestDispatcher(testScheduler)) { subject.download.collect { it?.let(seen::add) } }

        subject.update()
        watcher.cancel()

        assertNull(subject.download.value)
        assertTrue(seen.isNotEmpty())
        val size = apk.size.toLong()
        assertEquals(UpdateDownload(size, size), seen.last())
        assertEquals(seen.map { it.received }.sorted(), seen.map { it.received })
    }

    @Test
    fun fallsBackToTheSecondBaseWhenTheFirstIsUnreachable() = runTest {
        publish()

        updater(bases = listOf(unreachable, base)).update()

        assertContentEquals(apk, installed.single().first.readBytes())
    }

    @Test
    fun reportsTheLastBaseFailureWithTheEarlierOnesAttached() = runTest {
        val checksums = host.listed(mapOf(APK to apk))
        publish(checksums = checksums, sig = signedByAnotherKey(checksums))

        val e = assertFailsWith<UpdateException> { updater(bases = listOf(unreachable, base)).latest() }

        assertTrue(e.message.orEmpty().startsWith("$base:"), e.message)
        assertTrue(e.suppressed.single().message.orEmpty().startsWith("$unreachable:"), e.suppressed.single().message)
    }

    @Test
    fun downloadsFromTheSecondBaseWhenTheFirstFailsMidRelease() = runTest {
        publish()
        host.redirects["/first$LATEST"] = "$base$RELEASES/tag/$RELEASE_TAG"
        for (name in listOf("checksums.txt", "checksums.txt.sig")) host.files["/first$DOWNLOAD/$name"] = host.files.getValue("$DOWNLOAD/$name")

        updater(bases = listOf("$base/first", base)).update()

        assertContentEquals(apk, installed.single().first.readBytes())
    }

    @Test
    fun findsTheReleaseOfARenamedRepository() = runTest {
        publish()
        host.redirects.remove(LATEST)
        host.moved[LATEST] = "$base/renamed/Fresence/releases/latest"
        host.redirects["/renamed/Fresence/releases/latest"] = "$base/renamed/Fresence/releases/tag/$RELEASE_TAG"

        updater().update()

        assertContentEquals(apk, installed.single().first.readBytes())
    }

    @Test
    fun rejectsChecksumsSignedByAnotherKey() = runTest {
        val checksums = host.listed(mapOf(APK to apk))
        publish(checksums = checksums, sig = signedByAnotherKey(checksums))

        assertFailsWith<UpdateException> { updater().update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun rejectsAReleaseServedUnderANewerTagWithSignedChecksumsOfAnOlderOne() = runTest {
        publish(tag = "v99.0.0")

        assertFailsWith<UpdateException> { updater().latest() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun refusesAValidlySignedReleaseOlderThanTheInstalledOne() = runTest {
        publish(tag = "v1.0.0")

        assertFailsWith<UpdateException> { updater(current = "1.1.0").latest() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun rejectsChecksumsWithoutAFloorLine() = runTest {
        publish(checksums = "${sha256(apk).toHexString()}  $APK\nrelease  $RELEASE_TAG\n")

        assertFailsWith<UpdateException> { updater().latest() }
    }

    @Test
    fun rejectsChecksumsThatDoNotNameTheirRelease() = runTest {
        publish(checksums = "${sha256(apk).toHexString()}  $APK\n")

        assertFailsWith<UpdateException> { updater().latest() }
    }

    @Test
    fun acceptsTheReleaseLineWithOrWithoutTheTagPrefix() = runTest {
        publish(checksums = "${sha256(apk).toHexString()}  $APK\nrelease  ${RELEASE_TAG.removePrefix("v")}\nfloor  1.2.0\n")

        updater().update()

        assertEquals("1.2.0", installed.single().second)
    }

    @Test
    fun picksThePlatformAssetFromARelease() = runTest {
        publish(mapOf(APK to apk, DESKTOP to desktop))
        val subject = updater(desktopAsset)

        assertEquals(DESKTOP, subject.latest().assetName)
        subject.update()

        val (file, version) = installed.single()
        assertEquals("1.2.0", version)
        assertEquals("fresence-desktop-1.2.0.tar.gz", file.name)
        assertContentEquals(desktop, file.readBytes())
    }

    @Test
    fun rejectsADesktopAssetSignedByAnotherKey() = runTest {
        val binaries = mapOf(APK to apk, DESKTOP to desktop)
        val checksums = host.listed(binaries)
        publish(binaries, checksums, signedByAnotherKey(checksums))

        assertFailsWith<UpdateException> { updater(desktopAsset).update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun rejectsADesktopAssetCarryingTheBytesOfAnotherListedAsset() = runTest {
        val apkSized = apk + ByteArray(1 shl 20)
        publish(mapOf(APK to apkSized, DESKTOP to desktop), served = mapOf(APK to apkSized, DESKTOP to apkSized))

        assertFailsWith<UpdateException> { updater(desktopAsset).update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun failsWhenTheReleaseHasNoAssetForThePlatform() = runTest {
        publish()

        assertFailsWith<UpdateException> { updater(desktopAsset).update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun failsWhenThereIsNoReleaseYet() = runTest {
        host.redirects[LATEST] = RELEASES

        assertFailsWith<UpdateException> { updater().latest() }
    }

    @Test
    fun failsWithoutARedirect() = runTest {
        assertFailsWith<UpdateException> { updater().latest() }
    }

    @Test
    fun rejectsAnApkNotMatchingTheChecksum() = runTest {
        publish(checksums = "${sha256(apk.copyOf(1)).toHexString()}  $APK\nrelease  $RELEASE_TAG\nfloor  1.2.0\n")

        assertFailsWith<UpdateException> { updater().update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun rejectsAnApkMissingFromTheChecksums() = runTest {
        publish(checksums = "${sha256(apk).toHexString()}  fresence-linux-amd64\nrelease  $RELEASE_TAG\nfloor  1.2.0\n")

        assertFailsWith<UpdateException> { updater().update() }

        assertTrue(installed.isEmpty())
    }

    @Test
    fun comparesVersions() {
        assertTrue(isNewer("1.2.0", "1.1.9"))
        assertTrue(isNewer("v1.10.0", "1.9.0"))
        assertTrue(isNewer("1.2.0", "1.2.0-rc1"))
        assertFalse(isNewer("1.2.0", "1.2.0"))
        assertFalse(isNewer("v1.2.0", "1.2.0"))
        assertFalse(isNewer("1.2.0-rc1", "1.2.0"))
        assertFalse(isNewer("1.1.0", "1.2.0"))
        assertFalse(isNewer("9.9.9", "0.22.0-dev+abc1234"))
    }
}
