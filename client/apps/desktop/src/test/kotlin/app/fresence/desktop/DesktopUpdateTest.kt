package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.selfupdate.ReleaseUpdater
import app.fresence.client.selfupdate.UpdateException
import app.fresence.desktop.ffmpeg.image
import app.fresence.model.ClientError
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteExisting
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val RUNNING = "0.9.0"
private const val NEXT = "1.0.0"

@OptIn(ExperimentalPathApi::class)
class DesktopUpdateTest {
    private val root = tempDir("fresence-update")
    private val home = root.resolve("home")
    private val dir = home.resolve(".local/share/fresence/desktop")
    private val image = AppImage(dir.resolve("bin/Fresence"), RUNNING, ArchiveInstall)
    private val log = RecordingLog("update")
    private val ready = MutableStateFlow<String?>(null)
    private val attempt = root.resolve("update-attempt")
    private val stager = StagedAppImage(image, log, ready)

    private fun updaterFor(server: ReleaseServer) = ReleaseUpdater(
        OkHttpClient(),
        root.resolve("downloads").toFile(),
        stager,
        RUNNING,
        Dispatchers.IO,
        listOf(server.base),
        ArchiveInstall.releaseAsset("amd64"),
        server.publicKey,
    )

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun picksTheAssetOfThePlatform() {
        assertEquals("fresence-desktop-linux-amd64.tar.gz", ArchiveInstall.releaseAsset("amd64").name)
        assertEquals("fresence-desktop-linux-arm64.tar.gz", ArchiveInstall.releaseAsset("aarch64").name)
        assertEquals("fresence-windows-amd64-setup.exe", SetupInstall.releaseAsset("amd64").name)
        assertTrue(SetupInstall.releaseAsset("amd64").localName(NEXT).endsWith(".exe"))
    }

    @Test
    fun stagesBesideTheRunningImageAndSwapsOnlyOnTheWayOut() {
        installedImage(RUNNING)
        stager.install(release(NEXT).toFile(), NEXT)
        assertEquals(NEXT, ready.value)
        assertEquals(RUNNING, image.installedVersion())
        assertTrue(Files.isExecutable(image.staged.resolve("Fresence/bin/Fresence")))

        assertTrue(stager.swap())
        assertEquals(NEXT, image.installedVersion())
        assertTrue(Files.isExecutable(image.launcher))
        assertTrue(image.retired.resolve("lib/app/Fresence.cfg").exists())
        assertFalse(stager.swap())
    }

    @Test
    fun anArchiveEscapingTheStagingDirLeavesTheCurrentImageAlone() {
        installedImage(RUNNING)
        val launcher = TarEntry("Fresence/bin/Fresence", body = "#!/bin/sh\n".toByteArray(), mode = 0b111101101)
        for ((bad, reason) in listOf(
            TarEntry("Fresence/../../evil", body = "x".toByteArray()) to "escapes the archive",
            TarEntry("/tmp/evil", body = "x".toByteArray()) to "escapes the archive",
            TarEntry("Fresence/lib/link", type = '2', link = "/etc/passwd") to "links to an absolute path",
            TarEntry("Fresence/lib/link", type = '2', link = "../../../outside") to "escapes the archive",
        )) {
            val archive = root.resolve("bad.tar.gz").also { tarGz(it, listOf(launcher, bad)) }
            val error = assertFailsWith<IOException> { stager.install(archive.toFile(), NEXT) }
            assertTrue(reason in error.message.orEmpty(), error.message)
            assertNull(ready.value)
            assertFalse(image.staged.exists())
            assertEquals(RUNNING, image.installedVersion())
            assertFalse(image.staged.resolveSibling("evil").exists() || image.staged.resolveSibling("outside").exists())
        }
        assertFalse(stager.swap())
        assertEquals(RUNNING, image.installedVersion())
    }

    @Test
    fun anArchiveWithoutTheLauncherIsNotStaged() {
        installedImage(RUNNING)
        val archive = root.resolve("empty.tar.gz").also { tarGz(it, listOf(TarEntry("Fresence/lib/app/Fresence.cfg", body = cfg(NEXT)))) }
        assertFailsWith<IOException> { stager.install(archive.toFile(), NEXT) }
        assertNull(ready.value)
        assertFalse(image.staged.exists())
    }

    @Test
    fun aDownloadFailingItsChecksumNeverTouchesTheImage(): Unit = runBlocking {
        installedImage(RUNNING)
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }, listed = archive).use { server ->
            val updater = updaterFor(server)
            assertFailsWith<UpdateException> { updater.update() }
        }
        assertNull(ready.value)
        assertFalse(image.staged.exists())
        assertEquals(RUNNING, image.installedVersion())
    }

    @Test
    fun aVerifiedDownloadIsStaged(): Unit = runBlocking {
        installedImage(RUNNING)
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive, listed = archive).use { server ->
            val updater = updaterFor(server)
            updater.update()
        }
        assertEquals(NEXT, ready.value)
        assertEquals(RUNNING, image.installedVersion())
        assertTrue(stager.swap())
        assertEquals(NEXT, image.installedVersion())
    }

    @Test
    fun aDownloadMadeWhileAutomaticUpdatesWereOnIsNotAppliedAfterTheyAreTurnedOff() {
        installedImage(RUNNING)
        val automatic = OffMarker(root.resolve("automatic-updates-off"))
        assertTrue(automatic.enabled.value)
        val updates = DesktopUpdates(image, { UpdateOwner.APP }, log, root.resolve("downloads"), automatic = automatic)
        checkNotNull(updates.staged).install(release(NEXT).toFile(), NEXT)

        automatic.set(false)
        assertFalse(updates.restartsUnattended(NEXT))
        updates.applyOnExit()
        assertEquals(RUNNING, image.installedVersion())

        updates.requestRestart()
        assertTrue(updates.restartsUnattended(NEXT))
        updates.applyOnExit()
        assertEquals(NEXT, image.installedVersion())
    }

    @Test
    fun aPressDownloadsAndAppliesWhileAutomaticUpdatesAreOff(): Unit = runBlocking {
        installedImage(RUNNING)
        val automatic = OffMarker(root.resolve("automatic-updates-off")).apply { set(false) }
        val updates = DesktopUpdates(image, { UpdateOwner.APP }, log, root.resolve("downloads"), automatic = automatic)
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive, listed = archive).use { server ->
            checkNotNull(updates.updater(OkHttpClient(), Dispatchers.IO, listOf(server.base), server.publicKey)).update()
        }

        assertEquals(NEXT, updates.ready.value)
        assertTrue(updates.restartsUnattended(NEXT))
        updates.applyOnExit()
        assertEquals(NEXT, image.installedVersion())
    }

    @Test
    fun aFailedSwapPutsTheCurrentImageBack() {
        installedImage(RUNNING)
        stager.install(release(NEXT).toFile(), NEXT)
        image.staged.resolve("Fresence").deleteRecursively()
        assertFalse(stager.swap())
        assertEquals(RUNNING, image.installedVersion())
        assertFalse(image.retired.exists())
        assertTrue(log.has("desktop_update_swap_failed"))
    }

    @Test
    fun leftoversOfAnEarlierRunAreRemovedAtStart() {
        installedImage(RUNNING)
        Files.createDirectories(image.staged.resolve("Fresence/bin"))
        Files.createDirectories(image.retired.resolve("bin"))
        stager.removeLeftovers()
        assertFalse(image.staged.exists())
        assertFalse(image.retired.exists())
        assertEquals(RUNNING, image.installedVersion())
        assertFalse(stager.swap())
    }

    @Test
    fun onlyALinuxImageOutsideHomeBelongsToTheSystem() {
        assertEquals(UpdateOwner.APP, ArchiveInstall.owner(outsideHome = false))
        assertEquals(UpdateOwner.SYSTEM, ArchiveInstall.owner(outsideHome = true))
        assertEquals(UpdateOwner.APP, SetupInstall.owner(outsideHome = false))
        assertEquals(UpdateOwner.APP, SetupInstall.owner(outsideHome = true))
    }

    @Test
    fun anImageOutsideHomeBelongsToTheSystem() {
        val system = AppImage(root.resolve("opt/fresence/bin/Fresence"), RUNNING, ArchiveInstall)
        Files.createDirectories(system.launcher.parent)
        Files.createDirectories(home)
        assertEquals(UpdateOwner.SYSTEM, system.owner(home))
        val managed = DesktopUpdates(system, { system.owner(home) }, log, root.resolve("downloads"))
        assertNull(managed.updater(OkHttpClient(), Dispatchers.IO, listOf("http://127.0.0.1:1")))
    }

    @Test
    fun theUpdaterFollowsTheOwnerAtEachCheck(): Unit = runBlocking {
        var owner = UpdateOwner.SYSTEM
        var updates = 0
        val updater = OwnedUpdater(
            object : Updater {
                override val download = MutableStateFlow<UpdateDownload?>(null)

                override suspend fun update(): String {
                    updates++
                    return NEXT
                }
            },
        ) { owner }

        assertFailsWith<ClientError.Failed> { updater.update() }
        assertEquals(0, updates)
        owner = UpdateOwner.APP
        assertEquals(NEXT, updater.update())
        assertEquals(1, updates)
    }

    @Test
    fun anOwnerNoticesANewerBuildOnDisk(): Unit = runBlocking {
        installedImage(RUNNING)
        val updates = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"), installedBuildCheck = 20.milliseconds)
        val watch = launch { updates.watchInstalledBuild() }
        delay(100)
        assertNull(updates.ready.value)
        dir.resolve("lib/app/Fresence.cfg").writeText(cfg(NEXT).decodeToString())
        assertEquals(NEXT, withTimeout(5.seconds) { updates.ready.filterNotNull().first() })
        watch.cancelAndJoin()
    }

    @Test
    fun anUnreadableBuildOnDiskIsAWarning(): Unit = runTest {
        installedImage(RUNNING)
        dir.resolve("lib/app/Fresence.cfg").deleteExisting()
        val updates = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"), installedBuildCheck = 20.milliseconds)
        val watch = launch { updates.watchInstalledBuild() }
        runCurrent()
        assertTrue(log.has("desktop_update_installed_unreadable"))
        assertEquals(emptyList(), log.errors)
        watch.cancel()
    }

    @Test
    fun theBuildOnDiskIsNotCheckedWhileTheUserIsAway(): Unit = runBlocking {
        installedImage(RUNNING)
        val updates = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"), installedBuildCheck = 20.milliseconds)
        val away = MutableStateFlow(true)
        val watch = launch { updates.watchInstalledBuild(away) }
        dir.resolve("lib/app/Fresence.cfg").writeText(cfg(NEXT).decodeToString())
        delay(200)
        assertNull(updates.ready.value)
        away.value = false
        assertEquals(NEXT, withTimeout(5.seconds) { updates.ready.filterNotNull().first() })
        watch.cancelAndJoin()
    }

    @Test
    fun aRelaunchRecordsItsTargetWhereTheUpdaterDoesNotWipe(): Unit = runBlocking {
        val updates = relaunched()
        assertEquals(NEXT, attempt.readText())
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive, listed = archive).use { server ->
            val updater = updaterFor(server)
            updater.update()
        }
        assertEquals(NEXT, attempt.readText())
        assertTrue(updates.restartsUnattended(NEXT))
    }

    @Test
    fun anUpdateThatDidNotApplyIsNotRestartedUnattendedAgain(): Unit = runBlocking {
        relaunched()
        val again = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"))
        again.start(this)
        assertEquals(listOf(mapOf("version" to NEXT, "running" to RUNNING)), log.fields("desktop_update_not_applied"))
        assertFalse(again.restartsUnattended(NEXT))
        assertTrue(again.restartsUnattended("1.1.0"))
        assertEquals(NEXT, attempt.readText())
        coroutineContext.cancelChildren()
    }

    @Test
    fun theRecordGoesOnceTheRunningBuildCaughtUp(): Unit = runBlocking {
        for (recorded in listOf(RUNNING, "0.8.0")) {
            attempt.writeText(recorded)
            val updates = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"))
            updates.start(this)
            assertFalse(attempt.exists())
            assertTrue(updates.restartsUnattended(NEXT))
        }
        assertFalse(log.has("desktop_update_not_applied"))
        coroutineContext.cancelChildren()
    }

    private suspend fun relaunched(): DesktopUpdates {
        installedImage(RUNNING)
        val updates = DesktopUpdates(image, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"), installedBuildCheck = 20.milliseconds)
        val watch = CoroutineScope(Dispatchers.IO).launch { updates.watchInstalledBuild() }
        dir.resolve("lib/app/Fresence.cfg").writeText(cfg(NEXT).decodeToString())
        withTimeout(5.seconds) { updates.ready.filterNotNull().first() }
        watch.cancelAndJoin()
        assertTrue(updates.relaunch(tray = true))
        return updates
    }

    @Test
    fun nothingIsRelaunchedWithoutALauncherToStart(): Unit = runBlocking {
        val gone = AppImage(root.resolve("gone/bin/Fresence"), RUNNING, ArchiveInstall)
        val updates = DesktopUpdates(gone, { UpdateOwner.SYSTEM }, log, root.resolve("downloads"))
        assertFalse(updates.relaunch(tray = true))
    }

    @Test
    fun theSameBuildIsStartedAgainIntoTheTray(): Unit = runBlocking {
        Files.createDirectories(image.launcher.parent)
        image.launcher.writeText("#!/bin/sh\n")
        image.launcher.toFile().setExecutable(true)
        val spawned = mutableListOf<List<String>>()
        val updates = DesktopUpdates(image, { UpdateOwner.APP }, log, root.resolve("downloads"), spawn = { command ->
            spawned += command
            ProcessBuilder("true").start()
        })
        assertTrue(updates.relaunch(tray = true))
        assertEquals(listOf(image.launcher.toString(), "--tray"), spawned.single().takeLast(2))
        assertFalse(attempt.exists())
    }

    @Test
    fun aWindowsInstallIsStartedAgainIntoTheTrayOnceThisProcessIsGone(): Unit = runBlocking {
        val launcher = root.resolve("Fresence/Fresence.exe")
        Files.createDirectories(launcher.parent)
        launcher.writeText("launcher")
        launcher.toFile().setExecutable(true)
        val spawned = mutableListOf<List<String>>()
        val updates = windowsUpdates { command ->
            spawned += command
            ProcessBuilder("true").start()
        }
        assertTrue(updates.relaunch(tray = true))
        assertEquals(listOf(launcher.toString(), "--after=${ProcessHandle.current().pid()}", "--tray"), spawned.single())
    }

    @Test
    fun aBusyInstallerIsRetriedUntilItStarts(): Unit = runBlocking {
        val spawned = mutableListOf<String>()
        val updates = windowsUpdates { command ->
            spawned += command.first()
            if (spawned.size < 3) throw IOException("CreateProcess error=32") else ProcessBuilder("true").start()
        }
        val setup = downloadedSetup(updates)
        assertTrue(updates.relaunch(tray = false))
        assertEquals(List(3) { setup.toString() }, spawned)
        assertFalse(updates.blocked.value)
    }

    @Test
    fun anInstallerThatStaysBusyStartsFromACopy(): Unit = runBlocking {
        val spawned = mutableListOf<Path>()
        val updates = windowsUpdates { command ->
            val program = Path.of(command.first())
            spawned.add(program)
            if (program.fileName.toString() == "fresence-$NEXT-setup.exe") throw IOException("CreateProcess error=32")
            ProcessBuilder("true").start()
        }
        val setup = downloadedSetup(updates)
        assertTrue(updates.relaunch(tray = false))
        val copy = spawned.last()
        assertEquals(List(3) { setup }, spawned.dropLast(1))
        assertEquals(setup.parent, copy.parent)
        assertEquals(setup.readText(), copy.readText())
    }

    @Test
    fun anInstallerThatNeverStartsIsLeftToTheUser(): Unit = runBlocking {
        val updates = windowsUpdates { throw IOException("CreateProcess error=32") }
        val setup = downloadedSetup(updates)
        assertFalse(updates.relaunch(tray = false))
        assertTrue(updates.blocked.value)
        assertEquals(setup, updates.installer)
        assertFalse(attempt.exists())
        assertTrue(updates.restartsUnattended(NEXT))
        downloadedSetup(updates, "1.1.0")
        assertFalse(updates.blocked.value)
    }

    private fun windowsUpdates(spawn: (List<String>) -> Process) = DesktopUpdates(
        AppImage(root.resolve("Fresence/Fresence.exe"), RUNNING, SetupInstall),
        { UpdateOwner.APP },
        log,
        root.resolve("downloads"),
        spawn = spawn,
        launchRetry = 1.milliseconds,
    )

    private fun downloadedSetup(updates: DesktopUpdates, version: String = NEXT): Path {
        val setup = root.resolve("downloads").resolve(SetupInstall.releaseAsset("amd64").localName(version))
        Files.createDirectories(setup.parent)
        setup.writeText("installer $version")
        updates.setupInstaller.install(setup.toFile(), version)
        return setup
    }

    @Test
    fun aStagedReleaseIsNotDownloadedAgain() = runTest {
        installedImage(RUNNING)
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive, listed = archive).use { server ->
            val updater = updaterFor(server)

            assertEquals(NEXT, updater.update())
            assertEquals(NEXT, updater.update())

            assertEquals(1, server.downloads.get())
        }
        assertEquals(NEXT, ready.value)
        assertTrue(Files.isExecutable(image.staged.resolve("Fresence/bin/Fresence")))
    }

    @Test
    fun aStagedImageThatIsGoneIsDownloadedAgain() = runTest {
        installedImage(RUNNING)
        val archive = Files.readAllBytes(release(NEXT))
        ReleaseServer(served = archive, listed = archive).use { server ->
            val updater = updaterFor(server)
            updater.update()
            image.staged.deleteRecursively()

            updater.update()

            assertEquals(2, server.downloads.get())
        }
        assertTrue(Files.isExecutable(image.staged.resolve("Fresence/bin/Fresence")))
    }

    @Test
    fun aReleaseThatDidNotUnpackIsDownloadedAgain() = runTest {
        installedImage(RUNNING)
        val empty = root.resolve("empty.tar.gz").also { tarGz(it, listOf(TarEntry("Fresence/lib/app/Fresence.cfg", body = cfg(NEXT)))) }
        val archive = Files.readAllBytes(empty)
        ReleaseServer(served = archive, listed = archive).use { server ->
            val updater = updaterFor(server)

            assertFailsWith<IOException> { updater.update() }
            assertFailsWith<IOException> { updater.update() }

            assertEquals(2, server.downloads.get())
        }
    }

    @Test
    fun relaunchKeepsTheWindowState() {
        val setup = root.resolve("fresence-1.0.0-setup.exe")
        assertEquals(
            listOf(setup.toString(), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/LAUNCH=tray"),
            relaunchCommand(image, setup, tray = true),
        )
        assertEquals("/LAUNCH=window", relaunchCommand(image, setup, tray = false).last())
        assertEquals(listOf(image.launcher.toString(), "--tray"), relaunchCommand(image, null, tray = true).takeLast(2))
        assertEquals(image.launcher.toString(), relaunchCommand(image, null, tray = false).last())
    }

    @Test
    fun theLinuxRelaunchWaitsForTheParentToGo() {
        val started = root.resolve("started")
        val launcher = root.resolve("launcher")
        launcher.writeText("#!/bin/sh\necho \"$*\" > '$started'\n")
        launcher.toFile().setExecutable(true)
        val command = relaunchCommand(AppImage(launcher, RUNNING, ArchiveInstall), null, tray = true)
        val waiter = ProcessBuilder(command).start()
        assertFalse(waiter.waitFor(300, TimeUnit.MILLISECONDS))
        assertFalse(started.exists())
        waiter.outputStream.close()
        assertTrue(waiter.waitFor(5, TimeUnit.SECONDS))
        assertEquals("--tray", started.readText().trim())
    }

    @Test
    fun unpacksWhatGnuTarWrites() {
        val source = root.resolve("source/Fresence")
        val deep = source.resolve("lib/runtime/legal/" + "a-rather-long-module-name.".repeat(5) + "x/ADDITIONAL_LICENSE_INFO")
        Files.createDirectories(deep.parent)
        deep.writeText("license")
        Files.createDirectories(source.resolve("lib/runtime/legal/java.base"))
        Files.createSymbolicLink(source.resolve("lib/runtime/legal/java.base/LICENSE"), Path.of("../" + deep.parent.fileName + "/ADDITIONAL_LICENSE_INFO"))
        Files.createDirectories(source.resolve("bin"))
        source.resolve("bin/Fresence").writeText("#!/bin/sh\n")
        source.resolve("bin/Fresence").toFile().setExecutable(true)
        val archive = root.resolve("gnu.tar.gz")
        val tar = ProcessBuilder("tar", "-C", source.parent.toString(), "-czf", archive.toString(), "Fresence").inheritIO().start()
        assertEquals(0, tar.waitFor())

        val dest = root.resolve("out")
        untarGz(archive, dest)
        val copy = dest.resolve(source.parent.relativize(deep))
        assertEquals("license", copy.readText())
        assertEquals("license", dest.resolve("Fresence/lib/runtime/legal/java.base/LICENSE").readText())
        assertTrue(Files.isSymbolicLink(dest.resolve("Fresence/lib/runtime/legal/java.base/LICENSE")))
        assertTrue(Files.isExecutable(dest.resolve("Fresence/bin/Fresence")))
    }

    @Test
    fun anUpdateKeepsTheJarTimesTheAotCacheWasTrainedOn() {
        val jar = root.resolve("source/Fresence/lib/client/apps/desktop.jar")
        Files.createDirectories(jar.parent)
        jar.writeText("jar")
        val trained = FileTime.from(Instant.parse("2026-12-19T08:00:00Z"))
        Files.setLastModifiedTime(jar, trained)
        val archive = root.resolve("times.tar.gz")
        val tar = ProcessBuilder("tar", "-C", root.resolve("source").toString(), "-czf", archive.toString(), "Fresence").inheritIO().start()
        assertEquals(0, tar.waitFor())

        val dest = root.resolve("out")
        untarGz(archive, dest)
        assertEquals(trained, Files.getLastModifiedTime(dest.resolve("Fresence/lib/client/apps/desktop.jar")))
    }

    @Test
    fun anUpdateArchiveWithABinaryMtimeFieldStillExtracts() {
        val mtime = OCTAL_LIMIT + 1000
        val jar = TarEntry("Fresence/lib/client/apps/desktop.jar", body = "jar".toByteArray(), mtime = mtime)
        val archive = root.resolve("binary-mtime.tar.gz").also { tarGz(it, listOf(jar)) }
        val dest = root.resolve("out")
        untarGz(archive, dest)
        assertEquals(FileTime.fromMillis(mtime * 1000), Files.getLastModifiedTime(dest.resolve("Fresence/lib/client/apps/desktop.jar")))
    }

    private fun installedImage(version: String) {
        Files.createDirectories(dir.resolve("bin"))
        Files.createDirectories(dir.resolve("lib/app"))
        dir.resolve("bin/Fresence").writeText("#!/bin/sh\n")
        dir.resolve("bin/Fresence").toFile().setExecutable(true)
        Files.write(dir.resolve("lib/app/Fresence.cfg"), cfg(version))
    }

    private fun release(version: String): Path = root.resolve("release-$version.tar.gz").also {
        tarGz(
            it,
            listOf(
                TarEntry("Fresence/", type = '5'),
                TarEntry("Fresence/bin/Fresence", body = "#!/bin/sh\n".toByteArray(), mode = 0b111101101),
                TarEntry("Fresence/lib/app/Fresence.cfg", body = cfg(version)),
                TarEntry("Fresence/lib/app/payload.jar", body = Random.nextBytes(3 shl 19)),
            ),
        )
    }
}

private const val OCTAL_LIMIT = 0b111_111_111_111_111_111_111_111_111_111_111L

private fun cfg(version: String) =
    "[Application]\napp.mainclass=app.fresence.desktop.MainKt\n\n[JavaOptions]\njava-options=-Dfresence.release=$version\n".toByteArray()

private class TarEntry(
    val name: String,
    val type: Char = '0',
    val body: ByteArray = ByteArray(0),
    val mode: Int = 0b110100100,
    val link: String = "",
    val mtime: Long = 0,
)

private fun tarGz(path: Path, entries: List<TarEntry>) {
    GZIPOutputStream(Files.newOutputStream(path)).use { out ->
        for (entry in entries) {
            val header = ByteArray(512)
            fun put(offset: Int, text: String) = text.toByteArray().copyInto(header, offset)
            put(0, entry.name)
            put(100, "%07o".format(entry.mode))
            put(108, "0000000")
            put(116, "0000000")
            put(124, "%011o".format(entry.body.size))
            if (entry.mtime > OCTAL_LIMIT) {
                header[136] = 0x80.toByte()
                for (i in 0 until Long.SIZE_BYTES) header[147 - i] = (entry.mtime shr (8 * i)).toByte()
            } else {
                put(136, "%011o".format(entry.mtime))
            }
            put(148, "        ")
            header[156] = entry.type.code.toByte()
            put(157, entry.link)
            put(257, "ustar\u000000")
            put(148, "%06o".format(header.sumOf { it.toInt() and 0xff }) + "\u0000 ")
            out.write(header)
            out.write(entry.body)
            out.write(ByteArray((512 - entry.body.size % 512) % 512))
        }
        out.write(ByteArray(1024))
    }
}

private const val LATEST = "/ug3n/Fresence/releases/latest"
private const val DOWNLOAD = "/ug3n/Fresence/releases/download/v$NEXT"

private class ReleaseServer(served: ByteArray, listed: ByteArray) : AutoCloseable {
    private val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    val publicKey: ByteArray = keys.public.encoded.takeLast(32).toByteArray()
    private val asset = ArchiveInstall.releaseAsset(System.getProperty("os.arch")).name
    private val checksums = "${sha256(listed)}  $asset\nrelease  v$NEXT\nfloor  $NEXT\n".toByteArray()
    private val files = mutableMapOf<String, ByteArray>()
    val downloads = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = files[exchange.requestURI.path]
            if (exchange.requestURI.path == "$DOWNLOAD/$asset") downloads.incrementAndGet()
            if (exchange.requestURI.path == LATEST) {
                exchange.responseHeaders.add("Location", "/ug3n/Fresence/releases/tag/v$NEXT")
                exchange.sendResponseHeaders(302, -1)
            } else if (body == null) {
                exchange.sendResponseHeaders(404, -1)
            } else {
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            exchange.close()
        }
        start()
    }
    val base = "http://127.0.0.1:${server.address.port}"

    init {
        files["$DOWNLOAD/$asset"] = served
        files["$DOWNLOAD/checksums.txt"] = checksums
        files["$DOWNLOAD/checksums.txt.sig"] = Signature.getInstance("Ed25519").run {
            initSign(keys.private)
            update(checksums)
            sign()
        }
    }

    override fun close() = server.stop(0)
}

private fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
