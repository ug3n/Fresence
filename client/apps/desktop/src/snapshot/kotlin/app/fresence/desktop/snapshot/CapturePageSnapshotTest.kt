package app.fresence.desktop.snapshot

import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.ExperimentalTestApi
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
import app.fresence.ui.media.capture.CapturePage
import app.fresence.ui.media.capture.CaptureShot
import app.fresence.ui.media.capture.CaptureShotsUi
import app.fresence.ui.media.capture.CaptureStage
import app.fresence.ui.media.capture.CaptureState
import app.fresence.ui.media.capture.CaptureTiles
import app.fresence.ui.media.capture.ShotKey
import app.fresence.ui.media.capture.ShotPhase
import app.fresence.ui.media.capture.StripItem
import app.fresence.ui.model.RoomChoice
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import org.junit.Rule
import java.io.File
import kotlin.test.Test
import org.jetbrains.skia.Image as SkiaImage

private const val SPEC = "clip-recording"
private const val PICTURES = "../../ui/screens/src/commonMain/composeResources/files"
private val Pictures by lazy {
    listOf("demo_mountains.jpg", "demo_ferris_wheel.jpg").map { SkiaImage.makeFromEncoded(File(PICTURES, it).readBytes()).toComposeImageBitmap() }
}
private val Friends = RoomId("friends".encodeUtf8())
private val FourRooms = rooms("Friends", "Family", "Work", "Football")
private val ManyRooms = rooms("Friends", "Family", "Work", "Football", "Saturday football and beers", "Book club", "Neighbours")

private fun rooms(vararg names: String) = names.map { RoomChoice(RoomId(it.lowercase().encodeUtf8()), it, ready = true) }

private fun posted(count: Int, first: ShotPhase = ShotPhase.Posted(MediaId("m".encodeUtf8())), ofThisVisit: Boolean = true) = CaptureShotsUi(
    items = List(count) {
        val phase = if (it == 0) first else ShotPhase.Posted(MediaId("m$it".encodeUtf8()))
        StripItem.Shot(
            CaptureShot(
                ShotKey(it.toLong()),
                Kind.KIND_PHOTO,
                null,
                setOf(Friends),
                DEMO_START,
                phase,
                ofThisVisit = ofThisVisit,
                retryable = phase is ShotPhase.Failed,
            ),
        )
    },
    count = count,
)

@OptIn(ExperimentalTestApi::class)
class CapturePageSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private val looking = CaptureState(Friends, CaptureStage.Looking)

    private fun capture(
        rooms: List<RoomChoice> = FourRooms,
        shots: CaptureShotsUi = posted(3),
        state: CaptureState = looking,
        dark: Boolean = true,
        fontScale: Float = 1f,
        width: Int = 390,
        height: Int = 844,
    ) = rule.screen(width, height, dark, make = {}, fontScale = fontScale, check = TextsLaidOut) {
        CaptureTiles(
            state,
            shots,
            CaptureGeometry(DpSize(width.dp, height.dp), 24.dp),
            CaptureMeter(),
            listOf(1f),
            "Friends",
            CaptureActions(),
            picture = { item, modifier -> Image(Pictures[(item.id as ShotKey).value.toInt() % 2], null, modifier, contentScale = ContentScale.Crop) },
            preview = { Image(Pictures[0], null, it, contentScale = ContentScale.Crop) },
            page = CapturePage(rooms),
        )
    }

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun roomsDark() = capture()

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun manyRoomsLight() = capture(ManyRooms, posted(5), dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun oneRoomDark() = capture(rooms("Friends"), posted(10))

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun failedLight() = capture(shots = posted(3, ShotPhase.Failed(ClientError.Offline)), dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun shortAtLargeFontDark() = capture(fontScale = 1.3f, width = 360, height = 640)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun waitingOfflineDark() = capture(shots = posted(3, ShotPhase.Waiting).copy(online = false))

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun openedFromFullLight() = capture(shots = posted(10, ofThisVisit = false), state = looking.copy(blocked = CaptureBlock.FULL), dark = false)

    @Test
    @Snapshot("$SPEC#quick-send-from-hands-free")
    fun emptyDark() = capture(shots = CaptureShotsUi())

    @Test
    @Snapshot("$SPEC#release-keeps-recording")
    fun earlierPostNamesTheRoomDark() = capture(shots = posted(3, ofThisVisit = false), state = looking.copy(stage = CaptureStage.Rest))
}
