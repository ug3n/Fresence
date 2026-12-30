package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.width
import app.fresence.model.RoomId
import app.fresence.ui.room.clip.ViewfinderFrame
import app.fresence.ui.room.clip.tileShape
import fresence.local.v1.ViewfinderShape
import kotlin.time.Duration

internal const val CAPTURE_FRAME_TAG = "capture-frame"

@Immutable
data class CaptureMeter(val zoom: Float = 1f, val elapsed: Duration = Duration.ZERO, val voice: Float = 0f, val silent: Boolean = false)

@Immutable
data class CaptureActions(
    val look: () -> Unit = {},
    val undo: (ShotKey) -> Unit = {},
    val edit: ((ShotKey) -> Unit)? = null,
    val retry: (ShotKey) -> Unit = {},
    val mode: (CaptureMode) -> Unit = {},
    val lens: (Float) -> Unit = {},
    val flash: () -> Unit = {},
    val flip: () -> Unit = {},
    val gallery: () -> Unit = {},
    val discard: () -> Unit = {},
    val allow: () -> Unit = {},
    val select: (StripItem) -> Unit = {},
    val toggleRoom: (StripItem, RoomId) -> Unit = { _, _ -> },
    val share: (StripItem) -> Unit = {},
    val delete: (StripItem) -> Unit = {},
    val camera: () -> Unit = {},
    val send: () -> Unit = {},
    val drop: () -> Unit = {},
)

@Immutable
internal data class CaptureScene(
    val state: CaptureState,
    val geometry: CaptureGeometry,
    val ink: CaptureInk,
    val phase: CapturePhase,
    val actions: CaptureActions,
    val editing: ClipEditing?,
) {
    val looking get() = state.stage == CaptureStage.Looking

    fun onCamera(action: () -> Unit) = action.takeIf { state.open && !looking }
}

@Composable
fun CaptureTiles(
    state: CaptureState,
    shots: CaptureShotsUi,
    geometry: CaptureGeometry,
    meter: CaptureMeter,
    lenses: List<Float>,
    roomName: String,
    actions: CaptureActions,
    picture: @Composable (StripItem, Modifier) -> Unit,
    preview: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    shutterModifier: Modifier = Modifier,
    page: CapturePage = CapturePage(),
    viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
    thrown: Int = 0,
) {
    val flight = rememberThrow(thrown)
    val frame = rememberGraphicsLayer()
    val scene = CaptureScene(state, geometry, captureInk(), capturePhase(state, shots.editing != null), actions, shots.editing)
    val held = rememberHeldShots(shots.items)
    val chosen = (if (scene.looking) shots.items.firstOrNull { it.id == page.chosen } else null) ?: shots.items.firstOrNull()
    val closed by remember(scene.phase) { derivedStateOf { scene.phase.open <= 0f } }
    Box(modifier.fillMaxSize()) {
        if (!closed || state.open) {
            Backdrop(scene)
            CameraFrame(scene, frame, viewfinder, preview)
            SentTiles(scene, shots, roomName)
            FlashTile(scene)
            VoiceTile(scene, meter)
            LensTile(scene, meter.zoom, lenses.ifEmpty { listOf(1f) })
            LeftTile(scene, shots.full, chosen)
            RightTile(scene, chosen)
            ShotPage(scene, page, held, chosen, shots.online, picture)
            ClipEditTiles(scene, shots, picture)
        }
        ShutterTile(scene, shutterModifier)
        if (!closed) {
            ThrownShot(scene, { flight.value }, frame)
            FlyingShots(scene, held, chosen, shots.online, picture)
            SentCount(scene, held)
        }
    }
}

@Composable
private fun BoxScope.Backdrop(scene: CaptureScene) {
    val phase = scene.phase
    val button = around(scene.geometry.shutter, RoomButton)
    Box(Modifier.matchParentSize().fade { phase.open * SCRIM }.background(MaterialTheme.colorScheme.surface))
    Box(
        Modifier.at { lerp(button, scene.geometry.card, phase.open) }
            .fade { phase.shown }
            .background(scene.ink.page, RoundedCornerShape(CardCorner)),
    )
}

@Composable
private fun CameraFrame(scene: CaptureScene, recorded: GraphicsLayer, viewfinder: ViewfinderShape, preview: @Composable (Modifier) -> Unit) {
    val phase = scene.phase
    val frame = scene.geometry.frame
    val button = around(scene.geometry.shutter, RoomButton)
    val cut = remember(viewfinder) { Modifier.cutTo(viewfinder) }
    val live by remember(phase, scene.state.blocked) { derivedStateOf { scene.state.blocked == null || phase.blocked < 1f } }
    Box(
        Modifier.at(frame).testTag(CAPTURE_FRAME_TAG).graphicsLayer {
            val box = lerp(button, frame, phase.open)
            val shrunk = box.width / frame.width
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = (box.left - frame.left).toPx()
            translationY = (box.top - frame.top).toPx()
            scaleX = shrunk
            scaleY = shrunk
            alpha = phase.shown
            clip = true
            shape = RoundedCornerShape(lerp(RoomButton / 2, TileCorner, phase.open) / shrunk)
        },
    ) {
        // Cut inside the recording, so a thrown clip leaves in the shape it was seen in.
        if (live) Box(Modifier.fillMaxSize().recordedTo(recorded).then(cut)) { preview(Modifier.fillMaxSize()) }
        val block = lastKnown(scene.state.blocked)
        if (block != null) {
            Shown({ phase.blocked * leaving(phase.list) * phase.unedited }, Modifier.fillMaxSize()) {
                CaptureStopped(block, scene, enabled = scene.state.blocked != null && !scene.looking)
            }
        }
    }
}

private fun Modifier.cutTo(viewfinder: ViewfinderShape): Modifier {
    val square = viewfinder.tileShape == null
    if (square) return this
    val outline = ViewfinderFrame(viewfinder).at(0f)
    return graphicsLayer {
        shape = outline
        clip = true
        // Cut per draw, the opaque ground of a viewfinder shows through the edge.
        compositingStrategy = CompositingStrategy.Offscreen
    }
}

@Composable
internal fun <T : Any> lastKnown(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    if (value != null && value != last) last = value
    return value ?: last
}
