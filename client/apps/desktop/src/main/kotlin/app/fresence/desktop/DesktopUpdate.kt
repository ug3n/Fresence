package app.fresence.desktop

import app.fresence.client.runtime.Logger
import app.fresence.client.selfupdate.RELEASE_PUBLIC_KEY
import app.fresence.client.selfupdate.ReleaseAsset
import app.fresence.client.selfupdate.ReleaseInstaller
import app.fresence.client.selfupdate.ReleaseUpdater
import app.fresence.client.selfupdate.isNewer
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.os.AppInstall
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.start.Launchers
import app.fresence.model.ClientError
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.ui.platform.DeviceToggle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.concurrent.thread
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val APP_IMAGE_ROOT = "Fresence"
private const val RELEASE_OPTION = "java-options=-Dfresence.release="
private const val MIN_ASSET_BYTES = 1L shl 20
private const val MAX_ASSET_BYTES = 1L shl 30
private const val ATTEMPT_FILE = "update-attempt"
private const val AUTOMATIC_OFF_FILE = "automatic-updates-off"
private val INSTALLED_BUILD_CHECK = 1.minutes
private const val LAUNCH_ATTEMPTS = 3
private val LAUNCH_RETRY = 1.seconds
private const val SETUP_SUFFIX = "-setup.exe"

// The jpackage launcher sets it for itself, and a launcher that inherits it acts as plain `java`
// and takes the app arguments for JVM options.
internal const val JPACKAGE_LAUNCHER_ENV = "_JPACKAGE_LAUNCHER"

internal enum class UpdateOwner { APP, SYSTEM }

internal class AppImage(running: Path, val version: String, val install: AppInstall = osCapabilities.appInstall) {
    val launchers = Launchers(running)
    val launcher: Path = launchers.window
    val dir: Path = install.appDir(launcher)
    val staged: Path = dir.resolveSibling("${dir.fileName}.staged")
    val retired: Path = dir.resolveSibling("${dir.fileName}.old")
    private val cfg: Path = install.configDir(dir).resolve("${launcher.fileName.toString().removeSuffix(".exe")}.cfg")

    fun owner(home: Path): UpdateOwner = install.owner(outsideHome(dir, home))

    fun installedVersion(): String? = Files.readAllLines(cfg).map(String::trim).firstOrNull { it.startsWith(RELEASE_OPTION) }?.removePrefix(RELEASE_OPTION)

    companion object {
        fun running(): AppImage? {
            val launchers = Launchers.running() ?: return null
            val version = System.getProperty("fresence.release") ?: return null
            return AppImage(launchers.window, version)
        }
    }
}

internal class OwnedUpdater(private val updater: Updater, private val onRequest: () -> Unit = {}, private val owner: () -> UpdateOwner) : Updater {
    override val download: StateFlow<UpdateDownload?> get() = updater.download

    override suspend fun update(): String = when (owner()) {
        UpdateOwner.APP -> {
            onRequest()
            updater.update()
        }
        UpdateOwner.SYSTEM -> throw ClientError.Failed("update_managed")
    }
}

internal fun outsideHome(path: Path, home: Path): Boolean = !path.real().startsWith(home.real())

private fun Path.real(): Path = try {
    toRealPath()
} catch (_: IOException) {
    toAbsolutePath().normalize()
}

// Keep the asset names in agreement with .github/workflows/public-release.yml.
internal object ArchiveInstall : AppInstall {
    override fun appDir(launcher: Path): Path = launcher.parent.parent

    override fun configDir(appDir: Path): Path = appDir.resolve("lib").resolve("app")

    override fun owner(outsideHome: Boolean): UpdateOwner = if (outsideHome) UpdateOwner.SYSTEM else UpdateOwner.APP

    // The staged image replaces this one while the shell waits, so whether it has a tray launcher is only known then.
    override fun restartCommand(launchers: Launchers, tray: Boolean): List<String> {
        val waitForParentExit = "cat >/dev/null"
        val start = "exec \"\$@\" </dev/null"
        if (!tray) return listOf("/bin/sh", "-c", "$waitForParentExit; $start", "sh", launchers.window.toString())
        val dropOneLauncher = "if [ -x \"\$1\" ]; then set -- \"\$1\" \"\$3\"; else shift; fi"
        return listOfNotNull(
            "/bin/sh",
            "-c",
            "$waitForParentExit; $dropOneLauncher; $start",
            "sh",
            launchers.trayFile.toString(),
            launchers.window.toString(),
            LaunchRequest.TRAY.flag,
        )
    }

    override fun releaseAsset(arch: String): ReleaseAsset {
        val goArch = if (arch == "aarch64") "arm64" else arch
        return ReleaseAsset("fresence-desktop-linux-$goArch.tar.gz", MIN_ASSET_BYTES, MAX_ASSET_BYTES) { "fresence-desktop-$it.tar.gz" }
    }

    override fun stagedImage(image: AppImage, log: Logger, ready: MutableStateFlow<String?>): StagedAppImage = StagedAppImage(image, log, ready)
}

internal object SetupInstall : AppInstall {
    override fun appDir(launcher: Path): Path = launcher.parent

    override fun configDir(appDir: Path): Path = appDir.resolve("app")

    override fun owner(outsideHome: Boolean): UpdateOwner = UpdateOwner.APP

    // The jpackage launcher's job lets what the app starts break away, so the new process outlives this one.
    override fun restartCommand(launchers: Launchers, tray: Boolean): List<String> {
        val launcher = if (tray) launchers.tray else launchers.window
        return listOfNotNull(launcher.toString(), afterExitArg(ProcessHandle.current().pid()), LaunchRequest.TRAY.flag.takeIf { tray })
    }

    override fun releaseAsset(arch: String): ReleaseAsset =
        ReleaseAsset("fresence-windows-amd64$SETUP_SUFFIX", MIN_ASSET_BYTES, MAX_ASSET_BYTES) { "fresence-$it$SETUP_SUFFIX" }

    override fun stagedImage(image: AppImage, log: Logger, ready: MutableStateFlow<String?>): StagedAppImage? = null
}

internal fun relaunchCommand(image: AppImage, setup: Path?, tray: Boolean): List<String> = if (setup != null) {
    // Keep in agreement with LaunchRequest in packaging/windows/fresence.iss.
    listOf(setup.toString(), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/LAUNCH=${if (tray) "tray" else "window"}")
} else {
    image.install.restartCommand(image.launchers, tray)
}

private fun spawnDetached(command: List<String>): Process = ProcessBuilder(command).apply { environment().remove(JPACKAGE_LAUNCHER_ENV) }
    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()

class DesktopUpdates internal constructor(
    private val image: AppImage,
    private val owner: () -> UpdateOwner,
    private val log: Logger,
    private val downloads: Path,
    private val installedBuildCheck: Duration = INSTALLED_BUILD_CHECK,
    private val spawn: (List<String>) -> Process = ::spawnDetached,
    private val launchRetry: Duration = LAUNCH_RETRY,
    val automatic: DeviceToggle = OffMarker(null),
) {
    // While automatic updates are off the core asks for nothing by itself, so an update asked for then was pressed.
    @Volatile private var pressed = false
    private val mayApply get() = automatic.enabled.value || pressed

    private val readyVersion = MutableStateFlow<String?>(null)
    val ready: StateFlow<String?> = readyVersion.asStateFlow()
    private val restartRequests = Channel<Unit>(Channel.CONFLATED)
    val restarts: Flow<Unit> = restartRequests.receiveAsFlow()
    internal val staged = image.install.stagedImage(image, log, readyVersion)
    private val attempt = downloads.resolveSibling(ATTEMPT_FILE)

    @Volatile private var unappliedVersion: String? = null

    @Volatile private var setup: Path? = null

    // Holds the waiter's stdin open until this process exits: on Linux the pipe closing is its start signal.
    @Volatile private var relauncher: Process? = null
    private val installerBlocked = MutableStateFlow(false)
    val blocked: StateFlow<Boolean> = installerBlocked.asStateFlow()
    val installer: Path? get() = setup

    internal val setupInstaller = ReleaseInstaller { file, version ->
        setup = file.toPath()
        installerBlocked.value = false
        readyVersion.value = version
        log.info("desktop_update_ready", "version" to version)
    }

    val canUpdate: Boolean get() = owner() == UpdateOwner.APP

    fun updater(http: OkHttpClient, io: CoroutineDispatcher, bases: List<String>, publicKey: ByteArray = RELEASE_PUBLIC_KEY): Updater? {
        if (!canUpdate) return null
        val release = ReleaseUpdater(
            http,
            downloads.toFile(),
            staged ?: setupInstaller,
            image.version,
            io,
            bases,
            image.install.releaseAsset(System.getProperty("os.arch")),
            publicKey,
        )
        return OwnedUpdater(release, { if (!automatic.enabled.value) pressed = true }, owner)
    }

    internal fun applyOnExit() {
        if (mayApply) staged?.swap()
    }

    fun start(scope: CoroutineScope, away: StateFlow<Boolean> = MutableStateFlow(false)) {
        val owner = owner()
        log.info("desktop_update_owner", "owner" to owner, "dir" to image.dir)
        checkPreviousAttempt()
        if (staged == null) return
        if (owner == UpdateOwner.APP) {
            staged.removeLeftovers()
            Runtime.getRuntime().addShutdownHook(thread(start = false, name = "desktop-update-swap") { applyOnExit() })
        } else {
            scope.launch(Dispatchers.IO) { watchInstalledBuild(away) }
        }
    }

    fun restartsUnattended(version: String): Boolean = (owner() == UpdateOwner.SYSTEM || mayApply) &&
        unappliedVersion?.let { !isNewer(version, it) } != true

    fun requestRestart() {
        pressed = true
        restartRequests.trySend(Unit)
    }

    suspend fun relaunch(tray: Boolean): Boolean {
        val version = ready.value ?: return restartSameBuild(tray)
        val setup = setup
        if (staged == null && setup == null) return false
        recordAttempt(version)
        val launched = spawnRetrying(relaunchCommand(image, setup, tray), version)
            ?: setup?.let { launchCopy(it, version, tray) }
        if (launched == null) {
            runCatching { Files.deleteIfExists(attempt) }
            installerBlocked.value = setup != null
            return false
        }
        relauncher = launched
        log.info("desktop_update_restarting", "version" to version, "tray" to tray)
        return true
    }

    private suspend fun restartSameBuild(tray: Boolean): Boolean {
        if (!Files.isExecutable(image.launcher)) return false
        relauncher = spawnRetrying(relaunchCommand(image, null, tray), image.version) ?: return false
        log.info("desktop_restarting", "tray" to tray)
        return true
    }

    // Antivirus scanners hold a freshly downloaded installer for a while, and CreateProcess fails
    // with error=32 until they let go.
    @Suppress("ktlint:standard:max-line-length")
    private suspend fun spawnRetrying(command: List<String>, version: String): Process? {
        var failure: IOException? = null
        repeat(LAUNCH_ATTEMPTS) { i ->
            if (i > 0) delay(launchRetry)
            try {
                return withContext(Dispatchers.IO) { spawn(command) }
            } catch (e: IOException) {
                failure = e
            }
        }
        log.warn(
            "desktop_update_relaunch_failed",
            "version" to version,
            "file" to Path.of(command.first()).fileName,
            "attempts" to LAUNCH_ATTEMPTS,
            cause = failure,
        )
        return null
    }

    private suspend fun launchCopy(setup: Path, version: String, tray: Boolean): Process? {
        val copy = setup.resolveSibling(setup.fileName.toString().replace(SETUP_SUFFIX, "-copy$SETUP_SUFFIX"))
        try {
            withContext(Dispatchers.IO) { Files.copy(setup, copy, StandardCopyOption.REPLACE_EXISTING) }
        } catch (e: IOException) {
            log.warn("desktop_update_installer_copy_failed", "version" to version, cause = e)
            return null
        }
        return spawnRetrying(relaunchCommand(image, copy, tray), version)
    }

    private fun recordAttempt(version: String) {
        try {
            Files.createDirectories(attempt.parent)
            Files.writeString(attempt, version)
        } catch (e: IOException) {
            log.warn("desktop_update_attempt_unrecorded", "version" to version, cause = e)
        }
    }

    private fun checkPreviousAttempt() {
        val version = try {
            if (Files.notExists(attempt)) return
            Files.readString(attempt).trim()
        } catch (e: IOException) {
            log.warn("desktop_update_attempt_unreadable", cause = e)
            return
        }
        if (isNewer(version, image.version)) {
            unappliedVersion = version
            log.error("desktop_update_not_applied", "version" to version, "running" to image.version)
        } else {
            runCatching { Files.deleteIfExists(attempt) }
        }
    }

    internal suspend fun watchInstalledBuild(away: StateFlow<Boolean> = MutableStateFlow(false)) {
        var failure: String? = null
        while (true) {
            away.first { !it }
            try {
                val installed = image.installedVersion()
                failure = null
                if (installed != null && installed != readyVersion.value && isNewer(installed, image.version)) {
                    readyVersion.value = installed
                    log.info("desktop_update_installed", "version" to installed)
                }
            } catch (e: IOException) {
                if (e.toString() != failure) log.warn("desktop_update_installed_unreadable", cause = e)
                failure = e.toString()
            }
            delay(installedBuildCheck)
        }
    }

    companion object {
        internal fun of(log: Logger, downloads: Path, state: Path): DesktopUpdates? {
            val image = AppImage.running() ?: return null
            val home = Path.of(System.getProperty("user.home"))
            return DesktopUpdates(image, { image.owner(home) }, log, downloads, automatic = OffMarker(state.resolve(AUTOMATIC_OFF_FILE)))
        }
    }
}

// Classpath jars open lazily, so a running JVM must never see the new image under its own path:
// the new image waits beside the current one and the directories swap only on the way out.
internal class StagedAppImage(private val image: AppImage, private val log: Logger, private val ready: MutableStateFlow<String?>) : ReleaseInstaller {
    private val lock = Any()
    private var version: String? = null
    private var exiting = false
    private val stagedLauncher get() = image.staged.resolve(APP_IMAGE_ROOT).resolve("bin").resolve(image.launcher.fileName)

    fun removeLeftovers() {
        for (leftover in listOf(image.staged, image.retired)) {
            if (Files.notExists(leftover, NOFOLLOW_LINKS)) continue
            try {
                deleteTree(leftover)
                log.info("desktop_update_leftover_removed", "path" to leftover)
            } catch (e: IOException) {
                log.warn("desktop_update_leftover_failed", "path" to leftover, cause = e)
            }
        }
    }

    override fun install(file: File, version: String) {
        synchronized(lock) {
            if (exiting) return
            this.version = null
            ready.value = null
            deleteTree(image.staged)
        }
        try {
            untarGz(file.toPath(), image.staged)
            if (!Files.isExecutable(stagedLauncher)) throw IOException("archive has no $APP_IMAGE_ROOT/bin/${image.launcher.fileName}")
        } catch (e: IOException) {
            runCatching { deleteTree(image.staged) }
            throw e
        } finally {
            file.delete()
        }
        synchronized(lock) {
            if (exiting) return
            this.version = version
            ready.value = version
        }
        log.info("desktop_update_staged", "version" to version)
    }

    override fun holds(version: String): Boolean = synchronized(lock) { this.version == version && Files.isExecutable(stagedLauncher) }

    fun swap(): Boolean = synchronized(lock) {
        exiting = true
        val version = version ?: return false
        this.version = null
        try {
            Files.move(image.dir, image.retired)
        } catch (e: IOException) {
            log.warn("desktop_update_swap_failed", "version" to version, cause = e)
            return false
        }
        try {
            Files.move(image.staged.resolve(APP_IMAGE_ROOT), image.dir)
        } catch (e: IOException) {
            val rollback = runCatching { Files.move(image.retired, image.dir) }.exceptionOrNull()
            log.warn("desktop_update_swap_failed", "version" to version, cause = e)
            rollback?.let { log.error("desktop_update_rollback_failed", "version" to version, cause = it) }
            return false
        }
        log.info("desktop_update_swapped", "version" to version)
        true
    }
}

@OptIn(ExperimentalPathApi::class)
private fun deleteTree(path: Path) {
    if (Files.exists(path, NOFOLLOW_LINKS)) path.deleteRecursively()
}
