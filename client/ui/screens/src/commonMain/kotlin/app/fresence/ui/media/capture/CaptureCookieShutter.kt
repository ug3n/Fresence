package app.fresence.ui.media.capture

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.width
import androidx.compose.ui.util.lerp
import app.fresence.uikit.theme.Motion
import kotlin.math.abs

internal const val CAPTURE_DROPPED_TAG = "capture-dropped"

private const val TURN = 360f
private const val PRESSED_COOKIE = 0.45f
private const val ON_THE_CAN = 0.5f
private const val TAKEN_FROM = 0.3f
private const val TAKEN_OVER = 0.6f
private const val BACK_FROM = 0.6f
private const val FLIP_KICK = 40f
private const val SOCKET_COMES = 1.6f
private const val RETURNS_FROM = 0.55f
private const val RETURN_FADES = 1.6f
private const val FACES_GONE = 66f
private const val FACES_FADE = 30f
private val DropDepth = 9.dp
private val CanSize = 32.dp

internal fun takenBy(reach: Float) = ((reach - TAKEN_FROM) / TAKEN_OVER).coerceIn(0f, 1f)

private val DpRect.midX get() = (left + right) / 2

private val CaptureGeometry.cookieTravel get() = shutter.midX - left.midX

private val CaptureGeometry.cookieRadius get() = min(shutter.width, shutter.height) / 2

// Where the cookie is comes from the pull and the spin. The fall into the can outlives the pull, and `settle` hands the
// cookie and the side tiles back to it: a value read from the pull past `settle` jumps when the fall ends under a new hold.
@Stable
internal class CookieShutter(
    private val flipPull: State<Float>,
    private val discardPull: State<Float>,
    recording: Boolean,
    private var snapped: Int,
    private var thrown: Int,
) {
    private val spin = Animatable(0f)
    private val morph = Animatable(if (recording) 1f else 0f)
    private val fall = Animatable(1f)
    private val settle = Animatable(1f)
    val tick = Animatable(0f)
    private var droppedFrom by mutableStateOf(CookiePlace(0.dp, 0f))

    val flip get() = flipPull.value
    val discard get() = discardPull.value
    val dropping get() = fall.value < 1f
    val settled get() = settle.value
    val cookieness get() = morph.value * settled
    val back get() = ((fall.value - BACK_FROM) / (1f - BACK_FROM)).coerceIn(0f, 1f)

    fun place(geometry: CaptureGeometry): CookiePlace {
        val pulled = cookiePlace(flip, discard, spin.value, geometry.cookieTravel, geometry.cookieRadius)
        return CookiePlace(pulled.shift * settled, pulled.turn * settled)
    }

    fun leftBox(box: DpRect): DpRect {
        val by = takenLeft
        return DpRect(box.left - 6.dp * by, box.top - 4.dp * by, box.right + 8.dp * by, box.bottom + 4.dp * by)
    }

    fun rightBox(box: DpRect): DpRect {
        val by = takenRight
        return DpRect(box.left - 8.dp * by, box.top - 4.dp * by, box.right + 6.dp * by, box.bottom + 4.dp * by)
    }

    val takenLeft get() = lerp(1f, takenBy(discard), settled)
    val takenRight get() = takenBy(flip) * settled

    fun outline(geometry: CaptureGeometry, density: Density): Path = with(density) {
        val home = geometry.shutter
        val plain = Rect(home.left.toPx(), home.top.toPx(), home.right.toPx(), home.bottom.toPx())
        val corner = ShutterCorner.toPx()
        if (!dropping) {
            val place = place(geometry)
            return cookiePath(plain.translate(place.shift.toPx(), 0f), corner, cookieness, place.turn)
        }
        cookiePath(fallingBox(geometry, density), corner * (1f - fall.value.coerceIn(0f, 1f)), 1f, droppedFrom.turn)
    }

    fun fallingBox(geometry: CaptureGeometry, density: Density): Rect = with(density) {
        val home = geometry.shutter
        val left = 1f - fall.value.coerceIn(0f, 1f)
        val center = Offset((home.midX + droppedFrom.shift).toPx(), ((home.top + home.bottom) / 2 + DropDepth * fall.value).toPx())
        Rect(center - Offset(home.width.toPx(), home.height.toPx()) * (left / 2), Size(home.width.toPx(), home.height.toPx()) * left)
    }

    suspend fun turn(recording: Boolean) {
        spin.snapTo(unwound(spin.value))
        if (recording) {
            spin.animateTo(spin.value + TURN, infiniteRepeatable(Motion.shutterTurn))
        } else {
            spin.animateTo(0f, Motion.panel(Motion.RestFraction))
        }
    }

    suspend fun shape(recording: Boolean, pressed: Boolean, snaps: Int) {
        val shot = snaps != snapped
        snapped = snaps
        if (recording) {
            morph.animateTo(1f, Motion.panel(Motion.RestFraction))
        } else if (pressed) {
            morph.animateTo(PRESSED_COOKIE, Motion.disclose(Motion.RestFraction))
        } else {
            if (shot) morph.animateTo(1f, Motion.disclose(Motion.RestFraction))
            morph.animateTo(0f, Motion.panel(Motion.RestFraction))
        }
    }

    suspend fun drop(throws: Int, geometry: CaptureGeometry) {
        val fresh = throws != thrown
        thrown = throws
        if (fresh && !dropping && discard > ON_THE_CAN) {
            droppedFrom = place(geometry)
            settle.snapTo(0f)
            fall.snapTo(0f)
            morph.snapTo(0f)
        }
        // Runs to the end also when a next effect took over mid fall.
        fall.animateTo(1f, Motion.panel(Motion.RestFraction))
        settle.animateTo(1f, Motion.panel(Motion.RestFraction))
    }
}

@Composable
internal fun rememberCookieShutter(state: CaptureState, geometry: CaptureGeometry, snapped: Int, thrown: Int): CookieShutter {
    val held = state.stage is CaptureStage.Holding
    val flip = pulledTo(state.flipReach, byFinger = held)
    val discard = pulledTo(state.discardReach, byFinger = held)
    val cookie = remember { CookieShutter(flip, discard, state.recording, snapped, thrown) }
    val pressed = state.open && state.stage is CaptureStage.Pressed
    LaunchedEffect(state.recording) { cookie.turn(state.recording) }
    LaunchedEffect(state.recording, pressed, snapped) { cookie.shape(state.recording, pressed, snapped) }
    LaunchedEffect(thrown) { cookie.drop(thrown, geometry) }
    val camera = remember { mutableStateOf(state.camera) }
    LaunchedEffect(state.camera) {
        if (camera.value == state.camera) return@LaunchedEffect
        camera.value = state.camera
        if (state.recording) cookie.tick.animateTo(0f, Motion.bouncyPart(), initialVelocity = FLIP_KICK)
    }
    return cookie
}

// The empty seat the cookie leaves while it rolls to a side tile or falls.
@Composable
internal fun ShutterSocket(scene: CaptureScene) {
    val cookie = scene.cookie
    val left = { if (cookie.dropping) 1f else (maxOf(cookie.flip, cookie.discard) * cookie.settled * SOCKET_COMES).coerceIn(0f, 1f) }
    Shown(left, Modifier.at(scene.geometry.shutter).clip(RoundedCornerShape(ShutterCorner)).background(scene.ink.tile)) {}
}

@Composable
internal fun DroppedCookie(scene: CaptureScene) {
    val cookie = scene.cookie
    val red = MaterialTheme.colorScheme.error
    val density = LocalDensity.current
    Shown({ if (cookie.dropping) 1f else 0f }, Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().drawBehind { drawPath(cookie.outline(scene.geometry, this), red) }) {
            Box(Modifier.at { cookie.fallingBox(scene.geometry, density).toDp(density) }.testTag(CAPTURE_DROPPED_TAG))
        }
    }
}

// A node of no size reports its bounds at the origin of the screen.
private fun Rect.toDp(density: Density) = with(density) {
    DpRect(left.toDp(), top.toDp(), maxOf(right.toDp(), left.toDp() + 1.dp), maxOf(bottom.toDp(), top.toDp() + 1.dp))
}

// The side icons again in the colour on red, seen only where the cookie lies over them.
@Composable
internal fun IconsOnCookie(scene: CaptureScene) {
    val cookie = scene.cookie
    val tint = MaterialTheme.colorScheme.onError
    val away = { if (cookie.dropping || abs(cookie.place(scene.geometry).shift.value) > 0.5f) 1f else 0f }
    val inside = Modifier.fillMaxSize().drawWithContent { clipPath(cookie.outline(scene.geometry, this)) { this@drawWithContent.drawContent() } }
    Shown(away, inside) {
        Box(Modifier.matchParentSize()) {
            Box(Modifier.at { cookie.leftBox(scene.geometry.left) }) { HeldDeleteFaces(scene, tint) }
            Box(Modifier.at { cookie.rightBox(scene.geometry.right) }) { FlipFace(scene) { tint } }
        }
    }
}

@Composable
internal fun TrashCan(open: Boolean, tint: Color) {
    val lid by animateFloatAsState(if (open) 1f else 0f, Motion.bouncyPart())
    Canvas(Modifier.size(CanSize)) { trash(center, lid, tint) }
}

private fun DrawScope.trash(center: Offset, lid: Float, tint: Color) {
    val u = 1.dp.toPx()
    fun at(x: Float, y: Float) = center + Offset(x * u, y * u)
    val body = Path().apply {
        moveTo(at(-8f, -6f).x, at(-8f, -6f).y)
        lineTo(at(-7f, 10f).x, at(-7f, 10f).y)
        quadraticTo(at(-6.8f, 12f).x, at(-6.8f, 12f).y, at(-4.5f, 12f).x, at(-4.5f, 12f).y)
        lineTo(at(4.5f, 12f).x, at(4.5f, 12f).y)
        quadraticTo(at(6.8f, 12f).x, at(6.8f, 12f).y, at(7f, 10f).x, at(7f, 10f).y)
        lineTo(at(8f, -6f).x, at(8f, -6f).y)
    }
    drawPath(body, tint, style = Stroke(2.4f * u, cap = StrokeCap.Round))
    drawLine(tint, at(-2.8f, -1f), at(-2.8f, 7f), 2.2f * u, StrokeCap.Round)
    drawLine(tint, at(2.8f, -1f), at(2.8f, 7f), 2.2f * u, StrokeCap.Round)
    withTransform({ rotate(-34f * lid, at(-11f, -8.5f)) }) {
        drawLine(tint, at(-11f, -8.5f), at(11f, -8.5f), 2.4f * u, StrokeCap.Round)
        drawLine(tint, at(-3.5f, -12f), at(3.5f, -12f), 2.4f * u, StrokeCap.Round)
    }
}

// The shutter's plate, carried along the row by the cookie and coming back in the centre after a fall.
internal fun Modifier.rollingPlate(scene: CaptureScene, full: Boolean, color: () -> Color): Modifier {
    val cookie = scene.cookie
    return graphicsLayer {
        val back = cookie.back
        translationX = cookie.place(scene.geometry).shift.toPx()
        scaleX = RETURNS_FROM + (1f - RETURNS_FROM) * back
        scaleY = scaleX
        val dimmed = if (full) FULL_BUTTON_ALPHA + (1f - FULL_BUTTON_ALPHA) * scene.phase.open else 1f
        alpha = dimmed.coerceIn(0f, 1f) * (back * RETURN_FADES).coerceAtMost(1f)
    }.testTag(CAPTURE_SHUTTER_TAG).drawBehind {
        val turn = cookie.place(scene.geometry).turn
        drawPath(cookiePath(Rect(Offset.Zero, size), ShutterCorner.toPx(), cookie.cookieness, turn), color())
    }
}

internal fun Modifier.goneBesideSides(scene: CaptureScene) = fade { (FACES_GONE - abs(scene.cookie.place(scene.geometry).shift.value)) / FACES_FADE }

internal fun Modifier.flipBounce(cookie: CookieShutter) = graphicsLayer {
    val scale = 1f + 0.3f * cookie.tick.value
    scaleX = scale
    scaleY = scale
}
