@file:Suppress("ktlint:compose:lambda-param-in-effect")

package app.fresence.desktop.flyout

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.Zoomed
import app.fresence.desktop.displayScale
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.os.osCapabilities
import app.fresence.media.LocalWindowVisible
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connecting_title
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.room_online
import app.fresence.ui.resources.room_only_you
import app.fresence.ui.resources.roompage_hidden
import app.fresence.ui.resources.roompage_online
import app.fresence.ui.resources.status_seen
import app.fresence.ui.resources.update_required_title
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.datatransfer.Transferable
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlin.math.roundToInt
import kotlin.time.Clock

private val FlyoutWidth = 320.dp
private val ListMaxHeight = 380.dp
private val HeaderHeight = 52.dp
private val RowHeight = 60.dp
private val ListPadding = 10.dp
private val ScreenMargin = 12.dp
private val WindowSettleTolerance = 1.dp
private val TooltipClearance = 40.dp
private val FlyoutShape = RoundedCornerShape(16.dp)
private const val FLYOUT_TITLE = "Fresence flyout"

@Composable
internal fun Flyout(
    state: FlyoutState,
    platform: DesktopPlatform,
    actions: CoroutineScope,
    reports: LogReports,
    visible: Boolean,
    anchor: Point?,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val view = state.view(Clock.System.now())
    val signedIn = view.mode == FlyoutMode.Ready
    val friends = view.people
    val panels = remember { FlyoutActionsState(reports, actions, platform.http) }
    var picking by remember { mutableStateOf(false) }
    val heldOpen = picking || panels.panel.waitsForPhoto
    val dismissUnlessHeld by rememberUpdatedState { if (!heldOpen) onDismiss() }
    var cardHeight by remember { mutableStateOf(0.dp) }
    val windowHeight = rememberWindowHeight(flyoutHeight(friends.size, withActions = signedIn), visible) { cardHeight }
    val card = Dimension(FlyoutWidth.px(), windowHeight.px())
    val placement = remember(anchor, card) { flyoutPlacement(card, anchor) }
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = visible
    LaunchedEffect(visible, shown.isIdle) {
        if (!visible && shown.isIdle) panels.show(FlyoutPanel.Buttons)
    }
    val takesMedia = signedIn && view.canPost
    // The window takes its key handler once, when it is created.
    val onKey by rememberUpdatedState { event: KeyEvent ->
        when {
            event.type != KeyEventType.KeyDown -> false
            event.key == Key.Escape -> {
                if (panels.panel == FlyoutPanel.Buttons) onDismiss() else panels.show(FlyoutPanel.Buttons)
                true
            }
            event.key == Key.V && event.isCtrlPressed && takesMedia -> {
                panels.paste()
                true
            }
            else -> false
        }
    }
    @Suppress("DEPRECATION")
    Window(
        visible = visible || !shown.isIdle,
        onPreviewKeyEvent = { onKey(it) },
        create = {
            osCapabilities.ownWindows?.floatOwnWindow(FLYOUT_TITLE)
            ComposeWindow().apply {
                title = FLYOUT_TITLE
                type = java.awt.Window.Type.UTILITY
                isUndecorated = true
                isTransparent = true
                background = java.awt.Color(0, 0, 0, 0)
                isAlwaysOnTop = true
                isResizable = false
                addWindowFocusListener(object : WindowAdapter() {
                    override fun windowLostFocus(e: WindowEvent) = dismissUnlessHeld()
                })
            }
        },
        dispose = ComposeWindow::dispose,
        update = { window ->
            if (window.bounds != placement.bounds) window.bounds = placement.bounds
            if (visible && !heldOpen && !window.isFocused) {
                window.toFront()
                window.requestFocus()
            }
        },
    ) {
        var wasHeld by remember { mutableStateOf(false) }
        LaunchedEffect(heldOpen) {
            if (wasHeld && !heldOpen && visible && !window.isFocused) onDismiss()
            wasHeld = heldOpen
        }
        Zoomed(displayScale) {
            FresenceTheme(platform.dynamicColors) {
                val ticker = rememberTicker(running = visible)
                val minute = rememberMinute(ticker)
                val runner = rememberRunner(actions)
                val cards = remember { CardAmbient(FfmpegClipDecoder) }
                CompositionLocalProvider(
                    LocalNow provides ticker,
                    LocalMinute provides minute,
                    LocalWindowVisible provides visible,
                    LocalRunner provides runner,
                    *LocalCardAmbient providesWithMedia cards,
                ) {
                    Column {
                        if (placement.opensDown) Clearance(Modifier.height((placement.clearance / displayScale).dp), onDismiss)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Clearance(Modifier.matchParentSize(), onDismiss)
                            FlyoutCard(
                                shown,
                                placement,
                                takesDrops = takesMedia && platform.mediaPicker.takesDrops,
                                onDrop = panels::drop,
                                onHeight = { cardHeight = it },
                            ) {
                                FlyoutContent(
                                    view,
                                    panels,
                                    state,
                                    platform,
                                    onOpen,
                                    onPicking = { picking = it },
                                    onOpenVideo = { path ->
                                        panels.show(FlyoutPanel.Buttons)
                                        platform.take(TakenMedia.Video(path))
                                        onOpen()
                                    },
                                )
                            }
                        }
                        if (!placement.opensDown) Clearance(Modifier.height((placement.clearance / displayScale).dp), onDismiss)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun FlyoutCard(
    shown: MutableTransitionState<Boolean>,
    placement: Placement,
    takesDrops: Boolean,
    onDrop: (Transferable) -> Unit,
    onHeight: (Dp) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                dragging = true
            }
            override fun onExited(event: DragAndDropEvent) {
                dragging = false
            }
            override fun onEnded(event: DragAndDropEvent) {
                dragging = false
            }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                onDrop(event.awtTransferable)
                return true
            }
        }
    }
    AnimatedVisibility(
        shown,
        Modifier.fillMaxSize().wrapContentHeight(if (placement.opensDown) Alignment.Top else Alignment.Bottom),
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
            scaleIn(Motion.panel(Motion.RestFraction), initialScale = 0.9f, transformOrigin = placement.origin),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
            scaleOut(Motion.panel(Motion.RestFraction), targetScale = 0.95f, transformOrigin = placement.origin),
    ) {
        FlyoutSurface(
            Modifier.dragAndDropTarget(shouldStartDragAndDrop = { takesDrops }, target = target),
            border = if (dragging) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            onHeight = onHeight,
            content = content,
        )
    }
}

@Composable
fun FlyoutSurface(modifier: Modifier = Modifier, border: BorderStroke? = null, onHeight: (Dp) -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    Surface(
        modifier.onSizeChanged { onHeight(with(density) { it.height.toDp() }) },
        shape = FlyoutShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = border,
    ) {
        Column(content = content)
    }
}

// The window grows at once, so a growing card never meets its edge, and shrinks only after the card
// has folded down to the new height, so a shrinking card is not clipped.
@Composable
fun rememberWindowHeight(target: Dp, open: Boolean, cardHeight: () -> Dp): Dp {
    var held by remember { mutableStateOf(target) }
    LaunchedEffect(target, open) {
        if (!open || target >= held) {
            held = target
        } else {
            snapshotFlow(cardHeight).first { it <= target + WindowSettleTolerance }
            held = target
        }
    }
    return held
}

@Composable
fun ColumnScope.FlyoutContent(
    view: FlyoutView,
    panels: FlyoutActionsState,
    state: FlyoutState,
    platform: DesktopPlatform,
    onOpen: () -> Unit,
    onPicking: (Boolean) -> Unit,
    onOpenVideo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlyoutHeader(view.people, view.online, onOpen)
    FlyoutBody(view.mode, view.people, onOpen, modifier.weight(1f, fill = false))
    AnimatedVisibility(
        view.mode == FlyoutMode.Ready,
        enter = fadeIn(Motion.swapIn) + expandVertically(Motion.panel(IntSize.VisibilityThreshold)),
        exit = fadeOut(Motion.swapOut) + shrinkVertically(Motion.shrinkAfterSwapOut),
    ) {
        Column {
            FlyoutActions(
                panels,
                state,
                platform,
                lifetime = view.photoLifetime,
                canPost = view.canPost,
                takesDrops = platform.mediaPicker.takesDrops,
                onPicking = onPicking,
                onOpenVideo = onOpenVideo,
            )
        }
    }
}

private fun <S> AnimatedContentTransitionScope<S>.swapTransition(): ContentTransform = (fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)).using(null)

// Transparent, but part of the window: the cursor crossing it on the way from the icon keeps the focus.
@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun Clearance(modifier: Modifier, onDismiss: () -> Unit) {
    Box(modifier.fillMaxWidth().clickable(interactionSource = null, indication = null, onClick = onDismiss))
}

@Composable
private fun FlyoutHeader(friends: List<FlyoutPerson>, online: Int, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Fresence", style = MaterialTheme.typography.titleMedium)
        val count = if (friends.isNotEmpty()) stringResource(Res.string.room_online, online, friends.size + 1) else null
        AnimatedContent(count, transitionSpec = { swapTransition() }, label = "flyout_count") { text ->
            if (text != null) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

private data class FlyoutBodyState(val message: StringResource?, val friends: List<FlyoutPerson>)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun FlyoutBody(mode: FlyoutMode, friends: List<FlyoutPerson>, onOpen: () -> Unit, modifier: Modifier) {
    val empty = when {
        mode == FlyoutMode.Connecting -> Res.string.connecting_title
        mode == FlyoutMode.UpdateRequired -> Res.string.update_required_title
        friends.isEmpty() -> Res.string.room_only_you
        else -> null
    }
    AnimatedContent(
        FlyoutBodyState(empty, friends),
        modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)),
        transitionSpec = { swapTransition() },
        contentKey = { it.message },
        label = "flyout_body",
    ) { body ->
        if (body.message != null) {
            Box(Modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                Text(stringResource(body.message), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            FriendList(body.friends, onOpen)
        }
    }
}

@Composable
private fun FriendList(friends: List<FlyoutPerson>, onOpen: () -> Unit) {
    LazyColumn(Modifier.heightIn(max = ListMaxHeight), contentPadding = PaddingValues(vertical = ListPadding)) {
        items(friends, key = { it.account }) { friend ->
            FriendRow(
                friend,
                Modifier
                    .animateItem(fadeInSpec = Motion.swapIn, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = Motion.swapOut)
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun FriendRow(friend: FlyoutPerson, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(friend.name, friend.presence, dnd = friend.dnd, image = rememberAvatarImage(friend.avatar?.bytes?.toByteArray()))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                friend.name ?: stringResource(Res.string.member_unnamed),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val line = when (val presence = friend.presence) {
                Presence.Online -> stringResource(Res.string.roompage_online)
                is Presence.Incognito -> stringResource(Res.string.roompage_hidden)
                is Presence.Offline -> presence.seenAt?.let { stringResource(Res.string.status_seen, agoText(it)) }
                Presence.Unknown -> null
            }
            line?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

fun flyoutHeight(friends: Int, withActions: Boolean): Dp {
    val body = if (friends == 0) RowHeight else (RowHeight * friends + ListPadding * 2).coerceAtMost(ListMaxHeight)
    return HeaderHeight + body + if (withActions) FlyoutActionsHeight else 0.dp
}

private class Placement(val bounds: Rectangle, val pivot: Point, val clearance: Int) {
    val opensDown get() = pivot.y < bounds.centerY
    val origin get() = TransformOrigin(
        ((pivot.x - bounds.x).toFloat() / bounds.width).coerceIn(0f, 1f),
        if (opensDown) 0f else 1f,
    )
}

// A flyout opened from a bar touches it: on its way from the icon the cursor must not cross another
// window, or focus-follows-mouse hands focus to that window and the flyout closes. The bar's own
// tooltip under the icon gets the clearance strip instead of covering the card.
private fun flyoutPlacement(card: Dimension, anchor: Point?): Placement {
    val margin = ScreenMargin.px()
    barAnchor(anchor)?.let { (at, work) ->
        val clearance = TooltipClearance.px()
        val size = Dimension(card.width, card.height + clearance)
        return Placement(Rectangle(placeNear(at, size, work, margin, barGap = 0), size), at, clearance)
    }
    val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val work = env.maximumWindowBounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(env.defaultScreenDevice.defaultConfiguration)
    val corner = taskbarCorner(work, insets)
    return Placement(Rectangle(placeNear(corner, card, work, margin, barGap = margin), card), corner, clearance = 0)
}

private fun Dp.px(): Int = (value * displayScale).roundToInt()

private fun barAnchor(anchor: Point?): Pair<Point, Rectangle>? {
    if (anchor == null) return null
    val work = osCapabilities.screenGeometry?.workArea(anchor)
    return anchor to (work ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds)
}

internal fun clickPoint(reported: Point?): Point? = reported ?: osCapabilities.screenGeometry?.cursor()

private fun taskbarCorner(work: Rectangle, insets: Insets) = Point(
    if (insets.left > insets.right) work.x else work.x + work.width,
    if (insets.top > insets.bottom) work.y else work.y + work.height,
)

internal fun placeNear(anchor: Point, size: Dimension, work: Rectangle, margin: Int, barGap: Int): Point {
    val x = (anchor.x - size.width / 2).coerceAtMost(work.x + work.width - size.width - margin).coerceAtLeast(work.x + margin)
    val y = if (anchor.y < work.centerY) work.y + barGap else work.y + work.height - size.height - barGap
    return Point(x, y)
}
