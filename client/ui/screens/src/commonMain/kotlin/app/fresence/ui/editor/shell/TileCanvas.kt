package app.fresence.ui.editor.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileSketch
import app.fresence.ui.factory.DrawStage
import app.fresence.ui.factory.MOSAIC_WHOLE_AT
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.MosaicPush
import app.fresence.ui.factory.TileMosaic
import app.fresence.ui.factory.TileSlots
import app.fresence.ui.factory.TileWait
import app.fresence.ui.factory.TileWaitEvent
import app.fresence.ui.factory.TileWaitState
import app.fresence.ui.factory.atWork
import app.fresence.ui.factory.onCanvas
import app.fresence.ui.factory.part
import app.fresence.ui.factory.pushesMosaic
import app.fresence.ui.factory.rememberMadeTile
import app.fresence.ui.factory.rememberMosaicClock
import app.fresence.ui.factory.tile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.tile_wait_drawing
import app.fresence.ui.resources.tile_wait_fold
import app.fresence.ui.resources.tile_wait_looking
import app.fresence.ui.resources.tile_wait_reading
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.blockTouches
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Glare
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val TILE_CANVAS_TAG = "tile_canvas"
internal const val TILE_FOLD_TAG = "tile_fold"

private val CanvasMost = 420.dp
private val CanvasLeast = 160.dp
private val CanvasMargin = 32.dp
private val WordsRoom = 200.dp
private val WordsGap = 16.dp
private val CanvasCorner = 48.dp
private val SlotCorner = 22.dp
private val FlightShadow = 14.dp
private val RingOut = 5.dp
private val RingCorner = 27.dp
private val RingWidth = 2.5.dp
private val BarWidth = 333.dp
private val BarHeight = 8.dp
private const val SHEEN_ALPHA = 0.26f
private const val WORDS_LEAVE_MS = 350
private const val FLY_AT = 2700
private const val PROGRESS_MS = 45_000f
private const val NO_DRAWING_AFTER_MS = 8_000

/** The wait as one editor shows it: where the canvas stands and how far it has gone to its cell. */
@Stable
internal class TileWaiting(val state: TileWaitState, val tiles: CustomTiles, ask: EditorAsk, private val shown: State<TileWait>) {
    var ask by mutableStateOf(ask)
    val wait get() = shown.value
    val slots = state.slots
    val away = Animatable(1f)
    val appear = Animatable(0f)
    var area by mutableStateOf(Rect.Zero)
    val up by derivedStateOf { appear.value > 0f && away.value < 1f }

    /** How much of the card and the field shows from behind the canvas. */
    val behind get() = 1f - appear.value * (1f - away.value)
}

@Composable
internal fun rememberTileWaiting(ask: EditorAsk?, tiles: CustomTiles?): TileWaiting? {
    if (ask == null || tiles == null) return null
    val state = ask.state.waits
    val shown = state.wait.collectAsStateWithLifecycle()
    return remember(state, tiles) { TileWaiting(state, tiles, ask, shown) }.also { it.ask = ask }
}

/** The canvas of the wait over the middle of the editor and its flight into the cell of the gallery. */
@Composable
internal fun TileCanvasLayer(waiting: TileWaiting) {
    val wait = waiting.wait
    var held by remember(waiting) { mutableStateOf<String?>(null) }
    var drawing by remember(waiting) { mutableStateOf<TileWait.Drawing?>(null) }
    var landed by remember(waiting) { mutableStateOf<String?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    MoveCanvas(waiting, held) { held = it }
    SideEffect {
        if (wait is TileWait.Drawing) drawing = wait
        waiting.slots.drawing = (wait as? TileWait.Drawing)?.tile
        waiting.slots.sketch = (wait as? TileWait.Drawing)?.sketch
        waiting.slots.covered = held.takeIf { waiting.up }
    }
    LaunchedEffect(waiting, wait) {
        if (wait !is TileWait.Made || !wait.folded) return@LaunchedEffect
        snapshotFlow { waiting.slots.bounds[wait.tile]?.takeUnless { it.isEmpty } }.filterNotNull().first()
        landed = wait.tile
        waiting.state.send(TileWaitEvent.Seen)
    }
    Box(Modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }) {
        val last = drawing
        val tile = held
        val staged = waiting.up || wait is TileWait.Made && !wait.folded
        if (tile != null && last != null && staged) CanvasStage(waiting, tile, last, { origin }, { landed = tile }, Modifier.matchParentSize())
        landed?.let { SlotRing(waiting.slots, it, { origin }) { landed = null } }
    }
}

@Composable
private fun MoveCanvas(waiting: TileWaiting, held: String?, hold: (String?) -> Unit) {
    val keep by rememberUpdatedState(hold)
    val tile = waiting.wait.tile
    val onCanvas = waiting.wait.onCanvas
    LaunchedEffect(waiting, tile, onCanvas) {
        when {
            tile == null -> {
                if (waiting.up) waiting.appear.animateTo(0f, Motion.swapOut)
                waiting.appear.snapTo(0f)
                waiting.away.snapTo(1f)
                keep(null)
            }

            tile != held -> {
                keep(tile)
                waiting.appear.snapTo(0f)
                waiting.away.snapTo(if (onCanvas) 0f else 1f)
                if (onCanvas) waiting.appear.animateTo(1f, Motion.swapIn)
            }

            else -> {
                if (onCanvas) waiting.appear.snapTo(1f)
                waiting.away.animateTo(if (onCanvas) 0f else 1f, Motion.tileFlight)
            }
        }
    }
}

@Composable
private fun CanvasStage(
    waiting: TileWaiting,
    tile: String,
    drawing: TileWait.Drawing,
    origin: () -> Offset,
    onLand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = LocalNow.current
    val turn = remember(tile) { Turn(tile) }
    val clock = rememberMosaicClock(tile, turn.done?.plus(FLY_AT)) { (now.value - drawing.startedAt).inWholeMilliseconds.toInt() }
    turn.clock = clock
    SideEffect { turn.sketch = drawing.sketch }
    val scene = rememberDrawnScene(waiting, tile)
    val layer = rememberGraphicsLayer()
    TurnsIntoTile(waiting, turn, scene != null, layer, onLand)
    val home = with(LocalDensity.current) { canvasHome(waiting.area) }
    Box(modifier) {
        CanvasBlocker(waiting.area, origin)
        CanvasField(waiting, turn, home, origin, scene, layer)
        CanvasCaption(waiting, drawing, turn, home, origin)
    }
}

/** The blocks of one run and the moment they turn into its tile. */
@Stable
private class Turn(val tile: String) {
    lateinit var clock: State<Int>
    var done by mutableStateOf<Int?>(null)
    var sketch by mutableStateOf<TileSketch?>(null)
    var picture by mutableStateOf<ImageBitmap?>(null)
    val whole by derivedStateOf { done?.let { clock.value >= it + MOSAIC_WHOLE_AT } == true }
}

private val TileWaiting.finishing get() = (wait as? TileWait.Made)?.folded == false

@Composable
private fun rememberDrawnScene(waiting: TileWaiting, tile: String): Scene? {
    val view by waiting.tiles.view.collectAsStateWithLifecycle()
    val custom = view.tiles.firstOrNull { it.id == tile && it.versions.isNotEmpty() }
    val drawn = if (waiting.finishing && custom != null) rememberMadeTile(waiting.tiles, custom).drawings[MadeTileSize] else null
    return remember(drawn) { drawn?.let(::sceneOf) }
}

@Composable
private fun TurnsIntoTile(waiting: TileWaiting, turn: Turn, drawable: Boolean, layer: GraphicsLayer, onLand: () -> Unit) {
    val landing by rememberUpdatedState(onLand)
    val finishing = waiting.finishing
    LaunchedEffect(finishing, drawable) {
        if (!finishing || turn.picture != null) return@LaunchedEffect
        if (drawable) {
            awaitDrawn(2)
            turn.picture = layer.toImageBitmap()
            turn.done = turn.clock.value
        } else {
            val since = turn.clock.value
            snapshotFlow { turn.clock.value >= since + NO_DRAWING_AFTER_MS }.first { it }
            waiting.state.send(TileWaitEvent.Seen)
        }
    }
    LaunchedEffect(turn.done) {
        val end = turn.done ?: return@LaunchedEffect
        snapshotFlow { turn.clock.value >= end + FLY_AT }.first { it }
        waiting.away.animateTo(1f, Motion.tileFlight)
        landing()
        waiting.state.send(TileWaitEvent.Seen)
    }
}

private fun Density.canvasHome(area: Rect): Rect {
    val side = minOf(area.width.toDp() - CanvasMargin * 2, area.height.toDp() - WordsRoom, CanvasMost).coerceAtLeast(CanvasLeast).toPx()
    val top = area.top + ((area.height - side - WordsRoom.toPx()) / 2).coerceAtLeast(0f)
    return Rect(Offset(area.center.x - side / 2, top), Size(side, side))
}

@Composable
private fun CanvasBlocker(area: Rect, origin: () -> Offset) {
    val (width, height) = with(LocalDensity.current) { area.width.toDp() to area.height.toDp() }
    Box(Modifier.offset { (area.topLeft - origin()).round() }.size(width, height).blockTouches())
}

@Composable
private fun CanvasField(waiting: TileWaiting, turn: Turn, home: Rect, origin: () -> Offset, scene: Scene?, layer: GraphicsLayer) {
    val push = remember(turn) { MosaicPush() }
    LaunchedEffect(turn.done) { if (turn.done != null) push.leave() }
    val side = with(LocalDensity.current) { home.width.toDp() }
    Box(Modifier.requiredSize(side).graphicsLayer { flies(waiting, turn.tile, home, origin()) }.testTag(TILE_CANVAS_TAG)) {
        val pushes = if (turn.done == null) Modifier.pushesMosaic(push) else Modifier
        TileMosaic({ turn.clock.value }, Modifier.fillMaxSize().then(pushes), { turn.done }, { turn.sketch }, turn.picture, push)
        if (scene != null) {
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    if (turn.whole) drawLayer(layer)
                },
            ) { SceneTile(scene, Modifier.fillMaxSize(), turnable = false) }
        }
        if (turn.whole) Sheen()
    }
}

/** From `home` in the middle of the editor to the cell of the tile, as far as the canvas is away. */
private fun GraphicsLayerScope.flies(waiting: TileWaiting, tile: String, home: Rect, origin: Offset) {
    val slot = waiting.slots.bounds[tile]?.takeUnless { it.isEmpty }
    val gone = waiting.away.value
    val rect = slot?.let { lerp(home, it, gone) } ?: home
    translationX = rect.left - origin.x
    translationY = rect.top - origin.y
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = rect.width / home.width
    scaleY = rect.height / home.height
    alpha = waiting.appear.value * if (slot == null) 1f - gone else 1f
    shape = RoundedCornerShape(lerp(CanvasCorner.toPx(), SlotCorner.toPx(), gone) / scaleX)
    clip = true
    shadowElevation = FlightShadow.toPx() * sin(gone.coerceIn(0f, 1f) * PI.toFloat())
}

@Composable
private fun CanvasCaption(waiting: TileWaiting, drawing: TileWait.Drawing, turn: Turn, home: Rect, origin: () -> Offset) {
    val area = waiting.area
    val width = with(LocalDensity.current) { area.width.toDp() }
    Box(
        Modifier.offset {
            IntOffset((area.left - origin().x).roundToInt(), (home.bottom + WordsGap.toPx() - origin().y).roundToInt())
        }.width(width).graphicsLayer { alpha = waiting.appear.value * (1f - waiting.away.value * 3f).coerceIn(0f, 1f) },
        Alignment.TopCenter,
    ) {
        if (turn.whole) {
            Text((waiting.wait as? TileWait.Made)?.name.orEmpty(), Modifier.fadesInOnce(), style = MaterialTheme.typography.headlineSmall)
        } else {
            CanvasWords(waiting, drawing, { turn.clock.value }, turn.done)
        }
    }
}

@Composable
private fun Modifier.fadesInOnce(): Modifier {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(shown) { shown.animateTo(1f, Motion.swapIn) }
    return graphicsLayer { alpha = shown.value }
}

@Composable
private fun CanvasWords(waiting: TileWaiting, drawing: TileWait.Drawing, clock: () -> Int, done: Int?) {
    val colors = MaterialTheme.colorScheme
    val middle by waiting.ask.state.middle.collectAsStateWithLifecycle()
    val request = middle.atWork?.takeIf { it.id == drawing.tile }
    var wish by remember(drawing.tile) { mutableStateOf("") }
    SideEffect { request?.let { wish = it.wish.text } }
    Column(
        Modifier.graphicsLayer {
            val leave = done?.let { part(clock(), it, WORDS_LEAVE_MS) } ?: 0f
            alpha = 1f - leave
            translationY = WordsGap.toPx() * leave
        },
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        KeyedContent(
            drawing.stage,
            transitionSpec = {
                fadeIn(Motion.swapIn) + slideInVertically(Motion.disclose()) { it / 2 } togetherWith
                    fadeOut(Motion.swapOut) + slideOutVertically(Motion.disclose()) { -it / 2 }
            },
            contentAlignment = Alignment.Center,
            contentKey = { it },
            label = "tile-stage",
        ) { stage ->
            val title = when (stage) {
                DrawStage.READING -> Res.string.tile_wait_reading
                DrawStage.DRAWING -> Res.string.tile_wait_drawing
                DrawStage.LOOKING -> Res.string.tile_wait_looking
            }
            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            if (wish.isEmpty()) drawing.agent else "${drawing.agent}, $wish",
            Modifier.padding(horizontal = CanvasMargin),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Canvas(Modifier.padding(vertical = 8.dp).size(BarWidth, BarHeight)) {
            val filled = 1f - exp(-clock() / PROGRESS_MS)
            val round = CornerRadius(size.height / 2)
            drawRoundRect(colors.outlineVariant, cornerRadius = round)
            drawRoundRect(colors.primary, size = Size(size.width * filled.coerceAtLeast(0.02f), size.height), cornerRadius = round)
        }
        if (done == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ waiting.state.send(TileWaitEvent.Fold) }, Modifier.testTag(TILE_FOLD_TAG)) {
                    Symbol("close_fullscreen")
                    Text(stringResource(Res.string.tile_wait_fold), Modifier.padding(start = 8.dp))
                }
                if (request != null) {
                    TextButton({ waiting.ask.state.stop(waiting.ask.card, request) }) { Text(stringResource(Res.string.factory_stop)) }
                }
            }
        }
    }
}

@Composable
private fun Sheen() {
    val passed = remember { Animatable(0f) }
    LaunchedEffect(passed) { passed.animateTo(1f, Motion.tileSheen) }
    Canvas(Modifier.fillMaxSize()) {
        if (passed.value >= 1f) return@Canvas
        val at = size.width * (passed.value * 3f - 1f)
        val band = Brush.linearGradient(
            listOf(Color.Transparent, Glare.copy(alpha = SHEEN_ALPHA), Color.Transparent),
            Offset(at - size.width / 3, 0f),
            Offset(at + size.width / 3, size.height / 3),
        )
        drawRect(band)
    }
}

@Composable
private fun SlotRing(slots: TileSlots, tile: String, origin: () -> Offset, onFade: () -> Unit) {
    val ring = MaterialTheme.colorScheme.primary
    val faded by rememberUpdatedState(onFade)
    val shown = remember(tile) { Animatable(0f) }
    LaunchedEffect(shown) {
        shown.animateTo(0f, Motion.tileRing)
        faded()
    }
    Canvas(Modifier.fillMaxSize()) {
        val slot = slots.bounds[tile]?.takeUnless { it.isEmpty }?.translate(-origin())?.inflate(RingOut.toPx()) ?: return@Canvas
        drawRoundRect(ring.copy(alpha = shown.value), slot.topLeft, slot.size, CornerRadius(RingCorner.toPx()), Stroke(RingWidth.toPx()))
    }
}
