package app.fresence.ui.media.capture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.ClipSession
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.GestureTouch
import app.fresence.uikit.gestureOwner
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
) {
    // A closing camera keeps this screen: a reopen mid-close has to hand it the session again.
    val open = control.state.open
    LaunchedEffect(control, session, geometry.zoomDoubling, open) { if (open) control.attach(session, geometry.zoomDoubling) }
    LaunchedEffect(control) { control.watch() }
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
        preview = { session.Viewfinder(it) },
        modifier,
        Modifier.captureTouch(control),
        CapturePage(rooms, control.chosen),
        viewfinder,
    )
}
