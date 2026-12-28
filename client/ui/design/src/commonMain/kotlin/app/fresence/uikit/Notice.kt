@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.SettleEnd
import app.fresence.uikit.theme.SettleOffset
import app.fresence.uikit.theme.SettleValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

enum class NoticeKind(val symbol: String) { DONE("check_circle"), ERROR("error") }

private val InfoDuration = 3.seconds
private val ActionDuration = 6.seconds

@Suppress("ktlint:standard:max-line-length")
class Notice(
    val message: String,
    val actionLabel: String? = null,
    val kind: NoticeKind = NoticeKind.DONE,
    val window: Duration? = null,
    val code: String? = null,
    val mustBeRead: Boolean = false,
) {
    val duration: Duration get() = window ?: if (actionLabel == null) InfoDuration else ActionDuration

    internal fun holdsBack(next: Notice): Boolean = mustBeRead || actionLabel != null && next.actionLabel == null
}

enum class NoticeResult { DISMISSED, ACTION, LAPSED }

@Stable
class ShownNotice internal constructor(val notice: Notice, private val notices: Notices) {
    internal val result = CompletableDeferred<NoticeResult>()
    internal var total: Duration? = null
    internal var elapsed by mutableStateOf(Duration.ZERO)
    internal var pressed by mutableStateOf(false)
    internal val hover = MutableInteractionSource()
    internal var hovered by mutableStateOf(false)
    internal var host by mutableStateOf<NoticeHostToken?>(null)
    internal val remaining: Duration get() = ((total ?: notice.duration) - elapsed).coerceAtLeast(Duration.ZERO)

    internal fun close(result: NoticeResult) = notices.close(this, result)
}

@Stable
class Notices {
    var shown by mutableStateOf<ShownNotice?>(null)
        private set
    val anchors = mutableStateMapOf<Any, Rect>()
    val keepClear = mutableStateMapOf<Any, Rect>()
    internal val hosts = mutableStateListOf<NoticeHostToken>()
    internal var holds by mutableIntStateOf(0)
    var logError: (event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) -> Unit = { _, _, _ -> }

    suspend fun show(notice: Notice): NoticeResult {
        awaitTurn(notice)
        shown?.let { close(it, NoticeResult.LAPSED) }
        val next = ShownNotice(notice, this).also { it.host = topHost() }
        shown = next
        return coroutineScope {
            val watch = launch {
                delay(notice.duration * StrandedFactor)
                logStranded(next)
            }
            try {
                next.result.await()
            } finally {
                watch.cancel()
                close(next, NoticeResult.LAPSED)
            }
        }
    }

    private fun logStranded(item: ShownNotice) {
        logError(
            "notice_stranded",
            arrayOf("hostOf" to hostOf(item)?.label, "holds" to holds, "hosts" to hosts.joinToString(",") { it.label }),
            null,
        )
    }

    private suspend fun awaitTurn(next: Notice) {
        while (true) {
            val ahead = shown?.takeIf { it.notice.holdsBack(next) && !it.result.isCompleted } ?: return
            ahead.result.await()
        }
    }

    internal fun topHost(): NoticeHostToken? = hosts.lastOrNull { it.layer == NoticeLayer.SHEET || it.ownWindow }
        ?: hosts.lastOrNull { it.inline }
        ?: hosts.lastOrNull()

    // A slot on top takes a notice from the screen host and the newest slot from an older one; a sheet keeps its own
    // and does not take one. A binding to a host that is gone falls back to the top host.
    internal fun hostOf(item: ShownNotice): NoticeHostToken? {
        val top = topHost()
        val bound = item.host?.takeIf { it in hosts } ?: return top
        return if (bound.layer == NoticeLayer.SCREEN && top != null && top.inline && top !== bound) top else bound
    }

    internal fun shownIn(token: NoticeHostToken): ShownNotice? = shown?.takeIf { holds == 0 && hostOf(it) === token }

    internal fun release(token: NoticeHostToken): ShownNotice? {
        hosts -= token
        return shown?.takeIf { it.host === token }?.also { it.host = null }
    }

    fun close(item: ShownNotice, result: NoticeResult) {
        if (shown === item) shown = null
        item.result.complete(result)
    }
}

private val NoticeMaxWidth = 480.dp
private val NoticeMargin = 12.dp
private val SlotTop = 4.dp
private val AnchorGap = 12.dp
private val BottomGap = 16.dp
private val DismissDistance = 24.dp
private val DismissVelocity = 250.dp
private val FadeDistance = 112.dp

// A sheet is its own window above the app and hides the screen host under its scrim.
enum class NoticeLayer { SCREEN, SHEET }

internal class NoticeHostToken(val layer: NoticeLayer, val inline: Boolean = false, val ownWindow: Boolean = false) {
    val label: String get() = layer.name.lowercase() + if (inline) "_inline" else ""
}

private const val StrandedFactor = 2

// A notice stays in the host that was on top when it was shown: a sheet or dialog opened later does not take it.
// A sheet notice fades while a back swipe pulls the sheet and closes when the sheet leaves, never hopping to the
// screen. A leaving sheet takes no new notice, so one raised as it closes shows on the screen.
@Composable
@Suppress("ktlint:standard:max-line-length")
fun NoticeHost(
    notices: Notices,
    modifier: Modifier = Modifier,
    layer: NoticeLayer = NoticeLayer.SCREEN,
    edge: (() -> Float?)? = null,
    pulled: Boolean = false,
    leaving: Boolean = false,
) {
    val token = remember(layer) { NoticeHostToken(layer) }
    val item = rememberShownNotice(notices, token, leaving)
    when (layer) {
        NoticeLayer.SCREEN -> ScreenNotice(notices, item, modifier)
        NoticeLayer.SHEET -> SheetNotice(notices, item, modifier, edge, pulled)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun ScreenNotice(notices: Notices, item: ShownNotice?, modifier: Modifier) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val glide = remember { NoticeGlide(scope) }
    Box(
        modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawingAboveKeyboard.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        AnimatedNotice(
            item,
            Modifier.placedAbove(glide) {
                notices.anchors.values.minByOrNull { it.top }?.translate(-origin)
            },
            Modifier.keepClearIn(notices.keepClear),
        )
    }
}

// Anchors report their bounds every frame while they animate, so the glide is retargeted mid-flight: a spring
// carries its velocity over, a tween would restart from rest each frame and stutter.
private class NoticeGlide(private val scope: CoroutineScope) {
    private var bottom: SettleValue? = null
    private var aim = 0

    fun bottomAt(target: Int): Int {
        val glide = bottom ?: Settle(target.toFloat(), scope, GlideSpring).also {
            bottom = it
            aim = target
        }
        if (target != aim) {
            aim = target
            glide.settle(target.toFloat())
        }
        return glide.value.roundToInt()
    }
}

private val GlideSpring = Motion.panel<Float>(1f)

// The sheet holds its controls edge to edge, so the notice leaves it for the scrim above, which only dismisses
// the sheet. A sheet too tall for that gets the notice over its handle strip.
@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun SheetNotice(notices: Notices, item: ShownNotice?, modifier: Modifier, edge: (() -> Float?)?, pulled: Boolean) {
    val density = LocalDensity.current
    val top = WindowInsets.safeDrawingWithoutKeyboard.getTop(density)
    val placement = remember(density, top, edge) { AboveSheet(top, with(density) { AnchorGap.roundToPx() }, with(density) { NoticeMargin.roundToPx() }, edge) }
    val shown = animateFloatAsState(if (pulled) 0f else 1f, MaterialTheme.motionScheme.fastEffectsSpec())
    Box(modifier) {
        Popup(popupPositionProvider = placement, properties = PopupProperties(focusable = false)) {
            AnimatedNotice(item, Modifier.widthIn(max = NoticeMaxWidth).graphicsLayer { alpha = shown.value }.reportsUserActed())
        }
    }
}

private class AboveSheet(private val top: Int, private val gap: Int, private val margin: Int, private val edge: (() -> Float?)?) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(margin, max(margin, windowSize.width - margin - popupContentSize.width))
        val bottom = edge?.invoke()?.roundToInt() ?: anchorBounds.top
        val above = bottom - gap - popupContentSize.height
        return IntOffset(x, if (above >= top) above else bottom)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-naming", "ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun AnimatedNotice(item: ShownNotice?, modifier: Modifier, pill: Modifier = Modifier, fromTop: Boolean = false, compact: Boolean = false) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fastEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val transition = updateTransition(item)
    MarkFrames(FrameAction.NOTICE) { transition.isRunning }
    transition.AnimatedContent(
        modifier,
        contentAlignment = if (fromTop) Alignment.TopCenter else Alignment.BottomCenter,
        transitionSpec = {
            if (initialState != null && targetState != null) return@AnimatedContent EnterTransition.None togetherWith ExitTransition.None using null
            noticeEnterExit(fromTop, effects, fastEffects)
        },
    ) { shown ->
        if (shown != null) DismissibleNotice(shown, pill, compact)
    }
}

internal fun noticeEnterExit(fromTop: Boolean, effects: FiniteAnimationSpec<Float>, fastEffects: FiniteAnimationSpec<Float>): ContentTransform {
    val origin = TransformOrigin(0.5f, if (fromTop) 0f else 1f)
    val slide = if (fromTop) -1 else 1
    return ContentTransform(
        fadeIn(effects) + scaleIn(Motion.panel(Motion.RestFraction), initialScale = 0.9f, transformOrigin = origin) +
            slideInVertically(Motion.panel(IntOffset.VisibilityThreshold)) { slide * it / 3 },
        fadeOut(fastEffects) + scaleOut(Motion.panel(Motion.RestFraction), targetScale = 0.95f, transformOrigin = origin),
        sizeTransform = SizeTransform(clip = false),
    )
}

@Stable
class NoticeSlotState internal constructor(internal val inset: SettleValue) {
    internal var height by mutableIntStateOf(0)
}

@Composable
fun rememberNoticeSlot(): NoticeSlotState {
    val scope = rememberCoroutineScope()
    return remember { NoticeSlotState(Settle(0f, scope, Motion.panel(1f))) }
}

// A surface that takes its notice from the screen host: while the slot is composed new notices and the one already
// showing move into it, and when it leaves a notice still showing goes back to the screen host with the time it has
// left.
@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
fun NoticeSlot(
    modifier: Modifier = Modifier,
    state: NoticeSlotState = rememberNoticeSlot(),
    top: Dp = SlotTop,
    bottom: Dp = 0.dp,
    ownWindow: Boolean = false,
    compact: Boolean = false,
) {
    val notices = LocalRunner.current.notices
    val token = remember(ownWindow) { NoticeHostToken(NoticeLayer.SCREEN, inline = true, ownWindow = ownWindow) }
    val item = rememberShownNotice(notices, token)
    val gap = with(LocalDensity.current) { NoticeMargin.roundToPx() }
    val clearance = if (item == null) 0 else state.height + gap
    LaunchedEffect(clearance) { state.inset.settle(clearance.toFloat()) }
    AnimatedNotice(
        item,
        modifier.fillMaxWidth(),
        Modifier.onSizeChanged {
            state.height = it.height
        }.padding(top = top, bottom = bottom, start = NoticeMargin, end = NoticeMargin).wrapContentWidth().widthIn(max = NoticeMaxWidth),
        fromTop = true,
        compact = compact,
    )
}

fun Modifier.clearOf(slot: NoticeSlotState, rest: Dp): Modifier = layout { measurable, constraints ->
    val top = max(rest.roundToPx(), slot.inset.value.roundToInt()).coerceAtMost(constraints.maxHeight)
    val placeable = measurable.measure(constraints.offset(vertical = -top))
    layout(placeable.width, placeable.height + top) { placeable.place(0, top) }
}

@Composable
fun HoldNotices() {
    val notices = LocalRunner.current.notices
    DisposableEffect(notices) {
        notices.holds++
        onDispose { notices.holds-- }
    }
}

private fun Modifier.placedAbove(glide: NoticeGlide, anchor: () -> Rect?) = layout { measurable, constraints ->
    val margin = NoticeMargin.roundToPx()
    val width = minOf(constraints.maxWidth - 2 * margin, NoticeMaxWidth.roundToPx()).coerceAtLeast(0)
    val placeable = measurable.measure(Constraints(maxWidth = width))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val target = anchor()
        val floor = constraints.maxHeight - BottomGap.roundToPx()
        val bottom = glide.bottomAt(target?.let { minOf(it.top.toInt() - AnchorGap.roundToPx(), floor) } ?: floor).coerceAtLeast(placeable.height)
        placeable.place(((constraints.maxWidth - placeable.width) / 2).coerceAtLeast(margin), bottom - placeable.height)
    }
}

@Composable
private fun rememberShownNotice(notices: Notices, token: NoticeHostToken, leaving: Boolean = false): ShownNotice? {
    DisposableEffect(notices, leaving) {
        if (!leaving) notices.hosts += token
        onDispose {
            val bound = notices.release(token)
            if (token.layer == NoticeLayer.SHEET && bound != null) notices.close(bound, NoticeResult.LAPSED)
        }
    }
    val item = notices.shownIn(token)
    SideEffect { item?.host = token }
    item?.let { NoticeTimer(notices, it) }
    return item
}

@Composable
private fun NoticeTimer(notices: Notices, item: ShownNotice) {
    val accessibility = LocalAccessibilityManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(item, lifecycle) {
        val duration = item.notice.duration

        @Suppress("ktlint:standard:max-line-length")
        val total = item.total ?: if (item.notice.window != null) {
            duration
        } else {
            accessibility?.calculateRecommendedTimeoutMillis(
                duration.inWholeMilliseconds,
                containsIcons = true,
                containsText = true,
                containsControls =
                item.notice.actionLabel != null,
            )
                ?.milliseconds ?: duration
        }
        item.total = total
        lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { onScreen ->
            if (!onScreen) return@collectLatest
            var last = withFrameNanos { it }
            while (item.elapsed < total) {
                val now = withFrameNanos { it }
                if (!item.pressed && !item.hovered) item.elapsed += (now - last).nanoseconds
                last = now
            }
            notices.close(item, NoticeResult.LAPSED)
        }
    }
}

const val NOTICE_TAG = "notice"
const val DOCK_TAG = "dock"

private class DragAnchor {
    var from = Offset.Zero
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun DismissibleNotice(item: ShownNotice, modifier: Modifier, compact: Boolean) {
    val scope = rememberCoroutineScope()
    val drag = remember { Settle(Offset.Zero, scope, Motion.panel(Offset.VisibilityThreshold)) }
    MarkFrames(FrameAction.NOTICE) { drag.running }
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop
    val anchor = remember { DragAnchor() }
    val hovering by item.hover.collectIsHoveredAsState()
    LaunchedEffect(hovering) { item.hovered = hovering }
    val handlers = GestureHandlers(
        onPress = {
            item.pressed = true
            anchor.from = drag.value
            if (drag.running) drag.follow(anchor.from)
        },
        onDrag = { drag.follow((anchor.from + it.travel).let { at -> Offset(at.x, max(0f, at.y)) }) },
        onEnd = { effect, touch ->
            item.pressed = false
            val distance = with(density) { DismissDistance.toPx() }
            val fling = with(density) { DismissVelocity.toPx() }
            val fade = with(density) { FadeDistance.toPx() }
            val thrown = touch.velocity().let { Offset(it.x, max(0f, it.y)) }
            val toward = drag.value
            val released = effect == GestureEffect.Released
            val flung = toward.getDistance() > slop && thrown.getDistance() > fling && thrown.dot(toward) > 0f
            val away = if (flung) thrown else toward.takeIf { abs(it.x) > distance || it.y > distance }
            when {
                effect == GestureEffect.Tapped -> item.close(NoticeResult.DISMISSED)
                released && away != null -> scope.launch { if (drag.throwOut(away, thrown, fade).arrived) item.close(NoticeResult.DISMISSED) }
                else -> drag.settle(Offset.Zero, thrown)
            }
        },
    )
    NoticePill(
        item.notice,
        modifier
            .testTag(NOTICE_TAG)
            .hoverable(item.hover)
            .gestureOwner(item, handlers, holds = true, requireUnconsumed = false, settling = { drag.running })
            .graphicsLayer {
                translationX = drag.value.x
                translationY = drag.value.y
                alpha = 1f - (drag.value.getDistance() / FadeDistance.toPx()).coerceIn(0f, 1f)
            }
            .semantics {
                liveRegion = LiveRegionMode.Polite
                dismiss {
                    item.close(NoticeResult.DISMISSED)
                    true
                }
            },
        remaining = { item.remaining },
        compact = compact,
    ) { item.close(NoticeResult.ACTION) }
}

private fun Offset.dot(other: Offset) = x * other.x + y * other.y

private suspend fun SettleOffset.throwOut(direction: Offset, velocity: Offset, fade: Float): SettleEnd {
    val unit = direction / direction.getDistance()
    return settleTo(value + unit * (fade + value.getDistance()), velocity) { it.getDistance() >= fade }
}

@Composable
fun NoticeAnchor(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val notices = LocalRunner.current.notices
    val key = remember { Any() }
    DisposableEffect(notices) {
        onDispose { notices.anchors -= key }
    }
    Box(
        modifier.onGloballyPositioned {
            val next = it.boundsInRoot()
            when {
                next.isEmpty -> notices.anchors -= key
                notices.anchors[key] != next -> notices.anchors[key] = next
            }
        },
    ) { content() }
}
