package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.room.clip.ClipEditor
import app.fresence.ui.room.clip.FocusRing
import app.fresence.ui.room.clip.FocusTap
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.GestureTouch
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.tapAndPinch
import fresence.local.v1.ViewfinderShape

@Composable
fun Modifier.captureTouch(control: CaptureControl): Modifier {
    val density = LocalDensity.current
    val pulled = { touch: GestureTouch -> with(density) { control.drag(DpOffset(touch.travel.x.toDp(), touch.travel.y.toDp()), touch.pointer) } }
    return gestureOwner(
        control,
        GestureHandlers(
            onPress = { control.press(it.pointer) },
            onDrag = pulled,
            onEnd = { effect, touch -> if (effect == GestureEffect.Cancelled) control.interrupt(touch.pointer) else control.release(touch.pointer) },
        ),
    )
}

@Composable
fun CaptureCamera(
    control: CaptureControl,
    session: ClipSession,
    shots: CaptureShotsUi,
    geometry: CaptureGeometry,
    lenses: List<Float>,
    rooms: List<RoomChoice>,
    roomName: String,
    outside: CaptureActions,
    picture: @Composable (StripItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
    viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
    player: ShotPlayer = { _, _, _ -> },
    clips: Map<Any, ClipEditor> = emptyMap(),
) {
    // A closing camera keeps this screen: a reopen mid-close has to hand it the session again.
    val open = control.state.open
    LaunchedEffect(control, session, geometry.zoomDoubling, open) { if (open) control.attach(session, geometry.zoomDoubling) }
    LaunchedEffect(control, control.timed, open) { if (control.timed && open) control.follow() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { control.background() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { control.foreground() }
    CaptureTiles(
        control.state,
        shots,
        geometry,
        control.meter,
        lenses,
        roomName,
        control.actions(outside),
        picture,
        preview = { LiveFrame(control, session, editing = shots.editing != null, it) },
        modifier,
        Modifier.captureTouch(control),
        CapturePage(rooms, control.chosen, player, clips),
        viewfinder,
        control.thrown,
        control.snapped,
    )
}

@Composable
private fun LiveFrame(control: CaptureControl, session: ClipSession, editing: Boolean, modifier: Modifier = Modifier) {
    var tapped by remember { mutableStateOf<FocusTap?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val live = !editing && control.state.takesFrameTouch
    // A closing frame shrinks over the room button, and pointer input on it would take the tap that reopens the camera.
    val gestures = if (!live) {
        Modifier
    } else {
        Modifier.tapAndPinch(
            control,
            onTap = { at -> if (control.focus(at)) tapped = FocusTap(Offset(at.x * size.width, at.y * size.height), control.state.camera) },
            onPinch = control::pinch,
            onLift = control::pinchEnded,
        )
    }
    Box(modifier) {
        session.Viewfinder(Modifier.fillMaxSize().onSizeChanged { size = it }.then(gestures))
        FocusRing(tapped, live && tapped?.camera == control.state.camera, Modifier.fillMaxSize())
    }
}
