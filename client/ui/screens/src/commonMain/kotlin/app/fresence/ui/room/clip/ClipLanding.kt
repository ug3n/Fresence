package app.fresence.ui.room.clip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.clipFirstFrame
import app.fresence.ui.platform.ClipFrames
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlin.time.Duration

internal val ClipLandingPicture = ClipFabSize - PictureInset * 2
private const val CANCEL_REST = 0.001f
private const val LANDING_LIFT = 1.06f
private const val LANDING_PRESS_DAMPING = 0.38f
private const val LANDING_PRESS_REST = 0.004f
private val LandingContact = 0.5.dp
private val LandingFlight = Motion.panel(Motion.RestFraction)
private val LandingPress = Motion.pendulum(LANDING_PRESS_DAMPING, LANDING_PRESS_REST)

// The size leads the travel, so the preview is small before it is near the button.
internal fun landingShrink(travel: Float) = 1f - (1f - travel) * (1f - travel)

@Composable
internal fun rememberClipOverlayScreen(scope: CoroutineScope, control: ClipControl, haptics: Haptics): ClipOverlayScreen {
    val screen = remember(control) { ClipOverlayScreen(scope, control) }
    val density = LocalDensity.current
    screen.haptics = haptics
    screen.contact = with(density) { LandingContact.toPx() }
    screen.coverSide = with(density) { (ClipLandingPicture * 2).roundToPx() }
    return screen
}

internal class ClipOverlayScreen(private val scope: CoroutineScope, private val control: ClipControl) : ClipScreen {
    val leaving = Animatable(0f)
    val landing = ClipLanding(leaving)
    var overlay by mutableStateOf<LayoutCoordinates?>(null)
    var preview by mutableStateOf<LayoutCoordinates?>(null)
    var send by mutableStateOf<LayoutCoordinates?>(null)
    var roomsHeight by mutableIntStateOf(0)
    var contact = 0f
    var coverSide = 0
    lateinit var haptics: Haptics

    override val canFly: Boolean get() = rectIn(overlay, preview) != null && rectIn(overlay, control.fab) != null && send?.isAttached == true

    override val cover: ImageBitmap? get() = landing.cover

    override suspend fun fly(frames: ClipFrames, still: Pair<String, Duration>?) = onScreen {
        landing.reset()
        val home = rectIn(overlay, preview) ?: return@onScreen
        val fab = rectIn(overlay, control.fab) ?: return@onScreen
        val distance = maxOf((fab.center - home.center).getDistance(), home.width - fab.width)
        launch { landing.fly(distance, contact) { haptics.play(Haptic.CLIP_SENT) } }
        still?.let { (file, at) -> launch { landing.cover(frames.frames(file, listOf(at), coverSide).firstOrNull()) } }
    }

    override suspend fun coverWith(file: String) = onScreen { if (landing.cover == null) landing.cover(clipFirstFrame(file, coverSide)) }

    override suspend fun comeBack() = onScreen {
        landing.back()
        landing.reset()
    }

    override suspend fun fadeOut() = onScreen { leaving.animateTo(1f, Motion.page(CANCEL_REST)) }

    override fun play(haptic: Haptic) = haptics.play(haptic)

    private suspend fun onScreen(block: suspend CoroutineScope.() -> Unit) {
        val running = scope.launch(start = CoroutineStart.UNDISPATCHED, block = block)
        try {
            running.join()
        } finally {
            running.cancel()
        }
    }
}

@Stable
internal class ClipLanding(private val travel: Animatable<Float, AnimationVector1D>) {
    val lift = Animatable(1f)
    var cover by mutableStateOf<ImageBitmap?>(null)
        private set
    val coverShown = Animatable(0f)

    suspend fun reset() {
        cover = null
        coverShown.snapTo(0f)
    }

    suspend fun cover(frame: ImageBitmap?) {
        cover = frame ?: return
        coverShown.animateTo(1f, Motion.handoffFade)
    }

    suspend fun fly(distance: Float, contact: Float, onContact: () -> Unit) = coroutineScope {
        launch { lift.animateTo(LANDING_LIFT, Motion.page(CANCEL_REST)) }
        val flown = launch { travel.animateTo(1f, LandingFlight) }
        snapshotFlow { (1f - travel.value) * distance }.first { it <= contact }
        onContact()
        lift.animateTo(1f, LandingPress)
        flown.join()
    }

    suspend fun back() = coroutineScope {
        launch { lift.animateTo(1f, Motion.page(CANCEL_REST)) }
        travel.animateTo(0f, Motion.panel(CANCEL_REST))
    }
}

internal fun inOverlay(overlay: LayoutCoordinates?, node: LayoutCoordinates?, at: (LayoutCoordinates) -> Offset): Offset? {
    if (node == null || !node.isAttached || overlay == null || !overlay.isAttached) return null
    return overlay.localPositionOf(node, at(node))
}

internal fun rectIn(overlay: LayoutCoordinates?, node: LayoutCoordinates?): Rect? =
    inOverlay(overlay, node) { Offset.Zero }?.let { Rect(it, Size(node?.size?.width?.toFloat() ?: 0f, node?.size?.height?.toFloat() ?: 0f)) }

internal fun anchorOf(fab: LayoutCoordinates?, overlay: LayoutCoordinates?): Offset? {
    if (fab == null || !fab.isAttached || overlay == null || !overlay.isAttached) return null
    return overlay.localPositionOf(fab, Offset(fab.size.width / 2f, fab.size.height / 2f))
}
