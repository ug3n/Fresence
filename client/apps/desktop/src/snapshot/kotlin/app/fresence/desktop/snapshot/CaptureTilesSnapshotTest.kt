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

    private fun tiles(
        state: CaptureState = rest,
        shots: CaptureShotsUi = sent(3),
        dark: Boolean = true,
        meter: CaptureMeter = CaptureMeter(),
        fontScale: Float = 1f,
        width: Int = 390,
        height: Int = 844,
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
        )
    }

    private val recording = rest.copy(stage = CaptureStage.Holding())
    private val speaking = CaptureMeter(elapsed = 1.seconds, voice = 0.4f)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun cameraDark() = tiles(shots = CaptureShotsUi())

    @Test
    @Snapshot("$SPEC#flash")
    fun sentZoomFlashLight() = tiles(rest.copy(lens = 2f, flash = true), dark = false, meter = CaptureMeter(zoom = 2f))

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun holdDark() = tiles(recording, meter = speaking)

    @Test
    @Snapshot("$SPEC#recording-top-area/muted-mic")
    fun handsFreeMutedAtLargeFontLight() =
        tiles(rest.copy(stage = CaptureStage.HandsFree), dark = false, meter = speaking.copy(silent = true), fontScale = LARGE)

    @Test
    @Snapshot("$SPEC#hold-gestures")
    fun reachDeleteDark() = tiles(rest.copy(stage = CaptureStage.Holding(pull = DpOffset((-55).dp, 0.dp))), meter = speaking)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun failedDark() = tiles(shots = sent(3, ShotPhase.Failed(ClientError.Offline)))

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun waitingLight() = tiles(shots = sent(2, ShotPhase.Waiting, online = false), dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun fullDark() = tiles(rest.copy(blocked = CaptureBlock.FULL), sent(10))

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun deniedAtLargeFontLight() = tiles(rest.copy(blocked = CaptureBlock.DENIED), CaptureShotsUi(), dark = false, fontScale = LARGE)

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun shortVideoDark() = tiles(rest.copy(mode = CaptureMode.VIDEO), width = 360, height = 640, fontScale = LARGE)
}
