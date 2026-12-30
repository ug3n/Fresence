
package app.fresence.card.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withCompositionLocal
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.paint
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.card.resources.Res
import app.fresence.card.resources.clip_playback_failed
import app.fresence.card.resources.clip_preview_pause
import app.fresence.card.resources.clip_preview_play
import app.fresence.card.resources.media_next
import app.fresence.card.resources.media_previous
import app.fresence.card.resources.viewer_controls
import app.fresence.card.tile.EdgeSeek
import app.fresence.card.tile.Picture
import app.fresence.card.tile.RimSeek
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.StageActions
import app.fresence.card.tile.StageRim
import app.fresence.card.tile.StageRimSource
import app.fresence.card.tile.StageRims
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.ToggleGlyph
import app.fresence.card.tile.aspect
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.rememberClipStill
import app.fresence.card.tile.stageGestures
import app.fresence.media.FileFrameBox
import app.fresence.media.SlotShape
import app.fresence.media.ViewerPhase
import app.fresence.media.mediaSlot
import app.fresence.thumbhash.thumbHashAspect
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.scroll.stepPerWheelGesture
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleOffset
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private fun tapLabel(shown: SeriesItem?, playback: SeriesPlayback): StringResource = when (shown) {
    is SeriesItem.Shot -> Res.string.viewer_controls
    is SeriesItem.Reel, null -> {
        val plays = !playback.paused && !playback.ended && !playback.failed && playback.pausable
        if (plays) Res.string.clip_preview_pause else Res.string.clip_preview_play
    }
}

@Composable
internal fun BoxScope.MediaStage(opening: TileOpening, fullscreen: Boolean, frame: Rect? = null, framed: Boolean = true) {
    val playback = opening.series ?: return
    val screen = LocalMediaScreen.current
    val ambient = cardAmbient()
    val haptics = rememberHaptics()
    val armed = remember(haptics) { Armed(haptics) }
    // A focused node is brought into view, so a tile stage taking focus as the viewer closes would scroll the list back to it.
    val focus = rememberFocusOnShow(shown = fullscreen || screen == null)
    val viewer = opening.viewer
    val pager = viewer?.pager
    val dismiss = viewer?.flight?.pull?.takeIf { fullscreen }
    val actions = rememberStageActions(opening, playback, fullscreen, haptics)
    val reachable = LocalStageReach.current
    LaunchedEffect(fullscreen, reachable, screen) {
        if (!fullscreen || !reachable) return@LaunchedEffect
        if (screen != null && viewer != null) snapshotFlow { viewer.phase.settledOnScreen }.first { it }
        focus.requestFocus()
    }
    val toggleLabel = stringResource(tapLabel(viewer?.shown, playback))
    Box(Modifier.matchParentSize()) {
        val edge = stageEdge(frame, opening.items)
        val latestFrame by rememberUpdatedState(frame)
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val openedSize = opening.openedSize
        val cache = opening.rims ?: remember { StageRims() }
        val rims = if (fullscreen) {
            null
        } else {
            remember(cache, opening.closedShape, density, direction, openedSize) {
                val rested = openedSize?.let { with(density) { IntSize(it.width.roundToPx(), it.height.roundToPx()) } }
                StageRimSource(cache, opening.closedShape, density, direction, rested)
            }
        }
        val latestRims by rememberUpdatedState(rims)
        val nextLabel = stringResource(Res.string.media_next)
        val previousLabel = stringResource(Res.string.media_previous)
        Spacer(
            Modifier.fillMaxSize()
                .focusRequester(focus).focusable().onKeyEvent { actions.keyEvent(it) }
                .then(
                    if (!reachable) {
                        Modifier
                    } else {
                        Modifier.claimsHold(ambient.claims).pointerInput(focus) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                waitForUpOrCancellation()
                                if (screen?.unfolded != true) focus.requestFocus()
                            }
                        }
                    },
                )
                .semantics {
                    onClick(toggleLabel) {
                        actions.tap()
                        true
                    }
                    if (actions.pageCount > 1) {
                        customActions = listOf(
                            CustomAccessibilityAction(nextLabel) { actions.canStep(1).also { if (it) actions.step(1) } },
                            CustomAccessibilityAction(previousLabel) { actions.canStep(-1).also { if (it) actions.step(-1) } },
                        )
                    }
                }
                .then(
                    if (!reachable) {
                        Modifier
                    } else {
                        Modifier.stageTouches(actions, dismiss, armed, haptics) { latestRims?.exact(it) }.stepPerWheelGesture(actions, actions::step)
                    },
                ),
        )
        val chromeEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        val chrome = remember { Animatable(0f) }
        val landed = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            if (screen != null && viewer != null && fullscreen) snapshotFlow { viewer.phase.settledOnScreen }.first { it }
            if (fullscreen) landed.animateTo(1f, chromeEffects) else chrome.animateTo(1f, chromeEffects)
        }
        val chromeAlpha: () -> Float = if (fullscreen) {
            ({ chromeWindow(viewer?.flight?.p ?: 1f) })
        } else {
            ({ chrome.value })
        }
        val overClipAlpha: () -> Float = if (fullscreen) {
            ({ chromeAlpha() * landed.value })
        } else {
            chromeAlpha
        }
        val openedOn = remember { playback }
        val seekIn = remember(playback) { Animatable(if (playback === openedOn) 1f else 0f) }
        LaunchedEffect(seekIn) { seekIn.animateTo(1f, chromeEffects) }
        val shown = Modifier.graphicsLayer { alpha = overClipAlpha() }
        val pulled = if (dismiss == null) Modifier else Modifier.offset { dismiss.value.round() }
        if (rims != null) {
            if (playback.seekable) {
                RimSeek(
                    rims,
                    playback,
                    Modifier.matchParentSize().fadesOffPage(pager, opening, playback.id).graphicsLayer { alpha = seekIn.value },
                )
            }
        } else {
            if (playback.seekable && !fullscreen) {
                EdgeSeek(
                    playback,
                    Modifier.edgeOf(edge).then(pulled)
                        .onPage(pager, opening, playback.id).graphicsLayer { alpha = overClipAlpha() * seekIn.value },
                )
            }
        }
        if (fullscreen) {
            ViewerMediaSpace(opening.mediaFooter, framed, pulled) {
                ClipState(playback, framed, Modifier.onPage(pager, opening, playback.id).risesInPlace(viewer).then(shown))
            }
        } else {
            val onMedia = Modifier.centredOn { latestFrame }.onPage(pager, opening, playback.id)
            key(playback) { ToggleGlyph(playback, onMedia.then(pulled).then(shown)) }
            PlaybackFailedPill(playback.failed, onMedia.then(pulled).then(shown))
        }
    }
}

@Composable
private fun ClipState(playback: SeriesPlayback, framed: Boolean, modifier: Modifier = Modifier) {
    if (framed) {
        key(playback) { ToggleGlyph(playback, modifier) }
        PlaybackFailedPill(playback.failed, modifier)
    } else {
        PlaybackBroken(playback.failed, modifier)
    }
}

@Composable
internal fun rememberStageActions(opening: TileOpening, playback: SeriesPlayback, fullscreen: Boolean, haptics: Haptics): StageActions {
    val screen = LocalMediaScreen.current
    val ambient = cardAmbient()
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(playback)
    val latestOpening by rememberUpdatedState(opening)
    val viewer = opening.viewer
    val pager = viewer?.pager
    val fling = pager?.let {
        withCompositionLocal(PagesLeftToRight) { PagerDefaults.flingBehavior(it, PagerSnapDistance.atMost(1), snapAnimationSpec = LandingSpring) }
    }
    return remember(screen, viewer, fullscreen, pager, fling, ambient) {
        StageActions(
            host = ambient.media,
            playback = { latest },
            pager = pager,
            fling = fling,
            scope = scope,
            viewer = viewer,
            canFullscreen = screen != null,
            fullscreen = fullscreen,
            flyingBack = { viewer?.flyingBack == true },
            flyingOpen = { fullscreen && viewer?.phase is ViewerPhase.Opening },
            close = { latestOpening.toggle() },
            onToggle = { paused -> haptics.play(if (paused) Haptic.CLIP_PAUSED else Haptic.CLIP_RESUMED) },
            screen = screen.takeIf { fullscreen },
        )
    }
}

internal fun Modifier.stageTouches(actions: StageActions, dismiss: SettleOffset?, armed: Armed, haptics: Haptics, rimIn: (IntSize) -> StageRim?): Modifier =
    pointerInput(actions) {
        val viewer = actions.viewer
        fun laid() = viewer?.zoomCoordinates?.takeIf { it.isAttached }
        fun frame() = laid()?.let { Rect(Offset.Zero, it.size.toSize()) }
        try {
            stageGestures(
                actions,
                dismiss,
                armed,
                haptics,
                rimIn,
                frameNow = { frame() },
                zoomToLocal = { root -> laid()?.let { it.localPositionOf(it.findRootCoordinates(), root) } ?: root },
            )
        } finally {
            actions.release()
            if (actions.fullscreen && viewer != null && !viewer.zoom.running) frame()?.let { viewer.zoom.release(it) }
        }
    }

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
fun PlaybackFailedPill(failed: Boolean, modifier: Modifier) {
    val target = if (failed) 1f else 0f
    val fade by animateFloatAsState(target, MaterialTheme.motionScheme.defaultEffectsSpec())
    val settle by animateFloatAsState(target, Motion.arrive(Motion.RestFraction))
    if (!failed && fade == 0f) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.graphicsLayer {
            alpha = fade
            val scale = lerp(FAILED_PILL_FROM_SCALE, 1f, settle)
            scaleX = scale
            scaleY = scale
        }.background(colors.secondaryContainer, CircleShape).padding(start = 14.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol("play_disabled", size = 20.dp, tint = colors.onSecondaryContainer)
        Text(stringResource(Res.string.clip_playback_failed), color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelLarge)
    }
}

private const val FAILED_PILL_FROM_SCALE = 0.85f

@Composable
internal fun SeriesLanding(item: SeriesItem, side: Int, shown: () -> Float) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown() }) { SeriesStill(item, cropped = true, side) }
}

@Composable
internal fun SeriesStill(
    item: SeriesItem,
    cropped: Boolean,
    side: Int,
    modifier: Modifier = Modifier,
    shape: SlotShape = SlotShape.Rectangle,
    live: Boolean = true,
    alignment: Alignment = Alignment.Center,
) {
    when (item) {
        is SeriesItem.Shot -> {
            val file = item.file
            val photo = item.photo
            val waited = remember(item.id) { file == null }
            val blur = if (waited) remember(photo.thumbhash) { clipPreview(photo.thumbhash) } else null
            if (file == null && blur == null) return
            var arrived by remember(file) { mutableStateOf(false) }
            val aspect = if (photo.width > 0 && photo.height > 0) photo.width.toFloat() / photo.height else null
            Box((aspect?.takeUnless { cropped }?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize()).then(modifier).mediaSlot(null, shape)) {
                if (blur != null && !arrived) Image(blur, null, Modifier.fillMaxSize(), alignment, ContentScale.Crop)
                if (file != null) {
                    Picture(file, onError = {}, Modifier.fillMaxSize(), alignment = alignment, fadeAfterBlank = waited, onArrive = { arrived = true })
                }
            }
        }
        is SeriesItem.Reel -> ReelStill(item, cropped, side, shape, live, alignment, modifier)
    }
}

@Composable
private fun ReelStill(
    item: SeriesItem.Reel,
    cropped: Boolean,
    side: Int,
    shape: SlotShape,
    live: Boolean,
    alignment: Alignment,
    modifier: Modifier = Modifier,
) {
    val still = rememberClipStill(item.post, item.file, side)
    val blur = remember(item.clip.thumbhash) { clipPreview(item.clip.thumbhash) }
    val aspect = item.post.aspect(still)
    val file = item.file
    Box(if (cropped) modifier else Modifier) {
        if (cropped && blur != null) {
            val under = remember(blur) { BitmapPainter(blur) }
            Box(Modifier.fillMaxSize().clipToBounds().paint(under, alignment = alignment, contentScale = ContentScale.Crop)) {}
        }
        Box((if (cropped) Modifier.fillMaxSize() else Modifier.aspectRatio(aspect).then(modifier)).mediaSlot(null, shape)) {
            if (!cropped && still == null && blur != null) Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (live && file != null) {
                FileFrameBox(file, still, Modifier.fillMaxSize())
            } else {
                still?.let { Image(it, null, Modifier.fillMaxSize(), alignment, ContentScale.Crop) }
            }
        }
    }
}

private fun Modifier.centredOn(frame: () -> Rect?) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val centre = frame()?.center ?: Offset(constraints.maxWidth / 2f, constraints.maxHeight / 2f)
        placeable.place((centre.x - placeable.width / 2f).roundToInt(), (centre.y - placeable.height / 2f).roundToInt())
    }
}

private fun Modifier.edgeOf(edge: (IntSize) -> StageEdge) = layout { measurable, constraints ->
    val stage = edge(IntSize(constraints.maxWidth, constraints.maxHeight))
    val placeable = measurable.measure(Constraints.fixedWidth(stage.width.roundToInt().coerceAtLeast(0)))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(stage.left.roundToInt(), stage.bottom.roundToInt() - placeable.height) }
}

private class StageEdge(val left: Float, val width: Float, val bottom: Float, val floor: Float, val seriesBottom: Float)

@Composable
private fun stageEdge(frame: Rect?, items: List<SeriesItem>): (IntSize) -> StageEdge {
    val density = LocalDensity.current
    val safeBottom = WindowInsets.safeDrawingWithoutKeyboard.getBottom(density).toFloat()
    val tallest = remember(items) { items.mapNotNull { it.aspect() }.minOrNull() }
    return { size ->
        val box = frame ?: Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
        val floor = size.height - safeBottom
        val bottom = if (frame == null) box.bottom else minOf(box.bottom, floor)
        val tallestBottom = tallest?.takeIf { frame != null }?.let { (size.height + minOf(size.height.toFloat(), size.width / it)) / 2 } ?: bottom
        StageEdge(box.left, box.width, bottom, floor, minOf(maxOf(bottom, tallestBottom), floor))
    }
}

internal fun SeriesItem.aspect(): Float? = when (this) {
    is SeriesItem.Shot -> photo.takeIf { it.width > 0 && it.height > 0 }?.let { it.width.toFloat() / it.height }
    is SeriesItem.Reel -> thumbHashAspect(clip.thumbhash)
}
