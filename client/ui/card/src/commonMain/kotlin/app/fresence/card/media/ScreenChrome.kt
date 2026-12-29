package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.resources.viewer_next_friend
import app.fresence.card.resources.viewer_previous_friend
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia
import app.fresence.uikit.theme.pressSpring
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

const val VIEWER_PANEL = "viewer_panel"
const val VIEWER_HEADER = "viewer_header"
const val VIEWER_NEXT_FRIEND = "viewer_next_friend"
const val VIEWER_PREVIOUS_FRIEND = "viewer_previous_friend"

private val SegmentsTop = 8.dp
private val SegmentsSides = 12.dp
private val HeaderTop = 16.dp
private val HeaderStart = 11.dp
private val HeaderEnd = 4.dp
private val HeaderHeight = 48.dp
private val HeaderAvatar = 36.dp
private val AvatarInset = 1.dp
private val AvatarSlot = HeaderAvatar + AvatarInset * 2
private val AvatarRing = 1.5.dp
private val AgeEnd = 10.dp
private val CloseButton = 48.dp
private const val BESIDE_SCALE = 28f / 36f
private const val BESIDE_ALPHA = 0.45f
private const val CURRENT_ALPHA = 0.65f
private const val OUT_OF_SIGHT = 2f
private val ChromeLingers = 2.seconds

// Friends lie in a row a page apart, and their place comes only from the pager's page and its offset.
@Stable
internal class FriendPosition(viewer: () -> MediaViewerState?) {
    val viewer by derivedStateOf(viewer)
    val rests: Int? by derivedStateOf { at.takeIf { it % 1f == 0f }?.toInt() }

    val at: Float get() = viewer?.friendAt ?: 0f

    // The places of the header: a place is a friend on one lap, so a room of two shows the other one on both sides.
    val slots: List<Int> by derivedStateOf {
        val friends = this.viewer?.friends.orEmpty()
        if (friends.size < 2) friends.indices.toList() else ((floor(at).toInt() - 1)..(ceil(at).toInt() + 1)).toList()
    }

    val near: List<TileSite> by derivedStateOf { slots.mapNotNull { this.viewer?.friendIn(it) }.distinct() }

    val onScreen: List<TileSite> by derivedStateOf { near.filter { it === this.viewer?.tile || abs(away(it)) < 1f } }

    val composed: List<TileSite> by derivedStateOf { onScreenOr(FriendPart.AGE) }

    val withControls: List<TileSite> by derivedStateOf { onScreenOr(FriendPart.CONTROLS) }

    val pages: List<Int> by derivedStateOf {
        val place = this.viewer?.position ?: return@derivedStateOf emptyList()
        (floor(place).toInt()..ceil(place).toInt()).toList()
    }

    fun away(friend: TileSite): Float = viewer?.away(friend) ?: OUT_OF_SIGHT

    private fun onScreenOr(part: FriendPart) = (onScreen + viewer?.chrome?.friendsWith(part).orEmpty()).distinct()
}

@Composable
internal fun ScreenChrome(screen: MediaScreen, position: FriendPosition, modifier: Modifier = Modifier) {
    val viewer = position.viewer ?: return
    val shown = animateFloatAsState(if (viewer.controls) 1f else 0f, if (viewer.controls) Motion.stateLayerIn else Motion.stateLayerOut)
    val mount = viewer.chrome
    RunsChromeMount(viewer)
    LeavesPlayingClip(screen, viewer)
    val pages = position.composed.mapNotNull { friend -> key(viewer, friend) { rememberChromePage(viewer, friend) } }
    val density = LocalDensity.current
    val statusBar = WindowInsets.safeDrawingWithoutKeyboard
    val header = Modifier.shadesDown({ viewer.shades }) { statusBar.getTop(density).toFloat() }
    Box(modifier.fillMaxSize()) {
        if (mount.has(ChromePart.HEADER)) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.then(header))
        position.pages.forEach { page ->
            val item = viewer.itemAt(page) ?: return@forEach
            key(viewer.keyAt(page)) {
                ScreenNotDownloaded(
                    item.file == null,
                    item.unavailable,
                    Modifier.offset { IntOffset(((page - viewer.position) * screen.pageWidth).roundToInt(), 0) },
                )
            }
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(statusBar)) {
            if (mount.has(ChromePart.HEADER)) SegmentsOfFriends(position, viewer, pages)
            Box(Modifier.fillMaxSize().placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }) {
                if (mount.has(ChromePart.HEADER)) {
                    CompositionLocalProvider(LocalStageReach provides screen.takesInput(viewer)) { ScreenHeader(position, viewer, pages) }
                }
                val panels = if (mount.has(ChromePart.CONTROLS)) pages.filter { it.friend in position.withControls } else emptyList()
                panels.forEach { page ->
                    key(viewer, page.friend) {
                        CompositionLocalProvider(LocalStageReach provides (screen.takesInput(viewer) && page.friend === viewer.tile)) {
                            val beside = if (page.friend in position.onScreen) Modifier else Modifier.clearAndSetSemantics {}
                            Box(beside.align(Alignment.BottomCenter).ridesWith(page.friend, position, screen)) {
                                ScreenPanel(page.opening, page.shown, page.opening.ownActions.takeIf { mount.has(ChromePart.FLOOR) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeavesPlayingClip(screen: MediaScreen, viewer: MediaViewerState) {
    val lingers = rememberAnswer<Unit> { ChromeLingers }
    LaunchedEffect(screen, viewer) {
        snapshotFlow { viewer.playingClipId(screen).takeUnless { screen.chromeStays() } }.collectLatest { playing ->
            if (playing == null) return@collectLatest
            try {
                snapshotFlow { !viewer.moving && viewer.phase.settledOnScreen }.collectLatest { rests ->
                    if (rests) {
                        lingers.show(Unit)
                        snapshotFlow { lingers.value }.first { it == null }
                        viewer.hideControls()
                    }
                }
            } finally {
                viewer.showControls()
            }
        }
    }
}

// Only a clip that a tap pauses: over one that a tap closes, hidden chrome could not be brought back.
private fun MediaViewerState.playingClipId(screen: MediaScreen): String? {
    val clip = (shown as? SeriesItem.Reel)?.takeIf { it.file != null } ?: return null
    val opening = tile.opening ?: return null
    val playback = opening.series?.takeIf { it.id == clip.id } ?: return null
    val plays = playback.pausable && !playback.paused && !playback.ended && !playback.failed && !playback.seeking
    val answered = (opening.share as? ShareAction)?.reply?.value != null
    return clip.id.takeIf { plays && !answered && screen.popup.close == null }
}

@Stable
private class ChromePage(val friend: TileSite, val viewer: MediaViewerState, val opening: TileOpening) {
    val shown: SeriesItem? by derivedStateOf { viewer.shownIn(friend) }
}

@Composable
private fun rememberChromePage(viewer: MediaViewerState, friend: TileSite): ChromePage? {
    val opening = friend.opening
    return remember(viewer, friend, opening) { opening?.let { ChromePage(friend, viewer, it) } }
}

private fun Modifier.ridesWith(friend: TileSite, position: FriendPosition, screen: MediaScreen) =
    offset { IntOffset((position.away(friend) * screen.pageWidth).roundToInt(), 0) }

// The segments of two friends fade over each other in one place instead of riding with the pages.
@Composable
private fun BoxScope.SegmentsOfFriends(position: FriendPosition, viewer: MediaViewerState, pages: List<ChromePage>) {
    pages.filter { it.friend in position.onScreen }.forEach { page ->
        key(viewer, page.friend) {
            val spoken = if (page.friend === viewer.tile) Modifier else Modifier.clearAndSetSemantics {}
            PostSegments(
                viewer,
                page.friend,
                page.opening.items,
                spoken.align(Alignment.TopCenter).padding(horizontal = SegmentsSides).padding(top = SegmentsTop)
                    .graphicsLayer { alpha = (1f - 2f * abs(position.away(page.friend))).coerceIn(0f, 1f) },
            )
        }
    }
}

@Composable
private fun BoxScope.ScreenHeader(position: FriendPosition, viewer: MediaViewerState, pages: List<ChromePage>) {
    Row(
        Modifier.align(Alignment.TopCenter).hiddenWhile(viewer.tile.opening?.series?.seeking == true)
            .padding(start = HeaderStart, end = HeaderEnd, top = HeaderTop).fillMaxWidth().height(HeaderHeight).zIndex(1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val widest = maxWidth - AvatarSlot * 2
            Row(Modifier.holdsTouches().testTag(VIEWER_HEADER), verticalAlignment = Alignment.CenterVertically) {
                position.slots.forEach { slot ->
                    key(slot) {
                        val friend = viewer.friendIn(slot)
                        FriendSlot(
                            viewer,
                            friend.owner,
                            step = position.rests?.let { slot - it } ?: 0,
                            widest,
                            away = { slot - position.at },
                        ) {
                            pages.firstOrNull { it.friend === friend }?.let { HeaderAge(it.opening, it.shown) }
                        }
                    }
                }
            }
        }
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, CloseButton, ground = ButtonGround.SCREEN) {
            viewer.showFullScreen(false)
        }
    }
}

// A friend in the header: the one on screen in a ring with the age of the post, the others smaller and fainter.
@Composable
private fun FriendSlot(viewer: MediaViewerState, friend: PostRingEntry?, step: Int, widest: Dp, away: () -> Float, age: @Composable () -> Unit) {
    val wide = { (1f - abs(away())).coerceIn(0f, 1f) }
    val shown = { (2f - abs(away())).coerceIn(0f, 1f) }
    val named by remember(away) { derivedStateOf { wide() > 0.5f } }
    val press = remember { MutableInteractionSource() }
    val label = if (step == 0 || friend == null) {
        null
    } else {
        stringResource(if (step > 0) Res.string.viewer_next_friend else Res.string.viewer_previous_friend, friend.name())
    }
    val reachable = LocalStageReach.current
    Box(
        Modifier.graphicsLayer { alpha = shown() }
            .then(
                if (label != null) {
                    Modifier.testTag(if (step > 0) VIEWER_NEXT_FRIEND else VIEWER_PREVIOUS_FRIEND)
                        .semantics { contentDescription = label }.pressSpring(press)
                        .clickable(press, indication = FocusLayer(CircleShape), enabled = reachable, onClickLabel = label, role = Role.Button) {
                            if (viewer.phase.takesPaging) viewer.flipToFriend(step)
                        }
                } else {
                    Modifier
                },
            )
            .dissolvesIntoEnd()
            .narrowed(widest, wide, shown),
    ) {
        val name = friend?.name()
        val spoken = when {
            !named -> Modifier.clearAndSetSemantics {}
            name == null -> Modifier
            else -> Modifier.testTag(POST_RING_NAME).semantics { contentDescription = name }
        }
        Row(
            spoken.padding(start = AvatarInset, end = AgeEnd).height(HeaderHeight),
            horizontalArrangement = Arrangement.spacedBy(AgeEnd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (friend != null) HeaderAvatarOf(friend, wide)
            Box(Modifier.graphicsLayer { alpha = wide() }, contentAlignment = Alignment.CenterStart) { age() }
        }
    }
}

@Composable
private fun HeaderAvatarOf(friend: PostRingEntry, wide: () -> Float) {
    Box(
        Modifier.graphicsLayer {
            val scale = lerp(BESIDE_SCALE, 1f, wide())
            scaleX = scale
            scaleY = scale
        },
    ) {
        Box(
            Modifier.matchParentSize().graphicsLayer { alpha = wide() }.drawBehind {
                // A pixel wider than the ring, to run under the edge of the avatar and leave no seam.
                val width = AvatarRing.toPx() + 1f
                drawCircle(OnMedia, radius = (size.minDimension - width) / 2f, style = Stroke(width))
            },
        )
        Box(
            Modifier.graphicsLayer {
                alpha = lerp(BESIDE_ALPHA, CURRENT_ALPHA, wide())
                val inside = 1f - AvatarRing * 2 / HeaderAvatar * wide()
                scaleX = inside
                scaleY = inside
            },
        ) { friend.avatar(HeaderAvatar) }
    }
}

@Composable
private fun HeaderAge(opening: TileOpening, item: SeriesItem?) {
    ViewerAge(opening, item, opening.viewer?.screenPager, Alignment.CenterStart, style = MaterialTheme.typography.labelLarge, color = OnMedia)
}

// The band ends where the padding of the age does and never reaches the avatar of a narrowed slot.
private fun Modifier.dissolvesIntoEnd() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val band = (size.width - AvatarSlot.toPx()).coerceIn(0f, AgeEnd.toPx())
        if (band > 0f) {
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - band, endX = size.width),
                topLeft = Offset(size.width - band, 0f),
                size = Size(band, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

private fun Modifier.narrowed(widest: Dp, wide: () -> Float, shown: () -> Float) = layout { measurable, _ ->
    val slot = AvatarSlot.roundToPx()
    val height = HeaderHeight.roundToPx()
    val full = measurable.measure(Constraints(maxWidth = widest.roundToPx().coerceAtLeast(slot), minHeight = height, maxHeight = height))
    val across = (lerp(slot, full.width.coerceAtLeast(slot), wide()) * shown()).roundToInt()
    layout(across, full.height) { if (shown() > 0f) full.place(0, 0) }
}
