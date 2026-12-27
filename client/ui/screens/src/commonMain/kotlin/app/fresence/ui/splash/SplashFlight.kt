package app.fresence.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val UnderSplashWait = 5.seconds

// Outlasts the launch entry's own waits for the card and for steady frames.
private val HeldWait = 2500.milliseconds

private const val VIEWPORT = 108f
private const val RING_WIDTH = 3.11f
private const val LETTER_POINTS = 72
private const val WAVE_POINTS = 180
private const val WAVES_FROM = 0.97f
private const val LETTER_FROM = 0.55f
private val LandedRing = 2.dp

// The end frame of drawable/splash_icon.xml; SplashLandingTest holds the two equal.
internal const val SPLASH_OUTER_RING =
    "M54.0 27.5 C55.3 27.5 56.7 28.1 57.7 29.2 C59.0 30.6 61.1 31.2 63.0 30.6 C65.8 29.7 68.8 31.4 69.5 34.3 " +
        "C69.9 36.3 71.4 37.8 73.3 38.2 C76.2 38.8 78.0 41.8 77.1 44.7 C76.5 46.5 77.0 48.6 78.5 49.9 " +
        "C80.7 51.9 80.7 55.4 78.5 57.4 C77.0 58.8 76.5 60.8 77.1 62.7 C78.0 65.5 76.2 68.5 73.3 69.2 " +
        "C71.4 69.6 69.9 71.1 69.5 73.0 C68.8 76.0 65.8 77.7 63.0 76.8 C61.1 76.2 59.0 76.7 57.7 78.2 " +
        "C55.7 80.4 52.2 80.4 50.2 78.2 C48.9 76.7 46.8 76.2 44.9 76.8 C42.1 77.7 39.1 76.0 38.5 73.0 " +
        "C38.0 71.1 36.5 69.6 34.6 69.2 C31.7 68.5 29.9 65.5 30.9 62.7 C31.5 60.8 30.9 58.8 29.4 57.4 " +
        "C27.2 55.4 27.2 51.9 29.4 49.9 C30.9 48.6 31.5 46.5 30.9 44.7 C29.9 41.8 31.7 38.8 34.6 38.2 " +
        "C36.5 37.8 38.0 36.3 38.5 34.3 C39.1 31.4 42.1 29.7 44.9 30.6 C46.8 31.2 48.9 30.6 50.2 29.2 " +
        "C51.2 28.1 52.6 27.5 54.0 27.5 Z"

internal const val SPLASH_MIDDLE_RING =
    "M54.0 36.7 C55.3 36.7 56.6 37.1 57.6 38.1 C58.6 39.0 60.0 39.5 61.4 39.5 C64.2 39.4 66.6 41.4 67.0 44.1 " +
        "C67.2 45.5 67.9 46.8 69.0 47.7 C71.2 49.4 71.8 52.4 70.3 54.8 C69.5 56.0 69.3 57.4 69.6 58.8 " +
        "C70.1 61.5 68.6 64.2 65.9 65.1 C64.6 65.5 63.5 66.5 62.8 67.7 C61.5 70.2 58.6 71.2 56.0 70.2 " +
        "C54.7 69.7 53.2 69.7 51.9 70.2 C49.3 71.2 46.4 70.2 45.1 67.7 C44.4 66.5 43.3 65.5 42.0 65.1 " +
        "C39.3 64.2 37.8 61.5 38.3 58.8 C38.6 57.4 38.4 56.0 37.6 54.8 C36.2 52.4 36.7 49.4 38.9 47.7 " +
        "C40.0 46.8 40.7 45.5 40.9 44.1 C41.3 41.4 43.7 39.4 46.5 39.5 C47.9 39.5 49.3 39.0 50.3 38.1 " +
        "C51.4 37.1 52.7 36.7 54.0 36.7 Z"

internal const val SPLASH_CENTER =
    "M64.3 55.8 C64.7 58.6 63.0 61.3 60.2 62.1 C59.4 62.4 58.6 62.8 57.9 63.5 C57.9 63.5 57.9 63.5 57.9 63.5 " +
        "C56.8 64.6 55.3 65.1 53.9 65.1 C53.2 65.0 52.6 64.9 52.0 64.7 C51.3 64.4 50.6 64.0 50.0 63.5 " +
        "C49.4 62.9 48.7 62.4 47.9 62.2 C47.8 62.2 47.8 62.1 47.7 62.1 C47.7 62.1 47.7 62.1 47.7 62.1 " +
        "C47.5 62.1 47.4 62.0 47.2 62.0 C44.7 61.0 43.2 58.4 43.7 55.8 C43.7 55.7 43.7 55.5 43.8 55.3 " +
        "C43.8 55.3 43.8 55.2 43.8 55.2 C44.0 54.4 44.0 53.6 43.8 52.8 C43.8 52.7 43.8 52.7 43.8 52.6 " +
        "C43.8 52.6 43.7 52.6 43.7 52.6 C43.7 52.4 43.7 52.3 43.7 52.1 C43.2 49.3 44.9 46.6 47.7 45.8 " +
        "C48.5 45.6 49.3 45.1 50.0 44.5 C50.0 44.4 50.0 44.4 50.0 44.4 C51.2 43.3 52.6 42.8 54.1 42.8 " +
        "C54.7 42.9 55.3 43.0 56.0 43.2 C56.7 43.5 57.3 43.9 57.9 44.4 C58.5 45.0 59.2 45.5 60.1 45.7 " +
        "C60.1 45.8 60.2 45.8 60.2 45.8 C60.2 45.8 60.2 45.8 60.2 45.8 C60.4 45.8 60.5 45.9 60.7 45.9 " +
        "C63.2 46.9 64.7 49.5 64.3 52.1 C64.2 52.3 64.2 52.4 64.2 52.6 C64.1 52.6 64.1 52.7 64.1 52.7 " +
        "C63.9 53.5 63.9 54.3 64.1 55.1 C64.1 55.2 64.1 55.2 64.2 55.3 C64.2 55.3 64.2 55.3 64.2 55.3 " +
        "C64.2 55.5 64.2 55.6 64.3 55.8 Z"

internal class RingDrawing(val scale: Float, val degrees: Float, val alpha: Float)

internal fun outerRing(x: Float, gather: Float, wave: Float): RingDrawing {
    val near = x.coerceIn(0f, 1f)
    return RingDrawing(lerp(1f, 0.42f, gather) + wave * 11f, near * 30f + wave * 20f, lerp(0.3f, 0.6f, near) * (1f - wave))
}

internal fun middleRing(x: Float, gather: Float, wave: Float): RingDrawing =
    RingDrawing(lerp(1f, 0.5f, gather) + wave * 13f, -x.coerceIn(0f, 1f) * 40f - wave * 24f, 0.6f * (1f - wave))

internal fun letterCenter(from: Offset, to: Offset, x: Float, y: Float) = Offset(lerp(from.x, to.x, x), lerp(from.y, to.y, y))

// The splash shape, given around its centre in viewport units, turning into the avatar's circle. Returns pixels.
internal fun letterBody(shape: List<Offset>, unit: Float, radius: Float, x: Float): List<Offset> {
    val near = x.coerceIn(0f, 1f)
    return shape.map {
        val angle = atan2(it.y, it.x)
        val from = it * unit
        from + (Offset(cos(angle), sin(angle)) * radius - from) * near
    }
}

private fun centered(data: String): Path = PathParser().parsePathString(data).toPath().apply { translate(Offset(-VIEWPORT / 2, -VIEWPORT / 2)) }

private fun Path.points(count: Int): List<Offset> {
    val measure = PathMeasure().also { it.setPath(this, true) }
    return List(count) { measure.getPosition(measure.length * it / count) }
}

private class Ring(data: String) {
    val path = centered(data)
    val points = path.points(WAVE_POINTS).let { it + it.first() }
}

private class SplashShapes {
    val outer = Ring(SPLASH_OUTER_RING)
    val middle = Ring(SPLASH_MIDDLE_RING)
    val center = centered(SPLASH_CENTER)
    val centerPoints = center.points(LETTER_POINTS)
    private val letter = Path()

    fun letter(points: List<Offset>): Path = letter.apply {
        rewind()
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
        close()
    }
}

private inline fun DrawScope.placed(at: Offset, scale: Float, degrees: Float, draw: DrawScope.() -> Unit) = withTransform({
    translate(at.x, at.y)
    rotate(degrees, Offset.Zero)
    scale(scale, scale, Offset.Zero)
}, draw)

private class Flight {
    val cover = Animatable(1f)
    val x = Animatable(0f)
    val y = Animatable(0f)
    val gather = Animatable(0f)
    val waves = List(2) { Animatable(0f) }
    private var lastPlace: Rect? = null

    fun place(landing: SplashLanding): Rect? {
        landing.avatar?.takeIf { it.isAttached }?.let { lastPlace = Rect(it.positionInWindow(), it.size.toSize()) }
        return lastPlace
    }

    suspend fun play(landing: SplashLanding) {
        if (!awaitUntil(UnderSplashWait) { landing.phase != LandingPhase.UnderSplash }) return landing.on(LandingEvent.Expired)
        if (!awaitUntil(HeldWait) { landing.phase !is LandingPhase.Held }) landing.on(LandingEvent.Expired)
        if (landing.phase is LandingPhase.Flying) fly(landing)
        if (landing.phase is LandingPhase.Fading) cover.animateTo(0f, Motion.launchReveal)
        landing.on(LandingEvent.Finished)
    }

    private suspend fun fly(landing: SplashLanding) = coroutineScope {
        launch { cover.animateTo(0f, Motion.launchReveal) }
        launch {
            snapshotFlow { x.value }.first { it > WAVES_FROM }
            waves.forEachIndexed { i, wave -> launch { wave.animateTo(1f, Motion.launchWave(i)) } }
        }
        coroutineScope {
            launch { x.animateTo(1f, Motion.settle) }
            launch { y.animateTo(1f, Motion.launchDrop) }
            launch { gather.animateTo(1f, Motion.launchGather) }
        }
        landing.on(LandingEvent.Finished)
    }
}

private val LandingPhase.frame: SplashFrame?
    get() = when (this) {
        is LandingPhase.Held -> frame
        is LandingPhase.Flying -> frame
        is LandingPhase.Fading -> frame
        is LandingPhase.Waving -> frame
        LandingPhase.UnderSplash, LandingPhase.Gone -> null
    }

private fun DrawScope.icon(shapes: SplashShapes, frame: SplashFrame, at: Offset, alpha: Float) {
    val unit = frame.iconInWindow.width / VIEWPORT
    ring(shapes.outer.path, at, unit, outerRing(0f, 0f, 0f), frame.ink, RING_WIDTH * unit, alpha)
    ring(shapes.middle.path, at, unit, middleRing(0f, 0f, 0f), frame.ink, RING_WIDTH * unit, alpha)
    placed(at, unit, 0f) { drawPath(shapes.center, frame.ink, alpha = alpha) }
}

private fun DrawScope.ring(shape: Path, at: Offset, unit: Float, ring: RingDrawing, ink: Color, width: Float, alpha: Float = 1f) {
    val scale = unit * ring.scale
    placed(at, scale, ring.degrees) { drawPath(shape, ink, alpha = ring.alpha * alpha, style = Stroke(width / scale)) }
}

// A stroked path is rasterized over its whole bounds, up to the screen for a wave; its lines are not.
private fun DrawScope.flyingRing(shape: Ring, at: Offset, unit: Float, ring: RingDrawing, ink: Color, width: Float, wave: Float) {
    if (wave >= 1f) return
    if (wave == 0f) return ring(shape.path, at, unit, ring, ink, width)
    val scale = unit * ring.scale
    placed(at, scale, ring.degrees) { drawPoints(shape.points, PointMode.Polygon, ink, width / scale, alpha = ring.alpha) }
}

private fun DrawScope.inFlight(shapes: SplashShapes, flight: Flight, frame: SplashFrame, from: Offset, place: Rect, body: Color?) {
    val unit = frame.iconInWindow.width / VIEWPORT
    val x = flight.x.value
    val gather = flight.gather.value
    val at = letterCenter(from, place.center, x, flight.y.value)
    val width = lerp(RING_WIDTH * unit, LandedRing.toPx(), gather)
    val (outer, middle) = flight.waves.map { it.value }
    flyingRing(shapes.outer, at, unit, outerRing(x, gather, outer), frame.ink, width, outer)
    flyingRing(shapes.middle, at, unit, middleRing(x, gather, middle), frame.ink, width, middle)
    if (body == null) return
    val letter = shapes.letter(letterBody(shapes.centerPoints, unit, place.width / 2, x))
    placed(at, 1f, 0f) { drawPath(letter, lerp(frame.ink, body, x.coerceIn(0f, 1f))) }
}

private fun DrawScope.landingFrame(landing: SplashLanding, shapes: SplashShapes, flight: Flight, origin: Offset, body: Color) {
    val now = landing.phase
    val frame = now.frame ?: landing.expected.takeIf { now == LandingPhase.UnderSplash } ?: return
    val from = frame.iconInWindow.center - origin
    val cover = flight.cover.value
    if (cover > 0f) drawRect(frame.background, alpha = cover)
    when (now) {
        LandingPhase.UnderSplash -> icon(shapes, frame, from, 1f)
        LandingPhase.Gone -> Unit
        is LandingPhase.Held -> {
            icon(shapes, frame, from, 1f)
            landing.drawn()
        }
        is LandingPhase.Fading -> icon(shapes, frame, from, cover)
        is LandingPhase.Flying, is LandingPhase.Waving -> {
            val place = flight.place(landing)?.translate(-origin) ?: return
            inFlight(shapes, flight, frame, from, place, body.takeIf { now is LandingPhase.Flying })
        }
    }
}

private fun Modifier.skipOnTouch(landing: SplashLanding, blocks: Boolean): Modifier = if (!blocks) {
    this
} else {
    pointerInput(landing) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial).consume()
            landing.on(LandingEvent.Touch)
        }
    }
}

@Composable
private fun FlyingLetter(landing: SplashLanding, flight: Flight, frame: SplashFrame, origin: () -> Offset) {
    Box(
        Modifier.graphicsLayer {
            val place = flight.place(landing)
            val x = flight.x.value
            alpha = if (place == null) 0f else ((x - LETTER_FROM) / (1f - LETTER_FROM)).coerceIn(0f, 1f)
            if (place == null) return@graphicsLayer
            val at = letterCenter(frame.iconInWindow.center, place.center, x, flight.y.value) - origin()
            translationX = at.x - size.width / 2
            translationY = at.y - size.height / 2
        },
    ) {
        landing.letter()
    }
}

// The app under the system splash of a first launch: the letter flies to the avatar found inside [content].
@Composable
fun SplashFlightHost(landing: SplashLanding?, dynamicColors: DynamicColors?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().splashLanding(landing)) {
        content()
        if (landing != null) FresenceTheme(dynamicColors) { SplashFlight(landing) }
    }
}

// The system splash's last frame, held over the app, then the letter leaving it for the card.
@Composable
private fun SplashFlight(landing: SplashLanding) {
    if (landing.phase == LandingPhase.Gone) return
    val flight = remember(landing) { Flight() }
    val shapes = remember { SplashShapes() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val body = MaterialTheme.colorScheme.secondaryContainer
    LaunchedEffect(landing) { flight.play(landing) }
    val phase = landing.phase
    val blocks = phase !is LandingPhase.Waving
    Box(Modifier.fillMaxSize()) {
        val canvas = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }
        Canvas(canvas.skipOnTouch(landing, blocks)) { landingFrame(landing, shapes, flight, origin, body) }
        if (phase is LandingPhase.Flying) FlyingLetter(landing, flight, phase.frame) { origin }
    }
}
