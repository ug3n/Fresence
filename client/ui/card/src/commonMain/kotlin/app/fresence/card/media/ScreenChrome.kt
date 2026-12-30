package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.resources.viewer_next_friend
import app.fresence.card.resources.viewer_previous_friend
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.RoomsPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia
import app.fresence.uikit.theme.OnMediaBright
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

const val VIEWER_PANEL = "viewer_panel"
const val VIEWER_HEADER = "viewer_header"

private val HeaderSides = 12.dp
private val HeaderAvatar = 40.dp
private val HeaderHeight = 48.dp
private val AvatarTop = 8.dp
private val NameTop = 6.dp
private val NameStart = 12.dp
private val RoomsLineUp = 14.dp
private val HeaderButtonTop = 4.dp
private val HeaderButton = 48.dp
private const val OUT_OF_SIGHT = 2f
private const val HALF_A_PAGE = 0.5f

// Friends lie in a row a page apart, and their place comes only from the pager's page and its offset.
@Stable
internal class FriendPosition(viewer: () -> MediaViewerState?) {
    val viewer by derivedStateOf(viewer)
    val rests: Int? by derivedStateOf { at.takeIf { it % 1f == 0f }?.toInt() }

    val at: Float get() = viewer?.friendAt ?: 0f

    // A place is a friend on one lap, so a room of two has the other one on both sides.
    val slots: List<Int> by derivedStateOf {
        val friends = this.viewer?.friends.orEmpty()
        if (friends.size < 2) friends.indices.toList() else ((floor(at).toInt() - 1)..(ceil(at).toInt() + 1)).toList()
    }

    val near: List<TileSite> by derivedStateOf { slots.mapNotNull { this.viewer?.friendIn(it) }.distinct() }

    val onScreen: List<TileSite> by derivedStateOf { near.filter { it === this.viewer?.tile || abs(away(it)) < 1f } }

    val composed: List<FriendChrome> by derivedStateOf {
        val viewer = this.viewer ?: return@derivedStateOf emptyList()
        onScreenOr(FriendPart.AGE).map { friend ->
            val nearest = abs(away(friend)) < HALF_A_PAGE
            FriendChrome(
                friend,
                friend.opening,
                viewer.shownIn(friend),
                nearest = nearest,
                current = friend === viewer.tile,
                previous = if (nearest) beside(-1) else null,
                next = if (nearest) beside(1) else null,
            )
        }
    }

    val withControls: List<TileSite> by derivedStateOf { onScreenOr(FriendPart.CONTROLS) }

    val pages: List<Int> by derivedStateOf {
        val place = this.viewer?.position ?: return@derivedStateOf emptyList()
        (floor(place).toInt()..ceil(place).toInt()).toList()
    }

    fun away(friend: TileSite): Float = viewer?.away(friend) ?: OUT_OF_SIGHT

    private fun beside(step: Int): TileSite? = rests?.plus(step)?.takeIf { it in slots }?.let { viewer?.friendIn(it) }

    private fun onScreenOr(part: FriendPart) = (onScreen + viewer?.chrome?.friendsWith(part).orEmpty()).distinct()
}

// The runtime enters every scope that reads a value derived from the pager on each frame of a swipe, changed or not.
// ScreenChrome alone composes from the position, and the header and panel of a friend get what they show as parameters.
@Stable
internal data class FriendChrome(
    val friend: TileSite,
    val opening: TileOpening?,
    val shown: SeriesItem?,
    val nearest: Boolean,
    val current: Boolean,
    val previous: TileSite?,
    val next: TileSite?,
)

@Composable
internal fun ScreenChrome(screen: MediaScreen, position: FriendPosition, modifier: Modifier = Modifier) {
    val viewer = position.viewer ?: return
    val shown = animateFloatAsState(if (viewer.controls) 1f else 0f, if (viewer.controls) Motion.stateLayerIn else Motion.stateLayerOut)
    val mount = viewer.chrome
    RunsChromeMount(viewer)
    val friends = position.composed
    val reached = screen.takesInput(viewer)
    val density = LocalDensity.current
    val statusBar = WindowInsets.safeDrawingWithoutKeyboard
    val header = Modifier.shadesDown({ viewer.shades }) { statusBar.getTop(density).toFloat() }
    Box(modifier.fillMaxSize()) {
        if (mount.has(ChromePart.HEADER)) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.then(header)) {}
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
            Box(Modifier.fillMaxSize().placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }) {
                if (mount.has(ChromePart.HEADER)) ScreenHeader(screen, position, viewer, viewer.tile, friends, reached)
                if (mount.has(ChromePart.CONTROLS)) {
                    friends.forEach { chrome ->
                        val opening = chrome.opening ?: return@forEach
                        if (chrome.friend !in position.withControls) return@forEach
                        key(viewer, chrome.friend) {
                            FriendPanel(position, viewer, chrome.friend, opening, chrome.shown, chrome.current, reached && chrome.current)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.ScreenHeader(
    screen: MediaScreen,
    position: FriendPosition,
    viewer: MediaViewerState,
    current: TileSite,
    friends: List<FriendChrome>,
    reached: Boolean,
) {
    Box(
        Modifier.align(Alignment.TopCenter).hiddenWhile(current.opening?.series?.gripped == true)
            .fillMaxWidth().padding(horizontal = HeaderSides).zIndex(1f),
    ) {
        val share = current.opening?.share
        Box(Modifier.padding(end = if (share == null) HeaderButton else HeaderButton * 2).heightIn(min = HeaderHeight).testTag(VIEWER_HEADER)) {
            friends.forEach { chrome ->
                key(viewer, chrome.friend) { FriendHeader(screen, position, viewer, chrome, reached && chrome.nearest) }
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = HeaderButtonTop)) {
            if (viewer.chrome.has(ChromePart.FLOOR)) {
                Box {
                    friends.forEach { chrome ->
                        key(viewer, chrome.friend) { DeleteShown(position, chrome, reached && chrome.current) }
                    }
                }
            }
            if (share != null) ShareShown(share, viewer.shownIn(current), reached)
            CloseViewer(viewer, reached)
        }
    }
}

@Composable
private fun DeleteShown(position: FriendPosition, chrome: FriendChrome, reached: Boolean) {
    val opening = chrome.opening ?: return
    val own = opening.ownActions ?: return
    val item = chrome.shown ?: return
    val spoken = if (chrome.current) Modifier else Modifier.clearAndSetSemantics {}
    val near = { 1f - abs(position.away(chrome.friend)) / HALF_A_PAGE }
    CompositionLocalProvider(LocalStageReach provides reached) {
        Box(spoken.placedWhile { near() > 0f }.graphicsLayer { alpha = near().coerceIn(0f, 1f) }) { OwnDelete(opening, own, item, ButtonGround.SCREEN) }
    }
}

@Composable
private fun ShareShown(share: (SeriesItem) -> Unit, item: SeriesItem?, reached: Boolean) {
    CompositionLocalProvider(LocalStageReach provides reached) { ViewerShareButton(share, item, HeaderButton, ButtonGround.SCREEN) }
}

// A provider's content reruns with every run of the function around it, so each one lives in a function that can skip.
@Composable
private fun CloseViewer(viewer: MediaViewerState, reached: Boolean) {
    CompositionLocalProvider(LocalStageReach provides reached) {
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, HeaderButton, ground = ButtonGround.SCREEN) {
            viewer.showFullScreen(false)
        }
    }
}

@Composable
private fun BoxScope.FriendPanel(
    position: FriendPosition,
    viewer: MediaViewerState,
    friend: TileSite,
    opening: TileOpening,
    item: SeriesItem?,
    current: Boolean,
    reached: Boolean,
) {
    CompositionLocalProvider(LocalStageReach provides reached) {
        val spoken = if (current) Modifier else Modifier.clearAndSetSemantics {}
        Box(spoken.align(Alignment.BottomCenter)) {
            ScreenPanel(viewer, friend, opening, item) { position.away(friend) }
        }
    }
}

@Composable
private fun FriendHeader(screen: MediaScreen, position: FriendPosition, viewer: MediaViewerState, chrome: FriendChrome, reached: Boolean) {
    CompositionLocalProvider(LocalStageReach provides reached) { FriendRow(screen, position, viewer, chrome) }
}

@Composable
private fun FriendRow(screen: MediaScreen, position: FriendPosition, viewer: MediaViewerState, chrome: FriendChrome) {
    val friend = chrome.friend
    val nearest = chrome.nearest
    val owner = friend.owner
    val spoken = if (nearest) Modifier else Modifier.clearAndSetSemantics {}
    val besideDelete = Modifier.padding(end = if (chrome.opening?.ownActions == null) 0.dp else HeaderButton)
    Row(spoken.ridesWith(viewer) { position.away(friend) }.then(besideDelete)) {
        if (owner != null) {
            Box(Modifier.holdsTouches().padding(top = AvatarTop)) { owner.avatar(HeaderAvatar) }
        }
        Column(Modifier.weight(1f, fill = false).padding(top = NameTop)) {
            if (owner != null) {
                val name = owner.name()
                val steps = friendSteps(viewer, chrome)
                val voice = if (nearest) {
                    Modifier.testTag(POST_RING_NAME).semantics {
                        contentDescription = name
                        customActions = steps
                    }
                } else {
                    Modifier.clearAndSetSemantics {}
                }
                Text(
                    name,
                    Modifier.holdsTouches().padding(start = NameStart).then(voice),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            chrome.opening?.let { UnderName(screen, viewer, friend, it, chrome.shown) }
        }
    }
}

@Composable
private fun UnderName(screen: MediaScreen, viewer: MediaViewerState, friend: TileSite, opening: TileOpening, shown: SeriesItem?) {
    val rooms = opening.ownActions?.rooms
    if (rooms == null) {
        val rest = rememberScreenMediaRest(screen.window.height.roundToInt())
        val overMedia = shown?.aspect()?.let { rest.liesUnderHeader(screen.window.width, it) } == true
        Box(Modifier.holdsTouches().padding(start = NameStart)) {
            ViewerAge(
                opening,
                shown,
                opening.viewer?.screenPager,
                Alignment.CenterStart,
                style = MaterialTheme.typography.bodyMedium,
                color = if (overMedia) OnMediaBright else OnMedia,
            )
        }
    } else if (viewer.chrome.has(ChromePart.FLOOR)) {
        val named = friend.owner != null
        val place = remember(named) { RoomsPlace.Screen(lineUp = if (named) RoomsLineUp else 0.dp) }
        shown?.let { item -> rooms(item, place) }
    }
}

@Composable
private fun friendSteps(viewer: MediaViewerState, chrome: FriendChrome): List<CustomAccessibilityAction> {
    val beside = listOf(
        Triple(-1, chrome.previous, Res.string.viewer_previous_friend),
        Triple(1, chrome.next, Res.string.viewer_next_friend),
    )
    return beside.mapNotNull { (step, friend, label) ->
        friend?.owner?.let {
            CustomAccessibilityAction(stringResource(label, it.name())) {
                val takes = viewer.phase.takesPaging
                if (takes) viewer.flipToFriend(step)
                takes
            }
        }
    }
}
