package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.fresence.model.RoomId
import kotlin.time.Duration

@Immutable
data class CaptureMeter(val zoom: Float = 1f, val elapsed: Duration = Duration.ZERO, val voice: Float = 0f, val silent: Boolean = false)

@Immutable
data class CaptureActions(
    val look: () -> Unit = {},
    val undo: (ShotKey) -> Unit = {},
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
)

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
) {
    val colors = MaterialTheme.colorScheme
    val ink = captureInk()
    val looking = state.stage == CaptureStage.Looking
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(colors.surface.copy(alpha = SCRIM)))
        Box(Modifier.at(geometry.card).background(ink.page, RoundedCornerShape(CardCorner)))
        Box(Modifier.at(geometry.frame).clip(RoundedCornerShape(TileCorner))) {
            val blocked = state.blocked
            // The page covers the frame but takes no clicks, so nothing clickable may stay under it.
            if (blocked == null) {
                preview(Modifier.fillMaxSize())
            } else if (!looking) {
                CaptureStopped(blocked, ink, actions)
            }
        }
        if (looking) {
            ShotPage(page, shots, geometry, ink, actions, picture)
            return@Box
        }
        SentTiles(shots, geometry, roomName, ink, actions, picture)
        FlashTile(state, geometry, ink, actions)
        LensTile(state, geometry, meter.zoom, lenses.ifEmpty { listOf(1f) }, ink, actions)
        if (state.recording) VoiceTile(geometry, meter, ink) else ModeTile(state, geometry, ink, actions)
        LeftTile(state, shots.full, geometry, ink, actions)
        RightTile(state, geometry, ink, actions)
        ShutterTile(state, geometry, ink, shutterModifier)
    }
}
