package app.fresence.card.scene

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalLoopTimes
import app.fresence.card.motion.onPlacedAtRest
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.card.motion.withinAnimationLimit
import app.fresence.uikit.frameAfter
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.Tap
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val NANOS = 1_000_000_000f
private const val NANOS_PER_MS = 1_000_000L
private const val MAX_FRAME_S = 0.1f
private const val FIRST_FRAME_S = 1f / 60f
private val LivingPause = 20.milliseconds
private val EveryTap: (Tap) -> Boolean = { true }

@Composable
fun rememberSceneMeasure(): (text: String, face: String) -> Float {
    val texts = rememberSceneTexts()
    return remember(texts) { texts::measure }
}

@Composable
fun SceneTile(
    scene: Scene,
    modifier: Modifier = Modifier,
    pause: Duration = LivingPause,
    cell: Dp? = null,
    wallMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    words: (Scene) -> String = { "" },
    onTap: ((Tap) -> Unit)? = null,
    takes: (Tap) -> Boolean = EveryTap,
    turnable: Boolean = true,
    refused: (@Composable (CanvasPicture.Refused) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val texts = rememberSceneTexts()
    val loop = LocalLoopTimes.current?.scene
    val player = remember(texts, loop) { ScenePlayer(texts, loop) }
    val clock by rememberUpdatedState(wallMs)
    val frame = remember { mutableIntStateOf(0) }
    val presence = rememberScreenPresence()
    val shown = presence.visible
    val animationsOn = animationsOn()
    val moving = tileMotion() && animationsOn
    SideEffect { player.moves = moving }
    val turns = turnable && scene.back != null
    val side = rememberSceneSide(shown, turns)
    val face = side.face(scene)
    val canvases = rememberSceneCanvases(face, colors, back = face !== scene)
    val content = rememberPlayed(player, face, colors, wallMs, canvases, animate = shown && moving)
    val paused = LocalLivePaused.current
    val awake = plays(wants = withinAnimationLimit(shown && moving && player.loops)) { tile ->
        Modifier.onPlacedAtRest(paused) {
            val root = it.findRootCoordinates().size
            val centre = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
            tile.distance = (centre - Offset(root.width / 2f, root.height / 2f)).getDistance()
        }
    }
    LaunchedEffect(player, content, shown, moving, awake.plays, pause) {
        if (!awake.plays) player.rest()
        player.tell(clock())
        frame.intValue++
        if (shown) player.run(moving, awake.plays, pause, clock) { frame.intValue++ }
    }
    val read = {
        content.hashCode()
        frame.intValue
        Unit
    }
    val sized = if (cell == null) {
        Modifier
    } else {
        Modifier.sceneSized(cell) {
            read()
            player.extent
        }
    }
    val refusal = canvases.values.firstNotNullOfOrNull { it.refused }
    if (refusal != null && refused != null) return Box(modifier, propagateMinConstraints = true) { refused(refusal) }
    SceneFace(
        face = face,
        side = side.takeIf { turns },
        player = player,
        texts = texts,
        moving = moving,
        words = words,
        onTap = onTap,
        takes = takes,
        wallMs = wallMs,
        read = read,
        modifier = modifier.then(presence.tracker).then(awake.tracker).then(sized),
    )
}

@Composable
private fun rememberPlayed(
    player: ScenePlayer,
    face: Scene,
    colors: ColorScheme,
    wallMs: () -> Long,
    canvases: Map<String, CanvasPainter>,
    animate: Boolean,
): Any {
    val content = remember(player, face, colors) {
        player.show(face, colors, wallMs(), animate)
        face to colors
    }
    val pictures = rememberScenePictures(face)
    return remember(player, content, pictures, canvases) {
        player.hang(pictures, animate, canvases)
        content to pictures
    }
}

private suspend fun ScenePlayer.run(moving: Boolean, awake: Boolean, pause: Duration, clock: () -> Long, drawn: () -> Unit) {
    var last = 0L
    while (true) {
        val lives = moving && loops && (awake || clockTurns)
        val rests = !settling && !lives
        val wait = when {
            rests -> tickMs()?.milliseconds ?: return
            settling -> Duration.ZERO
            else -> pause
        }
        if (rests) last = 0L
        frameAfter(wait) { now ->
            val dt = if (last == 0L) FIRST_FRAME_S else ((now - last) / NANOS).coerceIn(0f, MAX_FRAME_S)
            last = now
            step(dt, awake && loops, clock(), now / NANOS_PER_MS)
            drawn()
        }
    }
}

@Composable
fun SceneStill(scene: Scene, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val texts = rememberSceneTexts()
    val player = remember(texts, scene, colors) {
        ScenePlayer(texts).apply { show(scene, colors, Clock.System.now().toEpochMilliseconds(), animate = false) }
    }
    val canvases = rememberSceneCanvases(scene, colors)
    val hung = remember(player, canvases) {
        player.also { if (canvases.isNotEmpty()) it.hang(emptyMap(), animate = false, canvases = canvases) }
    }
    Spacer(modifier.drawsScene(hung))
}

/** One layer for plate and nodes: a rounded clip cuts them once, or the plate shows in the pixels it half covers. */
internal fun Modifier.drawsScene(player: ScenePlayer, read: () -> Unit = {}, pressing: () -> Pressing? = { null }): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
        read()
        drawRect(player.plateColor())
        player.draw(this, pressing())
    }

@Composable
private fun animationsOn(): Boolean {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale]
        snapshotFlow { scale?.scaleFactor != 0f }.collect { on = it }
    }
    return on
}

private class Play(val plays: Boolean, val tracker: Modifier)

@Composable
private fun plays(wants: Boolean, tracker: (LivingTile) -> Modifier): Play {
    val card = LocalLivingTiles.current ?: return Play(wants, Modifier)
    val tile = remember { LivingTile() }
    DisposableEffect(card, tile, wants) {
        if (wants) card.join(tile)
        onDispose { card.leave(tile) }
    }
    val chosen by remember(card, tile) { derivedStateOf { card.plays(tile) } }
    return Play(wants && chosen, if (wants) tracker(tile) else Modifier)
}

private fun Modifier.sceneSized(cell: Dp, extent: () -> Size) = layout { measurable, _ ->
    val unit = cell.toPx() / SCENE_CELL
    val size = extent()
    val tile = measurable.measure(Constraints.fixed((size.width * unit).roundToInt().coerceAtLeast(1), (size.height * unit).roundToInt().coerceAtLeast(1)))
    layout(tile.width, tile.height) { tile.place(0, 0) }
}
