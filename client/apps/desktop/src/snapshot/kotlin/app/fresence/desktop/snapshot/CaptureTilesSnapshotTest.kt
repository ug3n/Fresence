package app.fresence.desktop.snapshot

import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.media.capture.CaptureActions
import app.fresence.ui.media.capture.CaptureBlock
import app.fresence.ui.media.capture.CaptureGeometry
import app.fresence.ui.media.capture.CaptureMeter
import app.fresence.ui.media.capture.CaptureMode
import app.fresence.ui.media.capture.CaptureShot
import app.fresence.ui.media.capture.CaptureShotsUi
import app.fresence.ui.media.capture.CaptureStage
import app.fresence.ui.media.capture.CaptureState
import app.fresence.ui.media.capture.CaptureTiles
import app.fresence.ui.media.capture.ShotKey
import app.fresence.ui.media.capture.ShotPhase
import app.fresence.ui.media.capture.StripItem
import fresence.local.v1.ViewfinderShape
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import org.junit.Rule
import java.io.File
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.skia.Image as SkiaImage

private const val SPEC = "clip-recording"
private const val LARGE = 1.3f
private const val PICTURES = "../../ui/screens/src/commonMain/composeResources/files"
private val Scene by lazy { picture("demo_mountains.jpg") }
private val Sent by lazy { picture("demo_ferris_wheel.jpg") }
private val Lenses = listOf(0.6f, 1f, 2f, 5f)

private fun picture(name: String) = SkiaImage.makeFromEncoded(File(PICTURES, name).readBytes()).toComposeImageBitmap()

private fun sent(count: Int, phase: ShotPhase = ShotPhase.Posted(MediaId("m".encodeUtf8())), online: Boolean = true) = CaptureShotsUi(
    items = List(count) {
        val at = DEMO_START
        val shown = if (it == 0) phase else ShotPhase.Posted(MediaId("m$it".encodeUtf8()))
        StripItem.Shot(CaptureShot(ShotKey(it.toLong()), Kind.KIND_PHOTO, Sent, setOf(RoomId("friends".encodeUtf8())), at, shown))
    },
    count = count,
    online = online,
)

@OptIn(ExperimentalTestApi::class)
class CaptureTilesSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val recording = rest.copy(stage = CaptureStage.Holding())
    private val speaking = CaptureMeter(elapsed = 1.seconds, voice = 0.032f)

    private fun tiles(
        dark: Boolean,
        state: CaptureState = rest,
        shots: CaptureShotsUi = sent(3),
        meter: CaptureMeter = CaptureMeter(),
        fontScale: Float = 1f,
        width: Int = 390,
        height: Int = 844,
        viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
    ) = rule.screen(width, height, dark, make = {}, fontScale = fontScale, check = TextsLaidOut) {
        val geometry = CaptureGeometry(DpSize(width.dp, height.dp), 24.dp, zoom = Lenses.first()..Lenses.last(), lenses = Lenses.size)
        CaptureTiles(
            state,
            shots,
            geometry,
            meter,
            Lenses,
            "Friends",
            CaptureActions(),
            picture = { _, modifier -> Image(Sent, null, modifier, contentScale = ContentScale.Crop) },
            preview = { Image(Scene, null, it, contentScale = ContentScale.Crop) },
            viewfinder = viewfinder,
        )
    }

    private fun camera(dark: Boolean) = tiles(dark, shots = CaptureShotsUi())

    private fun shaped(viewfinder: ViewfinderShape) = tiles(dark = true, shots = CaptureShotsUi(), viewfinder = viewfinder)

    private fun sentZoomFlash(dark: Boolean) = tiles(dark, rest.copy(lens = 2f, flash = true), meter = CaptureMeter(zoom = 2f))

    private fun hold(dark: Boolean) = tiles(dark, recording, meter = speaking)

    private fun handsFreeMutedAtLargeFont(dark: Boolean) =
        tiles(dark, rest.copy(stage = CaptureStage.HandsFree), meter = speaking.copy(silent = true), fontScale = LARGE)

    private fun reachDelete(dark: Boolean) = tiles(dark, rest.copy(stage = CaptureStage.Holding(pull = DpOffset((-55).dp, 0.dp))), meter = speaking)

    private fun failed(dark: Boolean) = tiles(dark, shots = sent(3, ShotPhase.Failed(ClientError.Offline)))

    private fun waiting(dark: Boolean) = tiles(dark, shots = sent(2, ShotPhase.Waiting, online = false))

    private fun full(dark: Boolean) = tiles(dark, rest.copy(blocked = CaptureBlock.FULL), sent(10))

    private fun deniedAtLargeFont(dark: Boolean) = tiles(dark, rest.copy(blocked = CaptureBlock.DENIED), CaptureShotsUi(), fontScale = LARGE)

    private fun shortVideo(dark: Boolean) = tiles(dark, rest.copy(mode = CaptureMode.VIDEO), width = 360, height = 640, fontScale = LARGE)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun cameraDark() = camera(dark = true)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun cameraLight() = camera(dark = false)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun viewfinderCircleDark() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun viewfinderCookieDark() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_COOKIE)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun viewfinderCloverDark() = shaped(ViewfinderShape.VIEWFINDER_SHAPE_CLOVER)

    @Test
    @Snapshot("$SPEC#flash")
    fun sentZoomFlashDark() = sentZoomFlash(dark = true)

    @Test
    @Snapshot("$SPEC#flash")
    fun sentZoomFlashLight() = sentZoomFlash(dark = false)

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun holdDark() = hold(dark = true)

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun holdLight() = hold(dark = false)

    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun handsFreeMutedAtLargeFontDark() = handsFreeMutedAtLargeFont(dark = true)

    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun handsFreeMutedAtLargeFontLight() = handsFreeMutedAtLargeFont(dark = false)

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun reachDeleteDark() = reachDelete(dark = true)

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun reachDeleteLight() = reachDelete(dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun failedDark() = failed(dark = true)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun failedLight() = failed(dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun waitingDark() = waiting(dark = true)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun waitingLight() = waiting(dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun fullDark() = full(dark = true)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun fullLight() = full(dark = false)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun deniedAtLargeFontDark() = deniedAtLargeFont(dark = true)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun deniedAtLargeFontLight() = deniedAtLargeFont(dark = false)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun shortVideoDark() = shortVideo(dark = true)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun shortVideoLight() = shortVideo(dark = false)
}
