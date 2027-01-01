package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import app.fresence.model.shell.ShellHost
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
import app.fresence.ui.platform.NotificationPrompt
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
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import fresence.content.v1.DeviceKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.assertTrue

open class BarePlatform(override val builtinSources: List<String> = emptyList()) : Platform {
    override val appOnly: Set<AppOnly> = emptySet()
    override val seasonDate: kotlinx.datetime.LocalDate? = kotlinx.datetime.LocalDate(2026, 6, 15)
    override val commandShell: CommandShell? = null
    override val deviceName: String? = null
    override val deviceKind = DeviceKind.DEVICE_KIND_UNSPECIFIED
    override val osName: String? = null
    override val detectsDnd = false
    override val hasHover = false
    override val hasShortcuts = false
    override val shellHost: ShellHost? = null
    override val deviceOnline: Flow<Boolean> = flowOf(true)
    override val privacyRequests: Flow<Unit>? = null
    override val qrScanner: QrScanner? = null
    override val stillCamera: StillCamera? = null
    override val copiedLink: Flow<Boolean>? = null
    override val photoSources: PhotoSources? = null
    override val mediaPicker: MediaPicker? = null
    override val installedApps: InstalledApps? = null
    override val selfUpdate: SelfUpdate? = null
    override val sharing: Sharing? = null
    override val imageClipboard: ImageClipboard? = null
    override val fileSaver: FileSaver? = null
    override val mediaShare: MediaShare? = null
    override val haptics: HapticEngine? = null
    override val feedback: FeedbackChannel? = null
    override val logSharing: LogSharing? = null
    override val screenshots: ScreenshotSource? = null
    override val shakeToReport: ShakeToReport? = null
    override val dynamicColors: DynamicColors? = null
    override val deviceAccess: DeviceAccess? = null
    override val energy: Energy? = null
    override val cityLocator: CityLocator? = null
    override val accessories: Accessories? = null
    override val clipRecorder: ClipRecorder? = null
    override val clipMaker: ClipMaker? = null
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

    override fun takeCrashedLastRun() = false

    override suspend fun openSourceLicenses(): String? = null

    @Composable
    override fun DeviceSettings(title: String) {}
}

fun assertTicksSpaced(ticks: List<Long>, deviceClass: HapticClass, what: String) {
    ticks.zipWithNext().forEach { (a, b) ->
        assertTrue(b - a >= deviceClass.tickIntervalMs, "$what: ticks played at $a and $b ms, closer than ${deviceClass.tickIntervalMs} ms")
    }
}

class FeltHaptics : HapticEngine {
    private val events = mutableListOf<Haptic>()
    private val silent = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
    }

    override val deviceClass = HapticClass.RICH
    val played: List<Haptic> get() = events
    val haptics = Haptics(this, silent, unthrottledClock())

    override fun play(haptic: Haptic) = events.add(haptic)

    override fun stop() = Unit
}

fun unthrottledClock(): () -> Long {
    var ms = 0L
    return {
        ms += 1_000
        ms
    }
}
