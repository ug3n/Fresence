package app.fresence.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.fresence.client.runtime.Logger
import app.fresence.desktop.ffmpeg.FfmpegClipMaker
import app.fresence.desktop.ffmpeg.ffmpegPhoto
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.ffmpeg.photoScratchFile
import app.fresence.desktop.ffmpeg.toSkiaBitmap
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.osCapabilities
import app.fresence.media.Leases
import app.fresence.media.useValue
import app.fresence.model.ClientError
import app.fresence.model.photoFormat
import app.fresence.model.shell.ShellHost
import app.fresence.protocol.Base64Url
import app.fresence.protocol.HelperApp
import app.fresence.ui.SettingsGroup
import app.fresence.ui.builtinSources
import app.fresence.ui.feedback.FEEDBACK_SCREENSHOT_QUALITY
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.SentReportsFile
import app.fresence.ui.feedback.feedbackScreenshotScale
import app.fresence.ui.feedback.sendFeedback
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.BackgroundSharing
import app.fresence.ui.platform.CityLocator
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.DeviceAccess
import app.fresence.ui.platform.DeviceToggle
import app.fresence.ui.platform.Energy
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.ImageClipboard
import app.fresence.ui.platform.InstalledApp
import app.fresence.ui.platform.InstalledApps
import app.fresence.ui.platform.LogSharing
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.platform.NotificationPrompt
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.ui.platform.ScreenshotSource
import app.fresence.ui.platform.ScrollRestore
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.platform.SelfUpdate
import app.fresence.ui.platform.ShakeToReport
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.ui.platform.Sharing
import app.fresence.ui.platform.StagedUpdate
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.picture_unreadable
import app.fresence.ui.room.SeenMediaFile
import app.fresence.ui.season.activeSeason
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.theme.RepaintFade
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.DeviceKind
import fresence.content.v1.PhotoMime
import io.sentry.Sentry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.datatransfer.Transferable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import org.jetbrains.skia.Color as SkiaColor
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Surface as SkiaSurface

internal const val APP_DIR = "fresence"
internal const val CONFIG_FILE = "config.json"
internal val PHOTO_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
private const val SENT_REPORTS_FILE = "desktop-feedback.json"
private const val SEEN_MEDIA_FILE = "desktop-seen-media.json"
private const val TELEGRAM_URI = "tg://"
private const val SHARED_LOG_FILE = "fresence-log.txt"
private const val LICENSES_RESOURCE = "/aboutlibraries.json"
private val INTERNET_PROBES = listOf(
    InternetProbe("http://connectivitycheck.gstatic.com/generate_204") { it.code == HttpURLConnection.HTTP_NO_CONTENT },
    InternetProbe("http://www.msftconnecttest.com/connecttest.txt") {
        it.code == HttpURLConnection.HTTP_OK && it.body.string() == "Microsoft Connect Test"
    },
)
private val INTERNET_PROBE_TIMEOUT = 3.seconds
private val INTERNET_PROBE_INTERVAL = 10.seconds
private val DAY_CHECK = 1.hours

class DesktopPlatform(
    private val agentApps: suspend () -> List<HelperApp> = { emptyList() },
    canSelfUpdate: Boolean = true,
    private val updates: DesktopUpdates? = null,
    private val autostart: Autostart? = null,
    private val logFile: LogFile? = null,
    private val log: Logger = ProcessLog,
    private val cursorShakeOff: Path? = null,
    private val probing: Flow<Boolean> = flowOf(true),
    private val slowFrames: SlowFrames? = null,
    internal val http: OkHttpClient = OkHttpClient(),
    override val crashReports: DeviceToggle? = null,
    override val coverLookup: DeviceToggle? = null,
    override val shellHost: ShellHost? = null,
    override val accessories: Accessories? = null,
    internal val clipboard: () -> Transferable? = ::clipboardContents,
    reports: LogReports = LogReports { Clock.System.now() },
    private val ui: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
) : Platform {
    private val cursorShakeSetting = OffMarker(cursorShakeOff)
    override val appOnly = emptySet<AppOnly>()
    override val seasonDate = System.getProperty("fresence.season-date")?.let(LocalDate::parse)

    override val shakeToReport: ShakeToReport = object : ShakeToReport {
        override val enabled: StateFlow<Boolean> = cursorShakeSetting.enabled
        override val trigger = ShakeTrigger.Cursor

        override fun set(enabled: Boolean) = cursorShakeSetting.set(enabled)
    }

    override val automaticUpdates: DeviceToggle? = updates?.automatic.takeIf { canSelfUpdate }
    override val notificationPrompt: NotificationPrompt? = null

    override val selfUpdate: SelfUpdate? = if (canSelfUpdate) {
        object : SelfUpdate {
            override val staged: StagedUpdate? = updates?.let { staging ->
                object : StagedUpdate {
                    override val ready = staging.ready
                    override val installerBlocked = staging.blocked

                    override fun restart() {
                        staging.requestRestart()
                    }

                    override fun showInstaller() {
                        val installer = staging.installer ?: return
                        try {
                            revealFile(installer)
                        } catch (e: IOException) {
                            log.warn("desktop_update_installer_reveal_failed", cause = e)
                        }
                    }
                }
            }
        }
    } else {
        null
    }

    override val deviceKind: DeviceKind get() = ThisDevice.kind
    override val builtinSources by lazy { deviceKind.builtinSources() }
    override val commandShell = osCapabilities.shell.kind
    override val deviceName: String? get() = ThisDevice.name
    override val osName = HostOs.current.label
    override val detectsDnd = false
    override val privacyRequests: Flow<Unit>? = null
    override val hasHover = true
    override val hasShortcuts = true
    private val probeClient = http.newBuilder()
        .connectTimeout(INTERNET_PROBE_TIMEOUT.toJavaDuration())
        .readTimeout(INTERNET_PROBE_TIMEOUT.toJavaDuration())
        .followRedirects(false)
        .build()
    override val deviceOnline: Flow<Boolean> = probedWhile(probing, INTERNET_PROBE_INTERVAL) { internetReachable(probeClient) }

    override val qrScanner: QrScanner? = null
    override val stillCamera: StillCamera? = null
    override val copiedLink: Flow<Boolean>? = null
    override val photoSources: PhotoSources = object : PhotoSources {
        override val sources = listOf(PhotoSource.FILE)

        override suspend fun pick(source: PhotoSource): String? = withContext(Dispatchers.IO) { chooseFile("Choose a photo", PHOTO_EXTENSIONS)?.absolutePath }

        override suspend fun decode(source: BufferedSource): ImageBitmap =
            withContext(Dispatchers.IO) { requireNotNull(decodedImage(source.readByteArray())) { "photo_unreadable" } }
    }
    override val clipRecorder: ClipRecorder? = null
    override val clipMaker: ClipMaker = FfmpegClipMaker
    private val taken = Channel<TakenMedia>(Channel.UNLIMITED)
    private var claimant: ((TakenMedia) -> Unit)? = null
    private val fieldIntake = MediaIntake(reports, "field", http)
    override val mediaPicker: MediaPicker = object : MediaPicker {
        override val takesDrops = osCapabilities.takesDrops()
        override val taken: Flow<TakenMedia> = this@DesktopPlatform.taken.receiveAsFlow()
        override val recovered: Flow<TakenMedia> = emptyFlow()

        @Suppress("ktlint:standard:max-line-length")
        override suspend fun pick(): TakenMedia? = withContext(Dispatchers.IO) {
            chooseFile("Choose a photo or video", PHOTO_EXTENSIONS + CLIP_SOURCE_EXTENSIONS)?.let(::pickedMedia)
        }

        override suspend fun readPicture(path: String, atMost: Int): ByteArray? = withContext(Dispatchers.IO) {
            pictureBytes(File(path), atMost)
        }

        override fun paste(into: (TakenMedia) -> Unit): Boolean {
            val contents = try {
                clipboard()?.takeIf(::fieldTakes)
            } catch (e: Exception) {
                ProcessLog.info("field_paste_unreadable", cause = e)
                null
            } ?: return false
            ui.launch {
                var media: List<TakenMedia> = listOf(TakenMedia.Rejected(Res.string.picture_unreadable))
                try {
                    media = withContext(Dispatchers.IO) { fieldMedia(contents) }
                } finally {
                    media.forEach(into)
                }
            }
            return true
        }

        override fun claim(field: (TakenMedia) -> Unit): () -> Unit {
            claimant = field
            return { if (claimant === field) claimant = null }
        }
    }

    private suspend fun fieldMedia(contents: Transferable) = when (val read = fieldIntake.read(IntakeWay.PASTE) { contents }) {
        is Intake.Found -> listOf(read.media) + read.rest
        is Intake.Unconverted -> fieldIntake.converted(IntakeWay.PASTE, read).toList()
        is Intake.Missing -> listOf(TakenMedia.Rejected(read.notice))
        is Intake.Linked -> listOf(TakenMedia.Rejected(IntakeWay.PASTE.missing))
    }

    internal fun take(media: TakenMedia) {
        taken.trySend(media)
    }

    internal val fieldOpen get() = claimant != null

    internal fun windowTaker(): (TakenMedia) -> Unit = claimant ?: ::take

    override val installedApps: InstalledApps = object : InstalledApps {
        override suspend fun list(): List<InstalledApp> {
            val apps = try {
                agentApps()
            } catch (_: IOException) {
                emptyList()
            }
            return withContext(Dispatchers.Default) {
                apps.map { InstalledApp(it.id, it.label, it.icon?.let(::appIcon)) }
            }
        }
    }
    override val sharing: Sharing? = null
    override val fileSaver: FileSaver = object : FileSaver {
        override suspend fun save(name: String, mime: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
            val target = chooseTarget("Save to a file", name) ?: return@withContext true
            try {
                target.writeBytes(bytes)
                true
            } catch (e: IOException) {
                log.warn("file_save_failed", cause = e)
                false
            }
        }
    }
    override val imageClipboard: ImageClipboard = object : ImageClipboard {
        override fun copy(image: ImageBitmap) = copyToClipboard(image.toAwtImage())
    }
    override val mediaShare: MediaShare = object : MediaShare {
        override val copies = true

        override suspend fun share(file: String, mime: String): MediaShared = withContext(Dispatchers.IO) {
            val source = File(file)
            if (mime.startsWith("video/")) {
                copyToClipboard(source)
            } else {
                imageClipboard.copy(requireNotNull(decodedImage(source)) { "photo_undecodable" })
            }
            runCatching { BrowserUriHandler.openUri(TELEGRAM_URI) }
            MediaShared.COPIED
        }
    }
    override val haptics: HapticEngine? = null
    override val energy: Energy? = null
    override val cityLocator: CityLocator? = null
    override val deviceAccess: DeviceAccess? = null
    override val homeWidgets: HomeWidgets? = null
    override val appIcons: AppIcons? = null
    override val backgroundSharing: BackgroundSharing? = null

    fun appIcon(seasonOff: Flow<Boolean>): Flow<AppIcon> = combine(seasonOff.distinctUntilChanged(), days()) { off, today ->
        activeSeason(seasonDate ?: today)?.takeUnless { off }?.icon ?: AppIcon.RINGS
    }.distinctUntilChanged()

    private fun days(): Flow<LocalDate> = flow {
        while (true) {
            emit(Clock.System.todayIn(TimeZone.currentSystemDefault()))
            delay(DAY_CHECK)
        }
    }.distinctUntilChanged()

    override val feedback: FeedbackChannel? get() = if (Sentry.isEnabled()) sentryChannel else null

    private val sentryChannel = object : FeedbackChannel {
        override suspend fun send(report: FeedbackReport): String = withContext(Dispatchers.IO) {
            sendFeedback(report, if (report.attachLog) logSharing?.logs() else null, report.screenshot?.let(::screenshotJpeg))
        }
    }

    override val logSharing: LogSharing? get() = if (logFile != null) fileLogs else null

    private val fileLogs = object : LogSharing {
        override suspend fun logs(): String = withContext(Dispatchers.IO) {
            val file = logFile ?: return@withContext ""
            ByteArrayOutputStream().also(file::export).toString(Charsets.UTF_8)
        }

        override suspend fun share(description: String) {
            val shared = userCacheDir().resolve(APP_DIR).resolve(SHARED_LOG_FILE)
            val log = logs()
            withContext(Dispatchers.IO) {
                Files.createDirectories(shared.parent)
                Files.writeString(shared, log)
                revealFile(shared)
            }
        }
    }

    override fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        log.error(event, *fields, cause = cause)
    }

    override fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        log.warn(event, *fields, cause = cause)
    }

    override val scrollRestore: ScrollRestore? = null

    override fun markFrameState(key: String, value: String?) {
        slowFrames?.mark(key, value)
    }

    override val screenshots: ScreenshotSource = object : ScreenshotSource {
        override suspend fun pick(): ImageBitmap? = withContext(Dispatchers.IO) {
            chooseFile("Choose a screenshot", PHOTO_EXTENSIONS)?.let { decodedImage(it) ?: throw ClientError.Failed("photo_unreadable") }
        }

        override fun pasted(): ImageBitmap? = runCatching { clipboardContents()?.let(::photoOf) }.getOrNull()?.let { decodedImage(File(it)) }
    }

    override val sentReports: SentReports by lazy {
        SentReportsFile(configPath().resolveSibling(SENT_REPORTS_FILE)) { ProcessLog.error("feedback_reports_read_failed", cause = it) }
    }

    override val seenMedia: SeenMedia by lazy {
        SeenMediaFile(
            configPath().resolveSibling(SEEN_MEDIA_FILE),
            { ProcessLog.error("seen_media_read_failed", cause = it) },
        ) { ProcessLog.warn("seen_media_write_failed", cause = it) }
    }

    override fun takeCrashedLastRun(): Boolean = Sentry.isEnabled() && Sentry.isCrashedLastRun() == true

    val accentFade = RepaintFade()
    private val accent = MutableStateFlow<Color?>(null)

    suspend fun followAccent() = osCapabilities.accent.colors().collect {
        if (it != accent.value) accentFade.cover()
        accent.value = it
    }

    override val dynamicColors: DynamicColors = object : DynamicColors {
        @Composable
        override fun scheme(dark: Boolean): ColorScheme? {
            val seed by accent.collectAsState()
            return seed?.let { remember(it, dark) { dynamicColorScheme(seedColor = it, isDark = dark) } }
        }
    }

    override suspend fun openSourceLicenses(): String? = withContext(Dispatchers.IO) {
        DesktopPlatform::class.java.getResource(LICENSES_RESOURCE)?.readText()
    }

    @Composable
    override fun DeviceSettings(title: String) {
        autostart?.let { SettingsGroup(title) { AutostartRows(it) } }
    }
}

/** On unless [off] exists. */
internal class OffMarker(private val off: Path?) : DeviceToggle {
    private val state = MutableStateFlow(off?.let(Files::exists) != true)

    override val enabled: StateFlow<Boolean> = state

    override fun set(enabled: Boolean) {
        off?.let {
            if (enabled) {
                Files.deleteIfExists(it)
            } else if (!Files.exists(it)) {
                Files.createDirectories(it.parent)
                Files.createFile(it)
            }
        }
        state.value = enabled
    }
}

internal object ThisDevice {
    val name: String? by lazy { hostName() }
    val kind: DeviceKind by lazy { systemMetrics().deviceKind() }
}

internal interface MachineInfo {
    fun hostName(): String?

    fun model(): String?
}

internal fun hostName(): String? = runCatching { osCapabilities.machine.hostName() }.getOrNull()?.takeIf { it.isNotBlank() }

@OptIn(ExperimentalCoroutinesApi::class)
internal fun probedWhile(active: Flow<Boolean>, interval: Duration, probe: suspend () -> Boolean): Flow<Boolean> =
    active.distinctUntilChanged().transformLatest { on ->
        while (on) {
            emit(probe())
            delay(interval)
        }
    }

private class InternetProbe(val url: String, val answered: (Response) -> Boolean)

private suspend fun internetReachable(http: OkHttpClient): Boolean = withContext(Dispatchers.IO) {
    INTERNET_PROBES.any { it.passes(http) }
}

private fun InternetProbe.passes(http: OkHttpClient): Boolean = try {
    http.newCall(Request.Builder().url(url).build()).execute().use(answered)
} catch (_: IOException) {
    false
}

// Windows ignores a FilenameFilter; a pattern in the name box is what narrows its list.
internal fun typePattern(host: HostOs, extensions: Set<String>): String? = extensions.joinToString(";") { "*.$it" }.takeIf { host == HostOs.WINDOWS }

internal fun firstFolder(host: HostOs, home: File, usual: String = "Pictures"): String? =
    (File(home, usual).takeIf { it.isDirectory } ?: home).path.takeIf { host == HostOs.WINDOWS }

private fun fileDialog(title: String, mode: Int, usual: String = "Pictures"): FileDialog {
    val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow.takeIf { HostOs.current == HostOs.WINDOWS }
    return FileDialog(owner as? Frame, title, mode).apply { directory = firstFolder(HostOs.current, File(System.getProperty("user.home")), usual) }
}

private fun chooseTarget(title: String, name: String): File? {
    val dialog = fileDialog(title, FileDialog.SAVE, "Documents")
    dialog.file = name
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return File(dialog.directory, file)
}

private fun chooseFile(title: String, extensions: Set<String>): File? {
    val dialog = fileDialog(title, FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
    dialog.file = typePattern(HostOs.current, extensions)
    dialog.isVisible = true
    val file = dialog.file ?: return null
    return File(dialog.directory, file)
}

internal fun decodedImage(file: File): ImageBitmap? = runCatching {
    val bytes = file.readBytes()
    if (photoFormat(bytes)?.mime == PhotoMime.PHOTO_MIME_AVIF) {
        ffmpegPhoto(file)?.toSkiaBitmap()?.use { SkiaImage.makeFromBitmap(it).toComposeImageBitmap() }
    } else {
        Leases.image(bytes).useValue { it.toComposeImageBitmap() }
    }
}.getOrNull()

internal fun decodedImage(bytes: ByteArray, workFile: () -> File = ::photoScratchFile): ImageBitmap? {
    if (photoFormat(bytes)?.mime != PhotoMime.PHOTO_MIME_AVIF) return runCatching { Leases.image(bytes).useValue { it.toComposeImageBitmap() } }.getOrNull()
    val file = workFile()
    try {
        file.writeBytes(bytes)
        return decodedImage(file)
    } finally {
        file.delete()
    }
}

internal fun screenshotJpeg(screenshot: ImageBitmap): ByteArray = SkiaImage.makeFromBitmap(screenshot.asSkiaBitmap()).use { source ->
    val scale = feedbackScreenshotScale(source.width, source.height)
    val width = (source.width * scale).roundToInt()
    val height = (source.height * scale).roundToInt()
    SkiaSurface.makeRasterN32Premul(width, height).use { surface ->
        surface.canvas.clear(SkiaColor.WHITE)
        surface.canvas.drawImageRect(
            source,
            Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
            Rect.makeWH(width.toFloat(), height.toFloat()),
            SamplingMode.LINEAR,
            null,
            true,
        )
        surface.makeImageSnapshot().use { snapshot ->
            requireNotNull(snapshot.encodeToData(EncodedImageFormat.JPEG, FEEDBACK_SCREENSHOT_QUALITY)).use { it.bytes }
        }
    }
}

private fun revealFile(file: Path) {
    ProcessBuilder(osCapabilities.revealCommand(file)).start()
}

private fun appIcon(png: String): ImageBitmap? = runCatching { Leases.image(Base64Url.decode(png)).useValue { it.toComposeImageBitmap() } }.getOrNull()
