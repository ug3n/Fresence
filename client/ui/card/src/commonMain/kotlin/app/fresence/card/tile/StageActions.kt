
package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.DismissReach
import app.fresence.card.media.EdgeHeldStroke
import app.fresence.card.media.EdgeHeldThumb
import app.fresence.card.media.EdgeStroke
import app.fresence.card.media.EdgeThumb
import app.fresence.card.media.FriendCrossing
import app.fresence.card.media.GlyphDisc
import app.fresence.card.media.LengthBadge
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.PLAYBACK_EDGE_TAG
import app.fresence.card.media.SWIPE_COMMITS
import app.fresence.card.media.SeekLabelAboveFinger
import app.fresence.card.media.SeekTapReach
import app.fresence.card.media.StageGlyphSize
import app.fresence.card.media.SwipeFling
import app.fresence.card.media.WRAP_JUMP
import app.fresence.card.sky.at
import app.fresence.media.MediaHost
import app.fresence.media.MediaZoom
import app.fresence.media.on
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.position
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.SettleOffset
import app.fresence.uikit.time.clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal class StageActions(
    val host: MediaHost,
    val playback: () -> SeriesPlayback,
    val pager: PagerState?,
    val fling: TargetedFlingBehavior?,
    val scope: CoroutineScope,
    val viewer: MediaViewerState?,
    val canFullscreen: Boolean,
    val fullscreen: Boolean,
    val flyingBack: () -> Boolean,
    val flyingOpen: () -> Boolean,
    val close: () -> Unit,
    val onToggle: (paused: Boolean) -> Unit,
    val screen: MediaScreen? = null,
) {
    private val card: Boolean get() = fullscreen && viewer?.place != null

    fun tap() = press(click = true)

    private fun closesPopup(): Boolean = screen?.popup?.close?.invoke() != null

    fun press(click: Boolean) {
        val playback = playback()
        playback.interact()
        if (click && closesPopup()) return
        when {
            flyingBack() -> viewer?.showFullScreen(true)
            fullscreen && viewer?.shown is SeriesItem.Shot -> when {
                !click -> Unit
                !card -> viewer.toggleControls()
                !viewer.zoomOutFirst() -> leave()
            }
            playback.pausable -> {
                playback.togglePause()
                if (playback.paused) viewer?.showControls()
                onToggle(playback.paused)
            }
            fullscreen -> playback.fullscreen = false
            else -> close()
        }
    }

    fun takesDoubleTap(): Boolean = fullscreen && !card && viewer?.shown is SeriesItem.Shot

    fun setFullscreen(on: Boolean) {
        playback().interact()
        if (canFullscreen) playback().fullscreen = on
    }

    fun dragAway(speed: Offset) {
        playback().interact()
        if (!canFullscreen) return
        viewer?.dragAway(speed) ?: setFullscreen(false)
    }

    fun pages(): Boolean = pager != null && viewer?.phase?.takesPaging != false

    private fun hasPage(by: Int): Boolean = viewer != null && viewer.heading + by in 0 until viewer.count

    private fun canCross(by: Int): Boolean = viewer != null && !hasPage(by) && screen?.canCross(viewer, by) == true

    fun crosses(): Boolean = screen?.crossing != null || canCross(1) || canCross(-1)

    fun canStep(by: Int): Boolean = viewer != null && pages() && !flyingBack() && (hasPage(by) || screen?.friendBeside(viewer, by) != null)

    fun step(by: Int) {
        playback().interact()
        if (viewer == null || !canStep(by)) return
        if (hasPage(by)) viewer.flipTo(viewer.heading + by) else screen?.crossWhenSettled(viewer, by)
    }

    private var swipe: Channel<Float>? = null
    private var dragged = 0f
    private var releasedAt = 0f
    private var crossing: FriendCrossing? = null
    private var undecided = false

    fun grab() {
        crossing = screen?.crossing?.also(FriendCrossing::grab)
        undecided = crossing == null && crosses()
        if (crossing == null && !undecided) grabPages()
    }

    private fun decide(dx: Float) {
        undecided = false
        val by = if (dx < 0f) 1 else -1
        crossing = viewer?.takeIf { canCross(by) }?.let { screen?.cross(it, by) }
        if (crossing == null) grabPages()
    }

    private fun grabPages() {
        val pager = pager ?: return
        val fling = fling ?: return
        val moves = Channel<Float>(Channel.UNLIMITED)
        swipe?.close()
        swipe = moves
        dragged = 0f
        releasedAt = 0f
        scope.launch {
            pager.scroll(MutatePriority.UserInput) {
                with(pager) { updateTargetPage(pager.targetPage) }
                for (dx in moves) scrollBy(-dx)
                with(fling) { performFling(-releasedAt) { remaining -> with(pager) { updateTargetPage(pager.pageAfter(remaining)) } } }
            }
        }
    }

    fun drag(dx: Float) {
        if (undecided && dx != 0f) decide(dx)
        crossing?.let { return it.drag(dx / pageWidth) }
        swipe?.trySend(dx - dragged)
        dragged = dx
    }

    private val pageWidth: Float get() = (screen?.pageWidth ?: 0f).coerceAtLeast(1f)

    fun release(velocity: Float = 0f, flung: Boolean = false) {
        undecided = false
        crossing?.let {
            crossing = null
            return it.letGo(velocity / pageWidth, flung)
        }
        val moves = swipe ?: return
        releasedAt = velocity
        moves.close()
        swipe = null
    }

    // Android gives the Back key to the focused node first and, when it is not consumed, spends it on clearing focus.
    fun keyEvent(event: KeyEvent): Boolean = when {
        event.key == Key.Back -> true.also { if (event.type == KeyEventType.KeyUp) leave() }
        event.isCtrlPressed || event.isAltPressed || event.isMetaPressed -> false
        event.type == KeyEventType.KeyDown -> key(event.key, event.isShiftPressed)
        else -> false
    }

    fun leave() = if (fullscreen) setFullscreen(false) else close()

    fun key(key: Key, shift: Boolean): Boolean {
        when (key) {
            Key.Spacebar -> press(click = false)
            Key.DirectionRight -> arrow(1, shift)
            Key.DirectionLeft -> arrow(-1, shift)
            Key.PageDown -> step(1)
            Key.PageUp -> step(-1)
            Key.F -> setFullscreen(!fullscreen)
            Key.M -> if (playback().hasSound) {
                playback().interact()
                host.muted = !host.muted
            }
            Key.Escape -> if (!closesPopup() && !(card && viewer?.zoomOutFirst() == true)) leave()
            else -> return false
        }
        return true
    }

    private fun arrow(by: Int, shift: Boolean) {
        val playback = playback()
        val seeks = if (card) shift || playback.count == 1 else !shift && playback.scrubbable
        if (seeks) playback.seekBy(5.seconds * by) else step(by)
    }
}

private fun PagerState.pageAfter(remaining: Float): Int {
    val pitch = layoutInfo.pageSize + layoutInfo.pageSpacing
    if (pitch <= 0) return currentPage
    return (currentPage + currentPageOffsetFraction + remaining / pitch).roundToInt().coerceIn(0, (pageCount - 1).coerceAtLeast(0))
}

internal fun Offset.along(way: Offset): Float = way.getDistance().let { if (it == 0f) 0f else (x * way.x + y * way.y) / it }

internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.stageGestures(
    actions: StageActions,
    dismiss: SettleOffset?,
    armed: Armed,
    haptics: Haptics,
    rimIn: (IntSize) -> StageRim?,
    frameNow: () -> Rect?,
    zoomToLocal: (Offset) -> Offset,
) = coroutineScope {
    val seekTapReach = SeekTapReach.toPx()
    val reach = DismissReach.toPx()
    fun transform(event: PointerEvent, zoom: MediaZoom, factor: Float) {
        if (actions.flyingOpen()) return
        val frame = frameNow() ?: return
        val centroid = event.calculateCentroid(useCurrent = false)
        val focal = zoomToLocal(centroid)
        val moved = zoomToLocal(centroid + event.calculatePan())
        zoom.transform(factor, moved - focal, focal, frame)
    }
    var memory = TapMemory()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val started = down.position
        val zoom = actions.viewer?.zoom?.takeIf { actions.fullscreen }
        val pinchCloses = zoom?.zoomed == false
        val playback = actions.playback()
        if (playback.seeking) return@awaitEachGesture
        zoom?.grab(frameNow())
        val seeks = playback.scrubbable
        val rim = rimIn(size)
        playback.interact()
        if (rim != null && seeks && (rim.pointAt(rim.along(down.position)) - down.position).getDistance() <= seekTapReach) {
            down.consume()
            seekAround(playback, down, rim, SeekEnds(haptics))
            return@awaitEachGesture
        }
        val config = StageConfig(
            slop = viewConfiguration.touchSlop,
            reach = reach,
            swipeCommits = size.width * SWIPE_COMMITS,
            swipeFling = SwipeFling.toPx(),
            doubleTapMin = viewConfiguration.doubleTapMinTimeMillis,
            doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis,
            fullscreen = actions.fullscreen,
            hasZoom = zoom != null,
            hasDismiss = dismiss != null && actions.screen?.crossing == null,
        )
        var touch = StageTouch(config, started, down.uptimeMillis, memory, holding = actions.fullscreen, pinchCloses = pinchCloses)
        var event: PointerEvent? = null
        var hold: Job? = null
        val velocity = VelocityTracker()
        fun feed(input: StageInput) {
            val reduced = touch.on(input)
            touch = reduced.touch
            reduced.effects.forEach { effect ->
                when (effect) {
                    StageEffect.CancelHold -> hold?.cancel()
                    StageEffect.ConsumeFinger -> event?.changes?.firstOrNull { it.id == down.id }?.consume()
                    StageEffect.ConsumeAll -> event?.changes?.forEach { it.consume() }
                    is StageEffect.Sample -> velocity.addPosition(effect.at, effect.position)
                    is StageEffect.Transform -> if (zoom != null) {
                        event?.let {
                            transform(it, zoom, if (effect.withZoom) it.calculateZoom() else 1f)
                            if (effect.withZoom) feed(StageInput.Scaled(zoom.pose.scale))
                        }
                    }
                    is StageEffect.Pause -> playback.pauseTo(effect.paused)
                    is StageEffect.Release -> actions.release(effect.velocity, flung = abs(effect.velocity) >= config.swipeFling)
                    StageEffect.ResetArmed -> armed.reset()
                    StageEffect.OpenFullscreen -> actions.setFullscreen(true)
                    StageEffect.CloseFullscreen -> actions.setFullscreen(false)
                    StageEffect.Grab -> actions.grab()
                    is StageEffect.SwipeBy -> actions.drag(effect.dx)
                    is StageEffect.Follow -> {
                        dismiss?.follow(effect.pulled)
                        armed.track(effect.pulled.getDistance(), reach)
                    }
                    StageEffect.ReleaseZoom -> frameNow()?.let { zoom?.release(it) }
                    StageEffect.SettleHome -> if (dismiss != null && dismiss.value != Offset.Zero) dismiss.settle(Offset.Zero)
                    StageEffect.Close -> actions.close()
                    StageEffect.Tap -> actions.tap()
                    is StageEffect.DoubleTap -> if (!actions.flyingOpen()) frameNow()?.let { zoom?.doubleTap(zoomToLocal(effect.at), it) }
                    is StageEffect.DragAway -> actions.dragAway(effect.speed)
                    is StageEffect.SettleDismiss -> dismiss?.settle(Offset.Zero, effect.speed)
                }
            }
        }
        if (actions.fullscreen) {
            hold = launch {
                delay(viewConfiguration.longPressTimeoutMillis)
                feed(StageInput.Held)
            }
        }
        while (!touch.over) {
            val moved = awaitPointerEvent()
            event = moved
            val pressed = moved.changes.filter { it.pressed }
            val finger = moved.changes.firstOrNull { it.id == down.id }
            feed(
                StageInput.Move(
                    StageFacts(
                        pressed = pressed.size,
                        span = if (pressed.size >= 2) (pressed[0].position - pressed[1].position).getDistance() else 0f,
                        finger = finger?.let { StageFinger(it.position, it.pressed, it.uptimeMillis) },
                        zoomed = zoom?.zoomed == true,
                        paged = playback.count > 1 && actions.pages() || actions.crosses(),
                    ),
                ),
            )
        }
        feed(
            StageInput.End(
                StageEnd(
                    outsideRim = { rim?.encloses(down.position) == false },
                    photo = actions::takesDoubleTap,
                    scale = { zoom?.pose?.scale ?: 1f },
                    pastReach = { speed -> dismiss != null && dismiss.project(speed).along(dismiss.value) > reach },
                    velocity = { velocity.calculateVelocity() },
                ),
            ),
        )
        memory = touch.memory
    }
}

internal class SeekEnds(private val haptics: Haptics) {
    private var inside = false

    fun at(fraction: Float) {
        val within = fraction > 0f && fraction < 1f
        if (inside && !within) haptics.play(Haptic.SEEK_END)
        inside = within
    }
}

internal fun Modifier.meterSeek(playback: SeriesPlayback, haptics: Haptics): Modifier = pointerInput(playback, haptics) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!playback.seekable) return@awaitEachGesture
        fun along(x: Float) = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        down.consume()
        val ends = SeekEnds(haptics)
        fun seek(x: Float) {
            val to = along(x)
            ends.at(to)
            playback.beginSeek(to)
        }
        seek(down.position.x)
        try {
            do {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                seek(change.position.x)
            } while (change.pressed)
        } finally {
            playback.finishSeek()
        }
    }
}

// Dragging past the start of the ring or across the dots gap would jump from one end to the other, so the seek stops at the end it came from.
private suspend fun AwaitPointerEventScope.seekAround(playback: SeriesPlayback, down: PointerInputChange, rim: StageRim, ends: SeekEnds) {
    var finger = rim.along(down.position)
    ends.at(finger)
    playback.beginSeek(finger)
    try {
        do {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (change.pressed) {
                val next = rim.along(change.position)
                finger = if (abs(next - finger) > WRAP_JUMP) finger.roundToInt().toFloat() else next
                ends.at(finger)
                playback.beginSeek(finger)
            }
        } while (change.pressed)
    } finally {
        playback.finishSeek()
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun EdgeSeek(playback: SeriesPlayback, modifier: Modifier) {
    val seek = playback.seek
    val seeking = seek != null
    val fraction = playback.progress
    Box(modifier) {
        if (seek != null && playback.length.isPositive()) {
            LengthBadge(
                "${clock(seek).text()} / ${clock(playback.length).text()}",
                Modifier.align(Alignment.BottomStart).padding(bottom = EdgeHeldStroke + SeekLabelAboveFinger).layout { measurable, constraints ->
                    val badge = measurable.measure(constraints.copy(minWidth = 0))
                    val x = (constraints.maxWidth * fraction - badge.width / 2f).roundToInt().coerceIn(0, (constraints.maxWidth - badge.width).coerceAtLeast(0))
                    layout(constraints.maxWidth, badge.height) { badge.place(x, 0) }
                },
            )
        }
        Canvas(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(if (seeking || playback.paused) EdgeHeldStroke else EdgeStroke)
                .testTag(PLAYBACK_EDGE_TAG),
        ) {
            drawRect(StageTrack)
            drawRect(Color.White, size = size.copy(width = size.width * fraction))
            if (seeking || playback.paused) {
                drawCircle(
                    Color.White,
                    (if (seeking) EdgeHeldThumb else EdgeThumb).toPx(),
                    Offset(size.width * fraction, size.height / 2),
                )
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun ToggleGlyph(playback: SeriesPlayback, modifier: Modifier, disc: Dp = GlyphDisc, size: Dp = StageGlyphSize) {
    val now = playback.glyph()
    val fade = remember { Animatable(0f) }
    val effects = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(now != null) { fade.animateTo(if (now != null) 1f else 0f, effects) }
    val shown by fade.asState()
    var last by remember { mutableStateOf(ClipGlyph.Play) }
    if (now != null) last = now
    val hidden by remember { derivedStateOf { shown == 0f } }
    if (!playback.seekable || hidden) return
    ClipGlyphDisc(
        last,
        modifier.graphicsLayer {
            alpha = shown
            clip = true
        }.testTag(CLIP_GLYPH_TAG),
        disc,
        size,
    )
}
