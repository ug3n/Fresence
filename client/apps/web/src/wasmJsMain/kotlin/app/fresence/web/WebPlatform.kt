package app.fresence.web

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.fresence.model.shell.ShellHost
import app.fresence.ui.builtinSources
import app.fresence.ui.platform.Accessories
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
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.ImageClipboard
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
import app.fresence.ui.platform.Sharing
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.report.SentReports
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.HapticEngine
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.materialkolor.material3.dynamicColorScheme as seededColorScheme

private val DemoSeed = Color(0xFF8F79D9)

private val browserShare = object : MediaShare {
    override suspend fun share(file: String, mime: String): MediaShared {
        val video = mime.startsWith("video/")
        if (!video && imageClipboardSupported()) {
            copyLocalImage(file)
            return MediaShared.COPIED
        }
        val kind = if (video) "clip" else "photo"
        downloadLocalFile(file, "fresence-$kind.${mime.substringAfter('/')}")
        return MediaShared.SAVED
    }
}

class WebPlatform : Platform {
    override val builtinSources: List<String> = DeviceKind.DEVICE_KIND_LAPTOP.builtinSources()
    override val seasonDate: kotlinx.datetime.LocalDate? = null
    override val appOnly = if (filming) emptySet() else AppOnly.entries.toSet()
    override val commandShell: CommandShell? = CommandShell.SH.takeIf { filming }
    override val deviceName: String? = null
    override val deviceKind = DeviceKind.DEVICE_KIND_UNSPECIFIED
    override val osName: String? = null
    override val detectsDnd = false
    override val hasHover = !coarsePointer
    override val hasShortcuts = false
    override val shellHost: ShellHost? = null
    override val deviceOnline: Flow<Boolean> = flowOf(true)
    override val privacyRequests: Flow<Unit>? = null

    override val qrScanner: QrScanner? = null
    override val stillCamera: StillCamera? = null
    override val copiedLink: Flow<Boolean>? = null

    override val photoSources: PhotoSources = object : PhotoSources {
        override val sources = if (coarsePointer) listOf(PhotoSource.CAMERA, PhotoSource.GALLERY) else listOf(PhotoSource.FILE)

        override suspend fun pick(source: PhotoSource): String? = pickLocalFile("image/*", capture = "environment".takeIf { source == PhotoSource.CAMERA })
    }

    override val clipRecorder: ClipRecorder? =
        WebClipRecorder.takeIfSupported().takeIf { coarsePointer } ?: WebClipRecorder.locked().takeUnless { filming }
    override val clipMaker: ClipMaker? = null
    override val mediaPicker: MediaPicker? = null
    override val installedApps: InstalledApps? = null
    override val selfUpdate: SelfUpdate? = null
    override val sharing: Sharing? = null
    override val imageClipboard: ImageClipboard? = null
    override val fileSaver: FileSaver? = null
    override val mediaShare: MediaShare? = if (filming) null else browserShare
    override val haptics: HapticEngine? = WebHaptics.takeIfSupported()
    override val feedback: FeedbackChannel? = null
    override val logSharing: LogSharing? = null
    override val screenshots: ScreenshotSource? = null
    override val shakeToReport: ShakeToReport? = null
    override val deviceAccess: DeviceAccess? = null
    override val energy: Energy? = null
    override val cityLocator: CityLocator? = null
    override val accessories: Accessories? = null
    override val sentReports: SentReports? = null
    override val seenMedia: SeenMedia? = null
    override val homeWidgets: HomeWidgets? = null
    override val appIcons: AppIcons? = null
    override val backgroundSharing: BackgroundSharing? = null
    override val crashReports: DeviceToggle? = null
    override val coverLookup: DeviceToggle? = null
    override val automaticUpdates: DeviceToggle? = null
    override val notificationPrompt: NotificationPrompt? = null

    override fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun markFrameState(key: String, value: String?) = Unit

    override val scrollRestore: ScrollRestore? = null

    override fun takeCrashedLastRun(): Boolean = false

    override suspend fun openSourceLicenses(): String = fetchText("aboutlibraries.json")

    @Composable
    override fun DeviceSettings(title: String) {}

    override val dynamicColors: DynamicColors = object : DynamicColors {
        @Composable
        override fun scheme(dark: Boolean): ColorScheme = seededColorScheme(seedColor = DemoSeed, isDark = true)
    }
}
