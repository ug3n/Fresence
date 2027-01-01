package app.fresence

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import app.fresence.card.tile.HealthSources
import app.fresence.devreport.ReportState
import app.fresence.model.RoomId
import app.fresence.model.shell.ShellHost
import app.fresence.platform.clip.GalleryClipMaker
import app.fresence.platform.collect.AndroidAccessories
import app.fresence.platform.collect.isGame
import app.fresence.platform.copiedLinks
import app.fresence.platform.fileProviderAuthority
import app.fresence.platform.haptic.accelerometerSamples
import app.fresence.platform.location.AndroidCityLocator
import app.fresence.platform.newOutgoingFile
import app.fresence.platform.perf.SlowFrames
import app.fresence.platform.photo.PhotoPicker
import app.fresence.platform.photo.ResultLauncher
import app.fresence.platform.photo.Waiting
import app.fresence.platform.photo.decodeUpright
import app.fresence.platform.photo.uprightImage
import app.fresence.platform.qr.InlineQrScanner
import app.fresence.platform.qr.ScanQr
import app.fresence.platform.settings.AndroidNotificationPrompt
import app.fresence.platform.settings.hasCameraHardware
import app.fresence.platform.settings.openAppBatteryUsage
import app.fresence.platform.settings.openAppDetails
import app.fresence.platform.settings.openBatteryExemptionRequest
import app.fresence.platform.settings.rationaleShown
import app.fresence.platform.settings.readEnergyUsage
import app.fresence.platform.still.CameraStillCamera
import app.fresence.ui.builtinSources
import app.fresence.ui.feedback.FEEDBACK_SCREENSHOT_QUALITY
import app.fresence.ui.feedback.feedbackScreenshotScale
import app.fresence.ui.feedback.sendFeedback
import app.fresence.ui.platform.Accessories
import app.fresence.ui.platform.AppCategory
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.BackgroundSharing
import app.fresence.ui.platform.CityLocator
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.CommandShell
import app.fresence.ui.platform.DeviceAccess
import app.fresence.ui.platform.DeviceToggle
import app.fresence.ui.platform.Energy
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.FileSaver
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
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.HapticEngine
import app.fresence.widget.AndroidHomeWidgets
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.BufferedSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import app.fresence.platform.settings.DeviceSettings as AndroidDeviceSettings
import app.fresence.platform.settings.rememberAccess as rememberDeviceAccess

private const val APP_ICON_PX = 96
private const val SHARE_PREFIX = "ticket"
private const val SHARE_SUFFIX = ".png"
private const val MEDIA_SHARE_PREFIX = "post"
private val MEDIA_SHARE_SUFFIXES = mapOf("image/jpeg" to ".jpg", "image/webp" to ".webp", "image/avif" to ".avif", "video/mp4" to ".mp4")
private const val LOG_PREFIX = "fresence-log-"
private const val LOG_SUFFIX = ".txt"
internal const val LOG_PREFS = "logs"
private const val SHAKE_TO_REPORT = "shake_to_report"
private const val PICKED_SCREENSHOT_MAX_SIDE = 2048
private val documentAsks = Waiting<ActivityResult>()

class AndroidPlatform(
    private val app: FresenceApplication,
    activity: ComponentActivity? = null,
    private val slowFrames: SlowFrames? = null,
    override val privacyRequests: Flow<Unit>? = null,
) : Platform {
    internal val context: Context = app
    private val hasCamera = hasCameraHardware(context)
    private val photos = activity?.let { PhotoPicker(it, app.log) }
    private val demoPick = activity?.let { demoPick(app, it.intent) }
    override val appOnly = emptySet<AppOnly>()
    override val seasonDate = activity?.let { demoSeasonDate(it.intent) }
    private val restore = activity?.let { demoRestore(it.intent) }.orEmpty()
    private var scrollRestored = false
    private val qrLauncher = activity?.let { ResultLauncher(it, ScanQr()) }
    override val builtinSources = DeviceKind.DEVICE_KIND_PHONE.builtinSources()
        .filter { BuildConfig.HEALTH_ACCESS || it !in HealthSources }
    override val detectsDnd = true
    override val commandShell: CommandShell? = null
    override val osName = "Android"
    override val hasHover = false
    override val hasShortcuts = false
    override val shellHost: ShellHost? = null
    override val selfUpdate: SelfUpdate? = if (app.canSelfUpdate) {
        object : SelfUpdate {
            override val staged: StagedUpdate? = null
        }
    } else {
        null
    }
    override val homeWidgets = AndroidHomeWidgets(context, activity?.lifecycle)
    override val notificationPrompt: NotificationPrompt? = activity?.let { host ->
        val launcher = ResultLauncher(host, RequestPermission())
        AndroidNotificationPrompt(host, host::rationaleShown) { launcher.launch(it) }
    }
    override val appIcons: AppIcons? = activity?.let { AndroidAppIcons(it, app.log) }
    override val backgroundSharing: BackgroundSharing = app.backgroundSharing
    override val crashReports: DeviceToggle get() = app.reportConsent
    override val coverLookup: DeviceToggle? = null
    override val automaticUpdates: DeviceToggle? get() = app.automaticUpdates.takeIf { app.canSelfUpdate }

    override val deviceOnline: Flow<Boolean> = app.deviceOnline

    override val photoSources: PhotoSources? = photos?.let { picker ->
        object : PhotoSources {
            override val sources = if (hasCamera) listOf(PhotoSource.CAMERA, PhotoSource.GALLERY) else listOf(PhotoSource.GALLERY)

            override suspend fun pick(source: PhotoSource): String? = when (source) {
                PhotoSource.CAMERA -> picker.takePhoto()
                PhotoSource.GALLERY -> picker.pickFromGallery()
                PhotoSource.FILE -> null
            }?.path

            override suspend fun decode(source: BufferedSource): ImageBitmap = withContext(app.dispatchers.io) { uprightImage(source.readByteArray()) }

            override suspend fun decode(source: BufferedSource, cover: Int): ImageBitmap =
                withContext(app.dispatchers.io) { uprightImage(source.readByteArray(), cover) }
        }
    }

    override val mediaPicker: MediaPicker? = photos?.let { picker ->
        object : MediaPicker {
            override val takesDrops = false
            override val taken: Flow<TakenMedia> = emptyFlow()
            override val recovered: Flow<TakenMedia> = picker.recoveredMedia

            override suspend fun pick(): TakenMedia? = demoPick?.invoke() ?: picker.pickPhotoOrVideo()
        }
    }

    override val clipRecorder: ClipRecorder? = activity?.takeIf { hasCamera }?.let { host -> app.clipRecorder.also { it.attach(host) } }

    override val stillCamera: StillCamera? = clipRecorder?.let { CameraStillCamera(context, it, app.log) }

    override val clipMaker: ClipMaker? = photos?.let { GalleryClipMaker(context, app.log) }

    override val cityLocator: CityLocator? = activity?.let { AndroidCityLocator(it, app.dispatchers.io) }

    override val accessories: Accessories? = activity?.let { AndroidAccessories(it, app.collector.accessories, app.dispatchers.io) }

    override val screenshots: ScreenshotSource? = photos?.let { picker ->
        object : ScreenshotSource {
            override suspend fun pick(): ImageBitmap? {
                val picked = picker.pickFromGallery() ?: return null
                return withContext(Dispatchers.IO) {
                    try {
                        decodeUpright(picked.readBytes(), PICKED_SCREENSHOT_MAX_SIDE)?.asImageBitmap()
                    } finally {
                        picked.delete()
                    }
                }
            }

            override fun pasted(): ImageBitmap? = null
        }
    }

    override val installedApps: InstalledApps = object : InstalledApps {
        private val loading = Mutex()
        private var cached: List<InstalledApp>? = null
        private var cachedAt = 0

        override suspend fun list(): List<InstalledApp> = withContext(Dispatchers.IO) {
            loading.withLock {
                val packages = context.packageManager
                cached?.takeIf { packages.getChangedPackages(cachedAt) == null } ?: run {
                    val at = packages.getChangedPackages(0)?.sequenceNumber ?: 0
                    load(packages).also {
                        cached = it
                        cachedAt = at
                    }
                }
            }
        }

        @Suppress("ktlint:standard:max-line-length")
        private fun load(packages: PackageManager): List<InstalledApp> {
            val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            return packages.queryIntentActivities(launchable, 0)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != context.packageName }
                .map {
                    val info = it.activityInfo
                    InstalledApp(
                        info.packageName,
                        it.loadLabel(packages).toString(),
                        it.loadIcon(packages).toBitmap(APP_ICON_PX, APP_ICON_PX).asImageBitmap(),
                        info.applicationInfo.appCategory(),
                    )
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    override val copiedLink: Flow<Boolean>? = activity?.let(::copiedLinks)

    override val qrScanner: QrScanner? = qrLauncher?.let { launcher ->
        object : QrScanner {
            override suspend fun scan(): String? = launcher.launch(Unit)

            @Composable
            override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = InlineQrScanner(onText, onUnavailable, modifier)
        }
    }

    override val deviceName: String get() = context.deviceName()
    override val deviceKind: DeviceKind get() = context.deviceKind()

    override val haptics: HapticEngine get() = app.haptics

    override val sharing: Sharing = object : Sharing {
        override suspend fun share(text: String, image: ImageBitmap) = withContext(Dispatchers.IO) {
            val file = newOutgoingFile(context, SHARE_PREFIX, SHARE_SUFFIX)
            file.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            sendFile(file, "image/png", text)
        }

        override fun share(text: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override val imageClipboard: ImageClipboard? = null

    override val fileSaver: FileSaver? = activity?.let { host ->
        val dialog = ResultLauncher(host, StartActivityForResult(), documentAsks)
        object : FileSaver {
            override suspend fun save(name: String, mime: String, bytes: ByteArray): Boolean {
                val ask = Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime)
                    .putExtra(Intent.EXTRA_TITLE, name)
                val chosen = try {
                    dialog.launch(ask).data?.data
                } catch (e: ActivityNotFoundException) {
                    app.log.warn("file_save_unavailable", cause = e)
                    return false
                }
                return chosen == null || withContext(app.dispatchers.io) { write(chosen, bytes) }
            }
        }
    }

    private fun write(target: Uri, bytes: ByteArray): Boolean = try {
        context.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) } != null
    } catch (e: IOException) {
        app.log.warn("file_save_failed", cause = e)
        false
    } catch (e: SecurityException) {
        app.log.warn("file_save_failed", cause = e)
        false
    }

    override val mediaShare: MediaShare = object : MediaShare {
        override suspend fun share(file: String, mime: String): MediaShared = withContext(Dispatchers.IO) {
            val copy = newOutgoingFile(context, MEDIA_SHARE_PREFIX, MEDIA_SHARE_SUFFIXES.getValue(mime))
            File(file).copyTo(copy, overwrite = true)
            sendFile(copy, mime, null)
            MediaShared.SENT
        }
    }

    override val logSharing: LogSharing = object : LogSharing {
        override suspend fun logs(): String = withContext(Dispatchers.IO) {
            ByteArrayOutputStream().also { app.logs.export(it) }.toString(Charsets.UTF_8.name())
        }

        override suspend fun share(description: String) = withContext(Dispatchers.IO) {
            val file = newOutgoingFile(context, LOG_PREFIX, LOG_SUFFIX)
            file.outputStream().use { app.logs.export(it) }
            sendFile(file, "text/plain", description.ifBlank { null })
        }
    }

    override val feedback: FeedbackChannel? = if (BuildConfig.REPORT_CRASHES) {
        object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport): String = withContext(Dispatchers.IO) {
                sendFeedback(report, if (report.attachLog) logSharing.logs() else null, report.screenshot?.let(::screenshotJpeg))
            }
        }
    } else {
        DevReport.channel(app, logSharing::logs, ::screenshotJpeg)
    }

    override fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = app.log.error(event, *fields, cause = cause)

    override fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = app.log.warn(event, *fields, cause = cause)

    override val scrollRestore: ScrollRestore? = restore[ReportState.SCROLL]?.toIntOrNull()?.let { scroll ->
        object : ScrollRestore {
            override fun take(room: RoomId): Int? {
                if (scrollRestored || restore[ReportState.ROOM] != room.bytes.hex()) return null
                scrollRestored = true
                return scroll
            }
        }
    }

    override fun markFrameState(key: String, value: String?) {
        slowFrames?.mark(key, value)
    }

    override val sentReports: SentReports get() = app.sentReports

    override val seenMedia: SeenMedia get() = app.seenMedia

    override fun takeCrashedLastRun(): Boolean = app.takeCrashedLastRun()

    override suspend fun openSourceLicenses(): String = withContext(Dispatchers.IO) {
        context.resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
    }

    private val logPrefs = context.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)

    private val shakeSetting = MutableStateFlow(logPrefs.getBoolean(SHAKE_TO_REPORT, false))

    private val hasAccelerometer = context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER)

    init {
        DevReport.listenForReportRequests(context) { shakeSetting.value = true }
    }

    override val shakeToReport: ShakeToReport? = if (hasAccelerometer) {
        object : ShakeToReport {
            override val enabled: StateFlow<Boolean> = shakeSetting
            override val trigger = ShakeTrigger.Device { latency ->
                merge(accelerometerSamples(context, latency, SensorManager.SENSOR_DELAY_GAME), DevReport.requestedShakes)
            }

            override fun set(enabled: Boolean) {
                logPrefs.edit().putBoolean(SHAKE_TO_REPORT, enabled).apply()
                shakeSetting.value = enabled
            }
        }
    } else {
        null
    }

    private fun screenshotJpeg(screenshot: ImageBitmap): ByteArray {
        val source = screenshot.asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
        val scale = feedbackScreenshotScale(source.width, source.height)
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).toInt(), (source.height * scale).toInt(), true) else source
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, FEEDBACK_SCREENSHOT_QUALITY, it) }.toByteArray()
    }

    private fun sendFile(file: File, mime: String, text: String?) {
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(chooser)
    }

    @Composable
    override fun DeviceSettings(title: String) = AndroidDeviceSettings(title)

    override val deviceAccess: DeviceAccess = object : DeviceAccess {
        @Composable
        override fun remember() = rememberDeviceAccess()
    }

    override val energy: Energy = object : Energy {
        override fun usage() = readEnergyUsage(context)

        override fun requestUnrestrictedBattery() = openBatteryExemptionRequest(context)

        override fun openVendorAutostart() = openAppDetails(context)

        override fun openBatteryUsage() = openAppBatteryUsage(context)
    }

    override val dynamicColors: DynamicColors? = if (BuildConfig.NEUTRAL_COLORS) {
        null
    } else {
        object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean): ColorScheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
    }
}

internal fun Context.deviceName(): String = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

private const val TABLET_MIN_WIDTH_DP = 600

internal fun Context.deviceKind(): DeviceKind =
    if (resources.configuration.smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP) DeviceKind.DEVICE_KIND_TABLET else DeviceKind.DEVICE_KIND_PHONE

private fun ApplicationInfo.appCategory(): AppCategory = when {
    isGame() -> AppCategory.GAMES
    category == ApplicationInfo.CATEGORY_SOCIAL -> AppCategory.SOCIAL
    category == ApplicationInfo.CATEGORY_VIDEO -> AppCategory.VIDEO
    category == ApplicationInfo.CATEGORY_AUDIO -> AppCategory.AUDIO
    category == ApplicationInfo.CATEGORY_IMAGE -> AppCategory.IMAGE
    category == ApplicationInfo.CATEGORY_NEWS -> AppCategory.NEWS
    category == ApplicationInfo.CATEGORY_MAPS -> AppCategory.MAPS
    category == ApplicationInfo.CATEGORY_PRODUCTIVITY -> AppCategory.PRODUCTIVITY
    else -> AppCategory.OTHER
}
