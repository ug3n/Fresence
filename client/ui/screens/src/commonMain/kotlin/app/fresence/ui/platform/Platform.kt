package app.fresence.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import app.fresence.card.tile.AccessState
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.shell.ShellHost
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.AppIcons
import app.fresence.ui.platform.CommandShell
import app.fresence.ui.platform.EnergyUsage
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.SentReports
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.HapticEngine
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import okio.BufferedSource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.roundToInt
import kotlin.time.Duration

enum class PhotoSource { CAMERA, GALLERY, FILE }

enum class ClipCamera { FRONT, BACK }

sealed interface KeyringNotice {
    class Locked(val prompting: Boolean, val unlock: () -> Unit) : KeyringNotice

    data object Unavailable : KeyringNotice

    // The keyring answers and no longer has the key. startOver sets the sealed data aside and starts with no account, with
    // link on the code that adds this device to the account of another one.
    class KeyLost(val startOver: (link: Boolean) -> Unit) : KeyringNotice
}

enum class AppCategory { SOCIAL, GAMES, VIDEO, AUDIO, IMAGE, NEWS, MAPS, PRODUCTIVITY, OTHER }

class InstalledApp(val id: String, val label: String, val icon: ImageBitmap?, val category: AppCategory = AppCategory.OTHER)

interface ClipRecorder {
    val permitted: Boolean

    val cameraPermitted: Boolean get() = permitted

    var camera: ClipCamera
        get() = ClipCamera.FRONT
        set(_) {}

    var hints: ClipHints
        get() = ClipHints.Learned
        set(_) {}

    val refusal: ClipAnswer? get() = null

    suspend fun requestPermissions(): Boolean

    suspend fun requestCamera(): Boolean = requestPermissions()

    @Composable
    fun rememberSession(): ClipSession

    // Detaches the take in progress so the next clip starts empty. Never deletes: it runs on an activity that
    // finishes or is destroyed too, and a take goes only on the user's delete or after a delivered send.
    fun release() {}
}

class ClipTake(val file: String, val length: Duration, val marks: List<Duration> = emptyList(), val cover: ImageBitmap? = null)

fun interface ClipFrames {
    fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?>
}

enum class ClipOutcome { DONE, FAILED }

// Failed keeps every recorded part, so the same call can be made again.
sealed interface ClipResult<out T> {
    data class Done<T>(val value: T) : ClipResult<T>

    data object Empty : ClipResult<Nothing>

    data object Failed : ClipResult<Nothing>
}

sealed interface ClipCapture {
    data object Idle : ClipCapture

    data object Starting : ClipCapture

    // [elapsed] counts every part of the take.
    data class Recording(val elapsed: Duration) : ClipCapture

    // A running recording stopped by itself; a failed use or start is told by its outcome only.
    data object Failed : ClipCapture
}

interface ClipSession : ClipFrames {
    @Composable
    fun Viewfinder(modifier: Modifier)

    // Read once a frame while recording, so it need not be snapshot state. Pause, finish and discard bring it back to Idle.
    val capture: ClipCapture

    suspend fun use(camera: ClipCamera): ClipOutcome

    fun shownFrame(): ImageBitmap? = null

    val zoomRatio: Float get() = 1f

    val minZoom: Float get() = 1f

    val maxZoom: Float get() = 1f

    fun zoom(scale: Float) {}

    fun zoomTo(ratio: Float) {}

    fun focus(fraction: Offset) {}

    val torch: Boolean? get() = null

    fun torch(on: Boolean) {}

    fun mute(on: Boolean) {}

    val level: Float? get() = null

    val micBlocked: Boolean get() = false

    suspend fun start(): ClipOutcome

    suspend fun pause(): ClipResult<ClipTake>

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

    suspend fun finish(cut: ClipCut? = null): ClipResult<String>

    suspend fun delivered()

    suspend fun discard()

    suspend fun stop()

    // Waits for the first frame of the camera in use, calls [framed] while it shows, then takes the photo.
    // Null when this session takes no photo.
    suspend fun shoot(framed: () -> Unit = {}): StillShot?

    // Ends the recording and keeps the camera open, so the next start need not wait for this clip's file.
    suspend fun detach(): DetachedClip?
}

interface DetachedClip {
    val cover: ImageBitmap? get() = null

    // Failed keeps the recorded parts, so it can be called again.
    suspend fun finish(): ClipResult<String>

    // Drops the recorded parts. The finished file stays until discard().
    suspend fun delivered()

    suspend fun discard()
}

// Has no way to delete: a screen that closes only detaches its take.
interface ClipHeld {
    val holdsTake: Boolean

    suspend fun stop()
}

class ClipSlot<S : ClipHeld>(private val open: () -> S) {
    private var held: S? = null

    fun forScreen(): S = held?.takeIf { it.holdsTake } ?: open().also { held = it }

    fun release(scope: CoroutineScope) {
        val left = held ?: return
        held = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) { left.stop() }
    }
}

@Serializable
class VideoFile(val file: String, val length: Duration, val width: Int, val height: Int)

interface ClipMaker : ClipFrames {
    suspend fun open(file: String): VideoFile?

    suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T
}

sealed interface TakenMedia {
    val inLine: Boolean get() = false

    data class Photo(val path: String, override val inLine: Boolean = false) : TakenMedia
    data class Video(val path: String, override val inLine: Boolean = false) : TakenMedia
    data class Rejected(val notice: StringResource) : TakenMedia
}

interface QrScanner {
    suspend fun scan(): String?

    @Composable
    fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier)
}

interface StillCamera {
    val permitted: Boolean

    var camera: ClipCamera

    suspend fun requestPermission(): Boolean

    @Composable
    fun rememberSession(): StillSession
}

interface StillSession {
    val ready: Boolean

    // The bare preview: the caller shapes and moves it, and covers it until ready.
    @Composable
    fun Viewfinder(modifier: Modifier)

    suspend fun use(camera: ClipCamera): Boolean

    suspend fun shoot(): StillShot?
}

// The caller deletes the file.
class StillShot(val file: String)

interface PhotoSources {
    val sources: List<PhotoSource>

    suspend fun pick(source: PhotoSource): String?

    suspend fun decode(source: BufferedSource): ImageBitmap = source.readByteArray().decodeToImageBitmap()

    // For a picture drawn [cover] pixels big: its shorter side covers that, nothing is scaled up.
    suspend fun decode(source: BufferedSource, cover: Int): ImageBitmap = decode(source).let { it.scaledDown(cover.toFloat() / it.shorterSide) }

    object None : PhotoSources {
        override val sources = emptyList<PhotoSource>()

        override suspend fun pick(source: PhotoSource): String? = null
    }
}

interface MediaPicker {
    val takesDrops: Boolean
    val taken: Flow<TakenMedia>
    val recovered: Flow<TakenMedia>

    suspend fun pick(): TakenMedia?

    /** The file of a taken picture, read off the main thread; null when it holds more than `atMost` bytes and is left unread. */
    suspend fun readPicture(path: String, atMost: Int): ByteArray? = error("picture_files_not_read")

    /** Ctrl+V in a field that takes pictures: true when the clipboard holds media for it, and then `into` is always called; false pastes as usual. */
    fun paste(into: (TakenMedia) -> Unit): Boolean = false

    /** Until the returned call, media brought to the window goes to `field` instead of a post. */
    fun claim(field: (TakenMedia) -> Unit): () -> Unit = {}
}

interface InstalledApps {
    suspend fun list(): List<InstalledApp>
}

interface SelfUpdate {
    val staged: StagedUpdate?
}

interface StagedUpdate {
    val ready: StateFlow<String?>
    val installerBlocked: StateFlow<Boolean>

    fun restart()

    fun showInstaller()
}

interface Sharing {
    suspend fun share(text: String, image: ImageBitmap)

    fun share(text: String)
}

interface FileSaver {
    /** Asks the user where to put the file. False when it could not be written; a dialog closed without a choice is true. */
    suspend fun save(name: String, mime: String, bytes: ByteArray): Boolean
}

interface ImageClipboard {
    fun copy(image: ImageBitmap)
}

enum class MediaShared { SENT, COPIED, SAVED, CANCELLED }

interface MediaShare {
    /** Sharing only puts the media on the clipboard, so the button offers to copy. */
    val copies: Boolean get() = false

    suspend fun share(file: String, mime: String): MediaShared
}

interface FeedbackChannel {
    suspend fun send(report: FeedbackReport): String

    suspend fun capture(request: FeedbackRequest): Boolean = false
}

interface LogSharing {
    suspend fun logs(): String

    suspend fun share(description: String)
}

interface ScreenshotSource {
    suspend fun pick(): ImageBitmap?

    fun pasted(): ImageBitmap?
}

sealed interface ShakeTrigger {
    class Device(val samples: (maxReportLatency: Duration) -> Flow<AccelerometerSample>) : ShakeTrigger

    data object Cursor : ShakeTrigger
}

interface ShakeToReport {
    val enabled: StateFlow<Boolean>
    val trigger: ShakeTrigger

    fun set(enabled: Boolean)
}

interface DeviceToggle {
    val enabled: StateFlow<Boolean>

    fun set(enabled: Boolean)
}

interface BackgroundSharing {
    val enabled: StateFlow<Boolean>

    fun set(enabled: Boolean)
}

sealed interface CityFix {
    data class Found(val city: String, val latitude: Double, val longitude: Double) : CityFix

    data object Denied : CityFix

    data object Unavailable : CityFix
}

interface CityLocator {
    suspend fun locate(): CityFix
}

class AccessoryOffer(val name: String, val add: suspend () -> ElementId)

sealed interface AccessorySearch {
    class Found(val offers: List<AccessoryOffer>) : AccessorySearch

    data object Denied : AccessorySearch
}

interface Accessories {
    val kind: String

    /** What this device reads of the accessories its owner added, listed on a card or not. */
    val known: Flow<Map<ElementId, Element>>

    /** Asks for the permission it needs, so only a tap of the owner calls it. */
    suspend fun find(): AccessorySearch
}

interface ScrollRestore {
    fun take(room: RoomId): Int?
}

interface DeviceAccess {
    @Composable
    fun remember(): AccessState
}

interface Energy {
    fun usage(): EnergyUsage?

    fun requestUnrestrictedBattery()

    fun openVendorAutostart()

    fun openBatteryUsage()
}

interface Platform {
    val builtinSources: List<String>
    val commandShell: CommandShell?
    val deviceName: String?
    val deviceKind: DeviceKind
    val osName: String?
    val detectsDnd: Boolean
    val hasHover: Boolean
    val hasShortcuts: Boolean

    /** Null where the tiles cannot be connected to a desktop shell. */
    val shellHost: ShellHost?
    val deviceOnline: Flow<Boolean>
    val privacyRequests: Flow<Unit>?

    val qrScanner: QrScanner?
    val stillCamera: StillCamera?

    // Whether a link was copied outside the app, told without reading the clipboard; null where the system cannot tell.
    val copiedLink: Flow<Boolean>?
    val photoSources: PhotoSources?
    val mediaPicker: MediaPicker?
    val installedApps: InstalledApps?
    val selfUpdate: SelfUpdate?
    val sharing: Sharing?
    val fileSaver: FileSaver?
    val imageClipboard: ImageClipboard?
    val mediaShare: MediaShare?
    val haptics: HapticEngine?
    val feedback: FeedbackChannel?
    val logSharing: LogSharing?
    val screenshots: ScreenshotSource?
    val shakeToReport: ShakeToReport?
    val dynamicColors: DynamicColors?
    val deviceAccess: DeviceAccess?
    val energy: Energy?
    val clipRecorder: ClipRecorder?
    val clipMaker: ClipMaker?
    val sentReports: SentReports?
    val seenMedia: SeenMedia?
    val homeWidgets: HomeWidgets?
    val appIcons: AppIcons?
    val backgroundSharing: BackgroundSharing?
    val crashReports: DeviceToggle?
    val coverLookup: DeviceToggle?
    val automaticUpdates: DeviceToggle?
    val notificationPrompt: NotificationPrompt?
    val seasonDate: LocalDate?
    val appOnly: Set<AppOnly>
    val cityLocator: CityLocator?
    val accessories: Accessories?

    fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)

    fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)

    fun markFrameState(key: String, value: String?)

    val scrollRestore: ScrollRestore?

    fun takeCrashedLastRun(): Boolean

    suspend fun openSourceLicenses(): String?

    @Composable
    fun DeviceSettings(title: String)
}

val Platform.shareText: ((String) -> Unit)? get() = sharing?.let { it::share }

val Platform.supportsCommands: Boolean get() = commandShell != null

val Platform.hasLocalApi: Boolean get() = commandShell == CommandShell.SH

internal val ImageBitmap.shorterSide get() = minOf(width, height)

internal fun ImageBitmap.scaledDown(scale: Float): ImageBitmap {
    if (scale >= 1f) return this
    val small = ImageBitmap((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
    val paint = Paint().apply { filterQuality = FilterQuality.Medium }
    Canvas(small).drawImageRect(this, dstSize = IntSize(small.width, small.height), paint = paint)
    return small
}
