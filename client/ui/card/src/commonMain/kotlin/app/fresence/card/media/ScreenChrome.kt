package app.fresence.card.media

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainHeight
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
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.pressSpring
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

const val VIEWER_PANEL = "viewer_panel"
const val VIEWER_HEADER = "viewer_header"
const val VIEWER_NEXT_FRIEND = "viewer_next_friend"
const val VIEWER_PREVIOUS_FRIEND = "viewer_previous_friend"

private val PanelEdge = 16.dp
private val ScreenInset = 8.dp
private val HeaderHeight = 48.dp
private val HeaderAvatar = 36.dp
private val PillEnd = 18.dp
private val PanelMaxWidth = 358.dp
private val PanelButton = 48.dp
private val PanelMeterRow = 48.dp
private val StripInset = 12.dp
private val StripMinRoom = 144.dp
private val FloorGap = 8.dp
private val FriendGap = 4.dp
private const val BESIDE_FADE = 0.6f
private const val OUT_OF_SIGHT = 2f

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
    val pages = position.composed.mapNotNull { friend -> key(viewer, friend) { rememberChromePage(viewer, friend) } }
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)) {
        position.pages.forEach { page ->
            val item = viewer.itemAt(page) ?: return@forEach
            key(viewer.keyAt(page)) {
                NotDownloadedSlot(
                    item.file == null,
                    item.unavailable,
                    Modifier.align(Alignment.Center).offset { IntOffset(((page - viewer.position) * screen.pageWidth).roundToInt(), 0) },
                )
            }
        }
        Box(Modifier.fillMaxSize().placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }) {
            if (mount.has(ChromePart.HEADER)) {
                CompositionLocalProvider(LocalStageReach provides screen.takesInput(viewer)) { ScreenHeader(position, viewer, pages) }
            }
            val panels = if (mount.has(ChromePart.CONTROLS)) pages.filter { it.friend in position.withControls } else emptyList()
            panels.forEach { page ->
                key(viewer, page.friend) {
                    CompositionLocalProvider(LocalStageReach provides (screen.takesInput(viewer) && page.friend === viewer.tile)) {
                        val beside = if (page.friend in position.onScreen) Modifier else Modifier.clearAndSetSemantics {}
                        Box(beside.align(Alignment.BottomCenter).ridesWith(page.friend, position, screen)) { ScreenPanel(page, mount) }
                    }
                }
            }
        }
    }
}

@Stable
private class ChromePage(val friend: TileSite, val viewer: MediaViewerState, val opening: TileOpening, val reel: PostReel) {
    val shown: SeriesItem? by derivedStateOf { viewer.shownIn(friend) }
}

@Composable
private fun rememberChromePage(viewer: MediaViewerState, friend: TileSite): ChromePage? {
    val reel = rememberPostReel(viewer, friend)
    val opening = friend.opening
    return remember(viewer, friend, opening, reel) { opening?.let { ChromePage(friend, viewer, it, reel) } }
}

private fun Modifier.ridesWith(friend: TileSite, position: FriendPosition, screen: MediaScreen) =
    offset { IntOffset((position.away(friend) * screen.pageWidth).roundToInt(), 0) }

@Composable
private fun ScreenPanel(page: ChromePage, mount: ChromeMount) {
    val item = page.shown
    Column(
        Modifier.padding(horizontal = PanelEdge).padding(bottom = ScreenInset).widthIn(max = PanelMaxWidth).fillMaxWidth().testTag(VIEWER_PANEL),
        verticalArrangement = Arrangement.spacedBy(FloorGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PostControls(page.opening, item, page.reel)
        if (item != null && mount.has(ChromePart.FLOOR)) OwnFloor(page.opening, item)
    }
}

@Composable
private fun BoxScope.ScreenHeader(position: FriendPosition, viewer: MediaViewerState, pages: List<ChromePage>) {
    Row(
        Modifier.align(Alignment.TopCenter).padding(horizontal = PanelEdge).padding(top = ScreenInset).widthIn(max = PanelMaxWidth)
            .fillMaxWidth().height(HeaderHeight).zIndex(1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val widest = maxWidth - (PanelButton + FriendGap) * 2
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
                            pages.firstOrNull { it.friend === friend }?.let { HeaderAge(it.opening, it.shown, it.reel) }
                        }
                    }
                }
            }
        }
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, PanelButton) { viewer.showFullScreen(false) }
    }
}

// A friend in the header: a pill with the age of the post while on screen, the avatar alone beside it.
@Composable
private fun FriendSlot(viewer: MediaViewerState, friend: PostRingEntry?, step: Int, widest: Dp, away: () -> Float, age: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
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
        Modifier.gapped(shown).graphicsLayer { alpha = shown() }
            .then(
                if (label != null) {
                    Modifier.testTag(if (step > 0) VIEWER_NEXT_FRIEND else VIEWER_PREVIOUS_FRIEND)
                        .semantics { contentDescription = label }.pressSpring(press)
                } else {
                    Modifier
                },
            )
            .clip(CircleShape).background(colors.surfaceContainerHigh)
            .then(
                if (label != null) {
                    Modifier.clickable(press, indication = FocusLayer(CircleShape), enabled = reachable, onClickLabel = label, role = Role.Button) {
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
            spoken
                .padding(start = if (friend == null) PillEnd else 6.dp, end = PillEnd)
                .height(HeaderHeight),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (friend != null) Box(Modifier.graphicsLayer { alpha = lerp(BESIDE_FADE, 1f, wide()) }) { friend.avatar(HeaderAvatar) }
            Box(Modifier.graphicsLayer { alpha = wide() }, contentAlignment = Alignment.CenterStart) { age() }
        }
    }
}

@Composable
private fun HeaderAge(opening: TileOpening, item: SeriesItem?, reel: PostReel) {
    val counting = animateFloatAsState(if (reel.scrubbing) 1f else 0f, Motion.swapInOverlap)
    Box(contentAlignment = Alignment.CenterStart) {
        ViewerAge(
            opening,
            item,
            opening.viewer?.screenPager,
            Alignment.CenterStart,
            Modifier.graphicsLayer { alpha = 1f - counting.value },
            MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (counting.value > 0f) HeaderNote("${reel.heading + 1} / ${opening.items.size}", Modifier.graphicsLayer { alpha = counting.value })
    }
}

@Composable
private fun HeaderNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
}

@Composable
private fun ColumnScope.PostControls(opening: TileOpening, item: SeriesItem?, reel: PostReel) {
    val metered = opening.meteredReel != null && !reel.scrubbing
    val meterRow by animateDpAsState(if (metered) PanelMeterRow else 0.dp, Motion.panel(Dp.VisibilityThreshold))
    Box(Modifier.fillMaxWidth().tall { meterRow }, contentAlignment = Alignment.TopCenter) {
        if (metered) ClipMeterRow(opening, Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(PanelMeterRow))
    }
    val share = opening.share
    if (share == null && opening.items.size < 2) return
    BoxWithConstraints(Modifier.fillMaxWidth().height(PanelButton)) {
        val answering = (share as? ShareAction)?.reply?.value != null
        val stripAlpha = animateFloatAsState(if (answering) 0f else 1f, Motion.swapInOverlap)
        if (opening.items.size > 1) {
            val free = if (share != null) maxWidth - (PanelButton + StripInset) * 2 else maxWidth
            val room = stripLength(opening.items.size).coerceAtLeast(StripMinRoom).coerceAtMost(free)
            Box(
                Modifier.align(Alignment.Center).height(PanelButton).placedWhile { stripAlpha.value > 0f }.graphicsLayer { alpha = stripAlpha.value }
                    .holdsTouches(),
                contentAlignment = Alignment.Center,
            ) { PostStrip(reel, opening.items, room) }
        }
        if (share != null) Box(Modifier.align(Alignment.CenterStart)) { ViewerShare(share, item, PanelButton) }
    }
}

@Composable
private fun OwnFloor(opening: TileOpening, item: SeriesItem) {
    val own = opening.ownActions ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FloorGap), verticalAlignment = Alignment.Bottom) {
        OwnBell(own, item)
        Box(Modifier.weight(1f).height(PanelButton).wrapContentHeight(Alignment.Bottom, unbounded = true)) { own.rooms?.invoke(item, null) }
        OwnDelete(opening, own, item)
    }
}

// The band ends where a full pill's padding does and never reaches the avatar of a narrowed one.
private fun Modifier.dissolvesIntoEnd() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val band = (size.width - (HeaderAvatar + 6.dp).toPx()).coerceIn(0f, PillEnd.toPx())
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
    val disc = PanelButton.roundToPx()
    val full = measurable.measure(Constraints(maxWidth = widest.roundToPx().coerceAtLeast(disc), minHeight = disc, maxHeight = disc))
    val across = (lerp(disc, full.width.coerceAtLeast(disc), wide()) * shown()).roundToInt()
    layout(across, full.height) { full.place(0, 0) }
}

private fun Modifier.gapped(shown: () -> Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val gap = (FriendGap.roundToPx() * shown()).roundToInt()
    layout(placeable.width + gap, placeable.height) { if (shown() > 0f) placeable.place(0, 0) }
}

private fun Modifier.tall(height: () -> Dp) = layout { measurable, constraints ->
    val down = constraints.constrainHeight(height().coerceAtLeast(0.dp).roundToPx())
    val placeable = measurable.measure(constraints.copy(minHeight = down, maxHeight = down))
    layout(placeable.width, down) { placeable.place(0, 0) }
}

// A layer at alpha 0 still takes touches and answers accessibility, a child that is not placed does neither.
private fun Modifier.placedWhile(shown: () -> Boolean) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { if (shown()) placeable.place(0, 0) }
}
