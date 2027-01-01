package app.fresence.ui.media.capture

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.model.RoomId
import app.fresence.ui.room.clip.ViewfinderFrame
import app.fresence.ui.room.clip.tileShape
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.VideoPalette
import fresence.local.v1.ViewfinderShape
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration

internal const val CAPTURE_FRAME_TAG = "capture-frame"
internal const val CAPTURE_CARD_TAG = "capture-card"
private const val BUILD_FIRST_FROM = 0f
private const val BUILD_SECOND_FROM = 0.12f
private const val BUILD_THIRD_FROM = 0.3f
private const val SQUARE = 1f
private const val UNDECODED = 0f
private const val SHADE_AT_EDGE = 0.7f
private const val SHADE_UNDER_ICONS = 0.55f
private val ShadeFade = 32.dp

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
    val zoomBy: (Float) -> Unit = {},
    val zoomed: () -> Unit = {},
    val flash: () -> Unit = {},
    val sound: () -> Unit = {},
    val flip: () -> Unit = {},
    val gallery: () -> Unit = {},
    val discard: () -> Unit = {},
    val allow: () -> Unit = {},
    val select: (StripItem) -> Unit = {},
    val toggleRoom: (StripItem, RoomId) -> Unit = { _, _ -> },
    val share: (StripItem) -> Unit = {},
    val delete: (StripItem) -> Unit = {},
    // The decode the open picture of [StripItem] still waits for at this side, null when it can be drawn sharp at once.
    val decoding: (StripItem, Int) -> (suspend () -> Unit)? = { _, _ -> null },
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
    val cookie: CookieShutter,
    val page: PageGeometry,
    val opened: OpenedShots,
) {
    // The chosen post, once it is the picture on screen: nothing acts on a post the person has not seen.
    fun onScreen(chosen: StripItem?) = chosen?.takeIf(opened::shows)

    val card get() = lerp(geometry.card, page.card, phase.list)
    val frame get() = lerp(geometry.frame, page.frame, phase.list)
    val shutter get() = lerp(geometry.shutter, page.shutter, phase.list)

    val looking get() = state.stage == CaptureStage.Looking

    fun onCamera(action: () -> Unit) = action.takeIf { state.open && !looking }
}

@Composable
fun CaptureTiles(
    state: CaptureState,
    allShots: CaptureShotsUi,
    geometry: CaptureGeometry,
    meter: CaptureMeter,
    lenses: List<Float>,
    roomName: String,
    actions: CaptureActions,
    picture: ShotPictures,
    preview: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    shutterModifier: Modifier = Modifier,
    page: CapturePage = CapturePage(),
    viewfinder: ViewfinderShape = ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED,
    thrown: Int = 0,
    snapped: Int = 0,
) {
    val shots = remember(allShots) { allShots.onScreen() }
    val flight = rememberThrow(thrown)
    val frame = rememberGraphicsLayer()
    val outline = remember(viewfinder) { ShotOutline(viewfinder) }
    val cookie = rememberCookieShutter(state, geometry, snapped, thrown)
    val phase = capturePhase(state, shots.editing != null)
    val looking = state.stage == CaptureStage.Looking
    val chosen = (if (looking) shots.items.firstOrNull { it.id == page.chosen } else null) ?: shots.items.firstOrNull()
    val shapes = remember { mutableStateMapOf<Any, Float>() }
    val rise = rememberRise(geometry, phase, looking, chosen?.let { shapes[it.id] ?: UNDECODED })
    val listed = remember(geometry, page.rooms.size, rise) { PageGeometry(geometry, page.rooms.size, rise) }
    val closed by remember(phase) { derivedStateOf { phase.open <= 0f } }
    val opened = remember(closed) { OpenedShots() }
    val scene = CaptureScene(state, geometry, captureInk(), phase, actions, shots.editing, cookie, listed, opened)
    val taken = remember { HeldShots() }
    val held = rememberHeldShots(taken, shots.items)
    Box(modifier.fillMaxSize()) {
        if (!closed || state.open) {
            Backdrop(scene)
            Box(Modifier.matchParentSize().insideCard(scene)) {
                CameraFrame(scene, frame, viewfinder, { taken.dim.value }, preview)
                BuiltFrom(BUILD_FIRST_FROM, scene.phase) { SentTiles(scene, shots, roomName) }
                BuiltFrom(BUILD_FIRST_FROM, scene.phase) { FlashTile(scene) }
                BuiltFrom(BUILD_SECOND_FROM, scene.phase) { VoiceTile(scene, meter) }
                BuiltFrom(BUILD_THIRD_FROM, scene.phase) { LensTile(scene, meter.zoom, lenses.ifEmpty { listOf(1f) }) }
                BuiltFrom(BUILD_THIRD_FROM, scene.phase) { LeftTile(scene, shots.full, chosen) }
                BuiltFrom(BUILD_SECOND_FROM, scene.phase) { RightTile(scene, chosen) }
                ShotPage(scene, page, held, chosen, shots.online, picture)
                ClipEditTiles(scene, shots, outline, picture)
            }
        }
        ShutterTile(scene, shutterModifier)
        if (!closed) {
            Box(Modifier.matchParentSize().insideCard(scene)) {
                ThrownShot(scene, { flight.value }, frame)
                DroppedCookie(scene)
                IconsOnCookie(scene)
                FlyingShots(scene, held, chosen, shots.online, outline, telling(picture, shapes), page.player)
                SentCount(scene, held)
            }
            StatusBarShade(scene)
        }
    }
}

// The system icons keep the theme's tone over a risen card, so the theme's surface is what contrasts with them.
@Composable
private fun StatusBarShade(scene: CaptureScene) {
    val bar = scene.geometry.safeTop
    if (bar <= 0.dp) return
    val tone = MaterialTheme.colorScheme.surface
    val shade = remember(tone, bar) {
        Brush.verticalGradient(
            0f to tone.copy(alpha = SHADE_AT_EDGE),
            bar / (bar + ShadeFade) to tone.copy(alpha = SHADE_UNDER_ICONS),
            1f to tone.copy(alpha = 0f),
        )
    }
    Box(Modifier.fillMaxWidth().height(bar + ShadeFade).fade { scene.underStatusBar() }.background(shade))
}

// 0 with the card at rest, 1 at the highest it rises.
private fun CaptureScene.underStatusBar(): Float {
    val risen = geometry.card.top - growingCard().top
    return risen / geometry.highestRise.coerceAtLeast(1.dp)
}

// The page's rise for [shape], the chosen picture's height over its width; [UNDECODED] keeps the rise it has.
@Composable
private fun rememberRise(geometry: CaptureGeometry, phase: CapturePhase, looking: Boolean, shape: Float?): () -> Dp {
    val hidden by remember(phase) { derivedStateOf { phase.list <= 0f } }
    val known = when {
        looking -> (shape ?: SQUARE).takeUnless { it == UNDECODED }
        // A closing page keeps its rise: the newest post takes over as the chosen one and must not move it.
        else -> SQUARE.takeIf { hidden }
    }
    val density = LocalDensity.current
    val target = with(density) { geometry.riseFor(lastKnown(known) ?: SQUARE).toPx() }
    // Nothing of the page is seen yet as it starts to open, so it flies out already risen.
    val risen = animateFloatAsState(target, if (hidden) snap() else Motion.panel(Motion.RestFraction))
    // Whole pixels: a fraction rounds the top and the height apart and the bottom edge trembles.
    return remember(risen, density) { { with(density) { risen.value.roundToInt().toDp() } } }
}

private fun telling(picture: ShotPictures, shapes: MutableMap<Any, Float>): ShotPictures = { item, modifier ->
    picture(item, modifier)
    val shape = this?.shape
    if (shape != null) SideEffect { shapes[item.id] = shape }
}

@Composable
private fun BuiltFrom(open: Float, phase: CapturePhase, tiles: @Composable () -> Unit) {
    val ahead = remember(open, phase) { { phase.open > open && phase.open < 1f } }
    CompositionLocalProvider(LocalBuiltAhead provides ahead, content = tiles)
}

private fun CaptureScene.growingCard() = lerp(around(geometry.shutter, RoomButton), card, phase.open)

private fun Modifier.insideCard(scene: CaptureScene) = clippedToCard(scene).graphicsLayer {
    val whole = scene.card
    val card = scene.growingCard()
    val shrunk = card.width / whole.width
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = (card.left - whole.left * shrunk).toPx()
    translationY = (card.top - whole.top * shrunk).toPx()
    scaleX = shrunk
    scaleY = shrunk
}

private fun Modifier.clippedToCard(scene: CaptureScene) = drawWithContent {
    if (scene.phase.open >= 1f) {
        drawContent()
        return@drawWithContent
    }
    val card = scene.growingCard()
    val bounds = Rect(card.left.toPx(), card.top.toPx(), card.right.toPx(), card.bottom.toPx())
    val corner = CornerRadius(min(CardCorner.toPx(), bounds.minDimension / 2))
    clipPath(Path().apply { addRoundRect(RoundRect(bounds, corner)) }) { this@drawWithContent.drawContent() }
}

@Composable
private fun BoxScope.Backdrop(scene: CaptureScene) {
    Box(Modifier.matchParentSize().fade { scene.phase.open * SCRIM }.background(MaterialTheme.colorScheme.surface))
    Box(Modifier.at { scene.growingCard() }.testTag(CAPTURE_CARD_TAG).background(scene.ink.page, RoundedCornerShape(CardCorner)))
}

@Composable
private fun CameraFrame(scene: CaptureScene, recorded: GraphicsLayer, viewfinder: ViewfinderShape, dim: () -> Float, preview: @Composable (Modifier) -> Unit) {
    val phase = scene.phase
    val cut = remember(viewfinder) { Modifier.cutTo(viewfinder) }
    val live by remember(phase, scene.state.blocked) { derivedStateOf { scene.state.blocked == null || phase.blocked < 1f } }
    Box(
        Modifier.at { scene.frame }.testTag(CAPTURE_FRAME_TAG).graphicsLayer {
            alpha = phase.framed
            clip = true
            shape = RoundedCornerShape(TileCorner)
        },
    ) {
        // Cut inside the recording, so a thrown clip leaves in the shape it was seen in.
        if (live) {
            Box(Modifier.fillMaxSize().recordedTo(recorded).then(cut).background(scene.ink.tile)) { preview(Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().then(cut).drawBehind { drawRect(VideoPalette.CameraBackdrop, alpha = dim()) })
        }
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
