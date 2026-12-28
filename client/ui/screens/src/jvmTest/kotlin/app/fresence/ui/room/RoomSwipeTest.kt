package app.fresence.ui.room

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.ui.RoomPanelWidth
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.closingAfter
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.app.unthrottledClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.home_invite_friend
import app.fresence.ui.resources.room_menu
import app.fresence.ui.room.clip.ClipFabGlyph
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.FabMargin
import app.fresence.ui.room.clip.after
import app.fresence.ui.room.clip.ink
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomPosts
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.status.StatusState
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.getString
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Now = Instant.parse("2026-10-06T12:00:00Z")
private const val FIRST_NAME = "First room"
private const val SECOND_NAME = "Second room"
private const val LAST_NAME = "Last room"
private const val ARRIVAL_FRAMES = 60
private const val BLEND_ROUNDING = 3f / 255f
private const val FAR_NAME = "Far room"
private const val SCREEN = "screen"
private const val FAB = "fab"
private val ButtonColor = Color(0xFFFF00FF)
private const val PAST_THE_END = 4000f
private const val PULL = 400f
private const val PULL_STEPS = 20
private const val FLICK_REACH = 0.15f
private const val MID_SCROLL = 150f
private const val SLIDE_SETTLE_MS = 800L
private const val PILL_PRIMED_MS = 1100L
private val PlacedPill = hasTestTag("room_pull_hint") and SemanticsMatcher("is placed") { it.layoutInfo.isPlaced }
private const val WHEEL_IDLE_MS = 700L
private const val SLIDE_OUT_MS = 200L
private const val PULL_FRAMES = 12
private const val RING_CHECKED_FROM = 0.3f
private const val RING_CHECKED_TO = 0.99f
private const val SETTLE_FRAMES = 30
private const val LANDING_FRAMES = 10
private const val TWITCHY_SEED = 20261126
private const val TWITCHY_TOUCHES = 100
private val FLICK_LENGTHS = listOf(2, 5, 9)
private const val TWITCHY_REACH = 0.6f
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val TWITCHY_MIN_LANDINGS = 1
private val LIST_FOLLOWING_ACTIONS = setOf(FrameAction.CARD_TOGGLE.code)
private const val PULL_PER_FRAME = 10
private const val CROSSING_PER_FRAME = 80
private const val CROSSING_PULL = 0.7f
private const val CANCELLED_PULL = 0.35f
private const val COMMIT_PULL = 0.5f
private const val CAPSULE_PULL_PER_FRAME = 10
private const val FRAME_MS = 16
private const val FAR_PICK_COVER_CARDS = 3
private const val PICK_FIRST_MOVE_MS = 120
private const val PICK_SLIDE_FRAMES = 5
private const val PANEL_MIN_FRAMES = 4
private val WIDE_WINDOW = 1400.dp
private const val PANEL_LEAVE_FRAMES = 3
private const val PANEL_PRIME_MS = 1100L
private const val FADE_SLACK = 0.05f
private const val FADE_LAG_FRAMES = 2
private const val SHADOW_REACH_PX = 40f
private const val SCRIM_STRIDE = 4
private const val RGB_CHANNELS = 3
private const val INK_CORE = 0.6f
private const val INK_PIXELS_MIN = 8
private const val INK_VISIBLE = 0.2f
private const val INK_DRAWN = 0.5f
private const val SLOW_PICK_FRAMES = 12
private const val SLOW_FRAME_MS = 40L
private const val STALL_FRAME_MS = 90L
private const val MISSED_FRAME_MS = 33L
private val PIXEL_PICK_FRAMES_MS = listOf(1L, 8L, 8L, 10L, 7L, 8L, 9L, 10L, 8L, 6L, 9L, 7L, 8L, 8L) + List(40) { 8L }
private const val PRESS_HELD_MS = 300L
private const val PRESS_SLACK = 2f / 255f
private const val NANOS_PER_MS = 1_000_000L
private val PILL = listOf("PullHint", "PullDownHint")
private val PANEL = listOf("RoomPanel", "PanelRow", "PanelButton")
private const val FOLD_FRAMES = 5
private const val GAP_MIN_PX = 10f
private const val GAP_FRAMES = 3
private const val EDGE_ROWS = 3
private const val FAINT = 0.1f
private const val DIP = 0.01f
private const val SCROLL_STEP = 24
private const val NEAR_REST = 0.05f
private const val PANEL_GONE_TRAVEL = 0.25f
private const val SCREEN_WIDTH_PX = 360f
private const val SCREEN_HEIGHT_PX = 640f
private const val WIDE_WIDTH_PX = 2000f
private const val ROOMS_WIDTH_PX = 1232f

@OptIn(ExperimentalTestApi::class)
abstract class RoomSwipeScenes : MainClockTest() {
    internal fun runBare(effectContext: CoroutineContext = EmptyCoroutineContext, testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) =
        runEagerOnMainClock(effectContext, testTimeout) { block() }

    internal class Rooms(count: Int = 3, val tracked: Boolean = false, val fab: Boolean = false, val pressFocus: Boolean = true) {
        val clock = DemoClock(Now)
        val base: AppModel = sampleModel(Now)
        val original: RoomView = base.rooms.first()
        val first: RoomView = original.copy(name = RoomName(FIRST_NAME))
        val second = original.copy(id = Sample.weekend, name = RoomName(SECOND_NAME))
        val last = original.copy(id = Sample.office, name = RoomName(LAST_NAME), members = original.members.filter { it.account == Sample.me })
        val far = original.copy(id = Sample.bookClub, name = RoomName(FAR_NAME))
        val rooms = if (count > 3) listOf(first, second, far, last) else listOf(first, second, last).take(count)
        val model = base.copy(rooms = rooms, cards = rooms.associate { it.id to base.cards.getValue(original.id) })
        val agent = SampleAgent(clock, model)
        lateinit var home: RoomsState
        lateinit var swipe: RoomSwipe
        var selected: RoomId
            get() = checkNotNull(home.ui.current)
            set(value) = home.select(value)
        val haptics = mutableListOf<HapticFeedbackType>()
        val rich = mutableListOf<Haptic>()
        val actions = mutableListOf<String?>()
        val marks = FrameMarks { key, value -> if (key == FRAME_ACTION) actions += value }
        val selections = mutableListOf<RoomId?>()
        var fadeSpec: FiniteAnimationSpec<Float>? = null
        val overscroll = OverscrollLog()
    }

    // A desktop clickable takes focus on every press (CMP 1.12.2 isRequestFocusOnClickEnabled is always true) and the focused

    // card scrolls itself into view; on a phone a touch focuses nothing.

    internal fun Modifier.noFocus() = focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()

    internal class OverscrollLog : OverscrollFactory {
        val scrolls = mutableListOf<Offset>()
        val flings = mutableListOf<Velocity>()

        override fun equals(other: Any?) = other === this

        override fun hashCode() = System.identityHashCode(this)

        var fed = 0
            private set

        override fun createOverscrollEffect(): OverscrollEffect = object : OverscrollEffect {
            override val isInProgress = false
            override val node: DelegatableNode = object : Modifier.Node() {}

            override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
                fed++
                val left = delta - performScroll(delta)
                if (left.y != 0f) scrolls += left
                return delta
            }

            override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
                fed++
                val left = velocity - performFling(velocity)
                if (left.y != 0f) flings += left
            }
        }
    }

    internal fun ComposeUiTest.show(state: Rooms, selected: RoomId = state.first.id, width: Dp = 360.dp) {
        setContent { RoomsContent(state, selected, width) }
        settle()
    }

    @Composable
    internal fun RoomsContent(state: Rooms, selected: RoomId, width: Dp) {
        MaterialTheme {
            state.fadeSpec = MaterialTheme.motionScheme.fastEffectsSpec()
            val actions = rememberCoroutineScope()
            val runner = rememberRunner(actions)
            state.home = remember { closing(RoomsState(state.agent, state.clock, awaitedJoin = AwaitedJoin())).also { it.select(selected) } }
            LaunchedEffect(state.home) { state.home.uiState.map { it.current }.distinctUntilChanged().collect { state.selections += it } }
            val zone = LocalZone.current
            val status = remember { closing(StatusState(state.agent, state.clock, zone)) }
            val now = remember { mutableStateOf(Now) }
            val engine = object : HapticEngine {
                override val deviceClass = HapticClass.RICH

                override fun play(haptic: Haptic): Boolean {
                    state.rich += haptic
                    return false
                }

                override fun stop() = Unit
            }
            val haptics = Haptics(
                engine,
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        state.haptics += hapticFeedbackType
                    }
                },
                unthrottledClock(),
            )
            TileTime(
                now,
                LocalRunner provides runner,
                LocalMinute provides rememberMinute(now),
                LocalTileMotion provides false,
                LocalHaptics provides haptics,
                LocalFrameMarks provides state.marks,
                LocalOverscrollFactory provides state.overscroll,
            ) {
                Box(Modifier.size(width, 640.dp).testTag(SCREEN).then(if (state.pressFocus) Modifier else Modifier.noFocus())) {
                    RoomsScreen(
                        state.home,
                        CountingPlatform(),
                        onSettings = {},
                        onRoomPage = {},
                        status = status,
                        onEditCard = {},
                        onUpdate = {},
                        postLayer = if (state.tracked) {
                            RoomPosts {
                                val swipe = checkNotNull(LocalRoomSwipe.current)
                                state.swipe = swipe
                                if (state.fab) {
                                    Box(
                                        Modifier.align(Alignment.BottomCenter).padding(bottom = FabMargin + ClipFabLift)
                                            .hiddenWhileHinting(swipe).testTag(FAB).size(ClipFabSize),
                                    ) {
                                        Box(Modifier.fillMaxSize().graphicsLayer {}.background(ButtonColor, CircleShape))
                                        FabOutboxMark(sending = true, sendingProgress = 1f, waiting = false, modifier = Modifier.matchParentSize())
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    internal fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(SLIDE_SETTLE_MS)
        waitForIdle()
    }

    internal fun ComposeUiTest.drag(dy: Float, steps: Int = 40) {
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(steps) { moveBy(Offset(0f, dy / steps), delayMillis = 16) }
            up()
        }
        settle()
    }

    internal fun ComposeUiTest.scrollToEnd() {
        onRoot().performKeyInput { pressKey(Key.MoveEnd) }
        settle()
    }

    internal fun ComposeUiTest.wheelOverList(notches: Int) {
        repeat(notches) {
            onNodeWithTag(SCREEN).performMouseInput {
                moveTo(center)
                scroll(1f)
            }
            waitForIdle()
        }
    }

    internal fun ComposeUiTest.pull(state: Rooms, progress: Float) {
        runOnIdle {
            state.swipe.pressed(true)
            state.swipe.pullTo(state.swipe.commit * progress)
        }
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    internal fun ComposeUiTest.hintRect() = onNode(PlacedPill, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    internal fun assertRect(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, 1.1f)
        assertEquals(expected.top, actual.top, 1.1f)
        assertEquals(expected.right, actual.right, 1.1f)
        assertEquals(expected.bottom, actual.bottom, 1.1f)
    }

    internal class Seam(val top: Float, val bottom: Float) {
        val center: Float get() = (top + bottom) / 2f
    }

    private fun ComposeUiTest.shownPageBottom(): Float =
        onAllNodesWithTag("room_page").fetchSemanticsNodes().single { it.children.isNotEmpty() }.let { it.positionInRoot.y + it.size.height }

    internal fun ComposeUiTest.seam(state: Rooms): Seam = checkNotNull(seamInView(state)) { "no seam in view" }

    private fun ComposeUiTest.seamInView(state: Rooms): Seam? {
        val area = checkNotNull(state.swipe.area)
        val areaTop = area.positionInRoot().y
        val areaBottom = areaTop + area.size.height
        val bottom = shownPageBottom()
        val top = bottom - area.size.height
        val gap = state.swipe.seam
        return listOf(Seam(top - gap, top), Seam(bottom, bottom + gap)).singleOrNull { it.bottom > areaTop && it.top < areaBottom }
    }

    internal fun ComposeUiTest.assertInSeam(state: Rooms, pill: Rect, message: String = "") {
        val seam = seam(state)
        assertTrue(seam.bottom - seam.top > pill.height, "$message the seam ${seam.top}..${seam.bottom} holds the pill")
        val inside = pill.top >= seam.top - 1f && pill.bottom <= seam.bottom + 1f
        assertTrue(inside, "$message pill ${pill.top}..${pill.bottom} in the seam ${seam.top}..${seam.bottom}")
    }

    internal fun ComposeUiTest.assertOffThePageAbove(state: Rooms, pill: Rect, message: String) {
        val seam = seam(state)
        assertTrue(pill.top >= seam.top - 1f, "$message pill top ${pill.top} over the room above, which ends at ${seam.top}")
    }

    internal fun pillInTheSeam(progress: Float) = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        pull(state, progress)
        assertInSeam(state, hintRect(), "pull $progress:")
    }

    internal fun buttonOnlyInThePill(pull: Float) = runEagerOnMainClock {
        val state = Rooms(tracked = true, fab = true)
        show(state)
        val button = onNodeWithTag(FAB).fetchSemanticsNode().boundsInRoot
        assertTrue(buttonPixels(button, null) > 0, "the button is drawn at rest")
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        var pulling = 0
        repeat(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-pull * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            frames(1)
            if (!state.swipe.hintUp) return@repeat
            val pill = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.boundsInRoot
            val outside = buttonPixels(button, pill)
            assertEquals(0, outside, "frame $frame: the button is drawn outside the pill $pill, button at ${state.swipe.fabShown}")
            pulling++
        }
        assertTrue(pulling >= PULL_FRAMES, "frames of the pull up: $pulling")
    }

    internal fun ComposeUiTest.buttonPixels(button: Rect, pill: Rect?): Int {
        val pixels = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        var count = 0
        for (x in button.left.roundToInt() until button.right.roundToInt()) {
            for (y in button.top.roundToInt() until button.bottom.roundToInt()) {
                if (pill?.contains(Offset(x + 0.5f, y + 0.5f)) == true) continue
                if (pixels[x, y] == ButtonColor) count++
            }
        }
        return count
    }

    internal fun ComposeUiTest.assertRingWhole(state: Rooms) {
        val bounds = onNodeWithTag(FAB).fetchSemanticsNode().boundsInRoot
        val scale = bounds.width / with(density) { ClipFabSize.toPx() }
        val pixels = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val radius = with(density) { FabRingSize.toPx() } / 2f * scale
        val stroke = with(density) { FabRingStroke.toPx() } * scale
        val outside = with(density) { ClipFabSize.toPx() } / 2f * scale
        val sides = listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))
        sides.forEach { side ->
            val ring = bounds.center + side * (radius - stroke / 2f)
            val beyond = bounds.center + side * (radius + stroke * 2f)
            assertTrue(radius - stroke / 2f > outside, "the ring is drawn outside the button")
            assertNotEquals(
                pixels[beyond.x.roundToInt(), beyond.y.roundToInt()],
                pixels[ring.x.roundToInt(), ring.y.roundToInt()],
                "the ring is cut at the button's bounds at $side with the button at ${state.swipe.fabShown}",
            )
        }
    }

    internal fun pullUpOffTheCards(state: Rooms, from: Int, cancel: Boolean) = runEagerOnMainClock {
        val start = listOf(state.first, state.second, state.last)[from]
        show(state, start.id)
        runOnIdle { runBlocking { checkNotNull(state.swipe.scroll).let { it.scrollTo(it.maxValue) } } }
        settle()
        val area = checkNotNull(state.swipe.area)
        val areaTop = area.positionInRoot().y
        val areaBottom = areaTop + area.size.height
        val underCards = checkNotNull(emptyBands(state).lastOrNull { it.last == area.size.height - 1 }) { "the leaving room ends above the bottom" }.count()
        val fab = with(density) { ClipFabSize.toPx() }
        val fabCenter = areaBottom - with(density) { (FabMargin + ClipFabLift).toPx() } - fab / 2f
        val pull = if (cancel) CANCELLED_PULL else CROSSING_PULL
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        var shown = 0
        var seamCarried = 0
        var last: Rect? = null
        repeat(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-pull * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            frames(1)
            if (state.swipe.leg == 0f) return@repeat
            val hint = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.rect()
            assertTrue(hint != null, "frame $frame: a pull up shows the hint")
            val pageBottom = shownPageBottom()
            val leavingBottom = if (state.swipe.visible == start.id.bytes.hex()) pageBottom else pageBottom - state.swipe.height
            val lastCard = leavingBottom - underCards
            val arrivingTop = leavingBottom + state.swipe.seam
            val drawn = Rect(hint.left, maxOf(hint.top, areaTop), hint.right, minOf(hint.bottom, areaBottom))
            if (drawn.height <= 0f) return@repeat
            assertTrue(drawn.top >= lastCard - 1f, "frame $frame: hint ${drawn.top}..${drawn.bottom} over the leaving room's cards, down to $lastCard")
            assertTrue(drawn.bottom <= arrivingTop + 1f, "frame $frame: hint ${drawn.top}..${drawn.bottom} over the arriving room from $arrivingTop")
            if (hint.center.y < fabCenter - 1f) seamCarried++
            shown++
            last = hint
        }
        assertTrue(shown >= PULL_FRAMES, "frames with the hint: $shown")
        assertTrue(seamCarried >= GAP_FRAMES, "frames the seam carries the hint: $seamCarried")
        mainClock.autoAdvance = true
        settle()
        onAllNodes(PlacedPill, useUnmergedTree = true).assertCountEquals(0)
        if (cancel) {
            assertEquals(start.id, state.selected)
            val back = checkNotNull(last)
            assertEquals(fabCenter, back.center.y, 1.5f)
            assertEquals(fab, back.height, 1.5f)
        } else {
            assertEquals(listOf(state.first, state.second, state.last)[from + 1].id, state.selected)
        }
    }

    internal fun Rooms.visibleIndex() = swipe.order.indexOf(swipe.visible)

    internal fun Rooms.nearRest(room: RoomView) = abs(swipe.pageOffset(room.id.bytes.hex()) ?: 1f) < NEAR_REST

    internal fun ComposeUiTest.frames(count: Int) {
        repeat(count) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    internal fun ComposeUiTest.twitchyRooms(touches: Int) {
        val state = Rooms(count = 4, tracked = true, pressFocus = false)
        show(state)
        mainClock.autoAdvance = false
        val seed = twitchySeed(TWITCHY_SEED)
        val random = Random(seed)
        val swipe = state.swipe
        val landings = Landing.entries.associateWith { 0 }.toMutableMap()
        swipe.onRelease = { landings[it] = landings.getValue(it) + 1 }
        val ticks = listOf(Haptic.SWIPE_ARMED, Haptic.SWIPE_DISARMED)
        var previous = ""
        repeat(touches) { touch ->
            val ticked = state.rich.size
            val acted = state.actions.size
            var list = swipe.scroll
            var listAt = list?.value
            var listEnd = list?.maxValue
            var pullAt = swipe.progress.value
            var listMoved = false
            var down = true
            var vertical = 0f
            var pulled = 0f
            val listSteps = mutableListOf<Int>()
            val faults = mutableListOf<String>()
            val gesture = twitch(onNodeWithTag(SCREEN), random, swipe.height * TWITCHY_REACH) {
                val scroll = swipe.scroll
                val same = scroll === list && scroll != null && !down
                val clamped = same && scroll.value == scroll.maxValue && scroll.value - checkNotNull(listAt) == scroll.maxValue - checkNotNull(listEnd)
                val followed = state.actions.lastOrNull().orEmpty().split("+").any { it in LIST_FOLLOWING_ACTIONS }
                val moved = if (same && !clamped && !followed) scroll.value - checkNotNull(listAt) else 0
                val pull = if (down) pullAt else swipe.progress.value
                if (moved != 0 && swipe.leg != 0f) faults += "the list moved $moved px to ${scroll?.value} of ${scroll?.maxValue} with the pull at ${swipe.leg}"
                if (listMoved && pull != pullAt) faults += "the pull moved from $pullAt to $pull after the list"
                listMoved = listMoved || moved != 0
                vertical += abs(moved) + abs(pull - pullAt) * swipe.height
                pulled += abs(pull - pullAt) * swipe.height
                if (moved != 0) listSteps += moved
                down = false
                list = scroll
                listAt = scroll?.value
                listEnd = scroll?.maxValue
                pullAt = swipe.progress.value
            }
            val released = swipe.progress.value
            val what = "touch $touch of seed $seed, ${gesture.text}, let go at $released (the touch before: $previous)"
            assertEquals(listOf(), faults, "$what has one owner at a time")
            val sidewaysAllowed = gesture.vertical + listSteps.size + 1f
            if (gesture.sideways) {
                assertTrue(
                    vertical <= sidewaysAllowed,
                    "$what started sideways moves $vertical px vertically for ${gesture.vertical} px of the finger " +
                        "($pulled px of it the pull, list steps $listSteps), actions ${state.actions.drop(acted)}",
                )
            }
            frames(1)
            val target = swipe.progress.target
            assertTrue(target == floor(released) || target == ceil(released), "$what heads for room $target")
            val toward = sign(target - released)
            repeat(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES)) {
                frames(1)
                val past = (swipe.progress.value - target) * toward * swipe.height
                assertTrue(past <= 1f, "$what passes room $target by $past px")
                if (released == target) assertEquals(released, swipe.progress.value, "$what is pulled after the up")
            }
            if (swipe.settled) assertEquals(state.selected.bytes.hex(), swipe.visible, "$what rests on the selected room")
            previous = gesture.text
            val swipeTicks = state.rich.drop(ticked).filter { it in ticks }
            assertEquals(List(swipeTicks.size) { ticks[it % 2] }, swipeTicks, "$what ticks armed and disarmed in turn")
        }
        if (seed == TWITCHY_SEED) assertTrue(landings.values.all { it >= TWITCHY_MIN_LANDINGS }, "every release branch is played: $landings")
        mainClock.autoAdvance = true
        settle()
        assertEquals(0f, swipe.position.value)
        assertFalse(swipe.position.running)
        assertEquals(state.selected.bytes.hex(), swipe.visible)
    }

    internal data class HintSample(val offset: Int, val pill: Rect, val row: Rect, val label: Rect, val ring: Rect, val arrow: Rect)

    internal fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        yield(this@descendants)
        children.forEach { yieldAll(it.descendants()) }
    }

    internal fun SemanticsNode.rect() = Rect(positionInRoot, androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()))

    internal fun hintContentSweep() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        val samples = (0..state.swipe.commit.toInt() + 4).mapNotNull { offset ->
            runOnIdle {
                state.swipe.pressed(true)
                state.swipe.pullTo(offset.toFloat())
            }
            mainClock.advanceTimeByFrame()
            waitForIdle()
            if (offset == 0) {
                println("PILL_JITTER\t0\tabsent")
                return@mapNotNull null
            }
            val pill = onNode(PlacedPill, useUnmergedTree = true).fetchSemanticsNode()
            val nodes = pill.descendants().toList()
            fun tagged(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            val label = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == LAST_NAME } == true }
            val ring = tagged("room_pull_indicator")
            val arrow = tagged("room_pull_arrow")
            val sample = HintSample(offset, pill.rect(), tagged("room_pull_content").rect(), label.rect(), ring.rect(), arrow.rect())
            fun Rect.values() = listOf(left, top, right, bottom).joinToString("\t")
            println(
                "PILL_JITTER\t$offset\t${sample.pill.values()}\t${sample.row.values()}" +
                    "\t${sample.label.values()}\t${sample.ring.values()}\t${sample.arrow.values()}",
            )
            sample
        }
        val visible = samples.filter { it.offset >= state.swipe.commit * 0.7f && it.offset <= state.swipe.commit }
        for ((name, bounds) in listOf("label" to HintSample::label, "ring" to HintSample::ring, "arrow" to HintSample::arrow)) {
            val relative = visible.map { bounds(it).center - it.pill.center }
            for ((axis, values) in listOf("x" to relative.map { it.x }, "y" to relative.map { it.y })) {
                assertTrue(values.max() - values.min() <= 1f, "$name $axis range: ${values.max() - values.min()}")
                val moves = values.zipWithNext { a, b -> b - a }.filter { abs(it) > 0.001f }
                assertTrue(moves.map { it.sign }.distinct().size <= 1, "$name $axis reverses direction: $moves")
            }
        }
    }

    internal fun ComposeUiTest.panelWidth(): Float? = onAllNodesWithTag(ROOM_PANEL_TAG).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width

    internal fun ComposeUiTest.panelWidths(frames: Int): List<Float?> = List(frames) {
        mainClock.advanceTimeByFrame()
        panelWidth()
    }

    internal fun premultiplied(color: Color) = floatArrayOf(color.red * color.alpha, color.green * color.alpha, color.blue * color.alpha, color.alpha)

    internal fun scrimKeep(rect: Rect, under: PixelMap, now: PixelMap): Float {
        val shadowed = rect.inflate(SHADOW_REACH_PX)
        var along = 0f
        var full = 0f
        for (x in 0 until now.width step SCRIM_STRIDE) {
            for (y in 0 until now.height step SCRIM_STRIDE) {
                if (shadowed.contains(Offset(x.toFloat(), y.toFloat()))) continue
                val base = under[x, y]
                val seen = now[x, y]
                along += base.red * seen.red + base.green * seen.green + base.blue * seen.blue
                full += base.red * base.red + base.green * base.green + base.blue * base.blue
            }
        }
        return along / full
    }

    internal fun fadeOver(rect: Rect, under: PixelMap, open: PixelMap, now: PixelMap): Float {
        val keep = scrimKeep(rect, under, now)
        var along = 0f
        var full = 0f
        for (x in rect.left.roundToInt() until rect.right.roundToInt()) {
            for (y in rect.top.roundToInt() until rect.bottom.roundToInt()) {
                val base = premultiplied(under[x, y]).also { for (channel in 0 until RGB_CHANNELS) it[channel] *= keep }
                val top = premultiplied(open[x, y])
                val seen = premultiplied(now[x, y])
                for (channel in base.indices) {
                    along += (seen[channel] - base[channel]) * (top[channel] - base[channel])
                    full += (top[channel] - base[channel]) * (top[channel] - base[channel])
                }
            }
        }
        return along / full
    }

    internal fun colorGap(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) + abs(a.alpha - b.alpha)

    internal fun SemanticsNode.all(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.all() }

    internal fun ImageComposeScene.nodes() = semanticsOwners.asSequence().flatMap { it.rootSemanticsNode.all() }

    internal fun ImageComposeScene.tagged(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    internal fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    internal fun pickFromThePanelOn(frameMs: List<Long>, pick: String = SECOND_NAME): List<Pair<String?, Boolean>> {
        val state = Rooms(tracked = true)
        Dispatchers.setMain(Dispatchers.Unconfined)
        return closingAfter { pickedFromThePanel(state, frameMs, pick) }
    }

    private fun pickedFromThePanel(state: Rooms, frameMs: List<Long>, pick: String): List<Pair<String?, Boolean>> =
        ImageComposeScene(SCREEN_WIDTH_PX.toInt(), SCREEN_HEIGHT_PX.toInt(), Density(1f)) {
            RoomsContent(state, state.first.id, SCREEN_WIDTH_PX.dp)
        }.use { scene ->
            var nanos = 0L
            fun frame(ms: Long) {
                nanos += ms * NANOS_PER_MS
                Snapshot.sendApplyNotifications()
                scene.render(nanos).close()
            }
            fun settle() = repeat((SLIDE_SETTLE_MS / FRAME_MS).toInt()) { frame(FRAME_MS.toLong()) }
            settle()
            scene.tap(checkNotNull(scene.tagged("room_title")).boundsInRoot.center)
            settle()
            val panel = checkNotNull(scene.tagged(ROOM_PANEL_TAG)) { "the panel opens" }
            val row = panel.all().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == pick } == true }
            scene.tap(row.boundsInRoot.center)
            frameMs.map { ms ->
                frame(ms)
                scene.tagged("room_title")?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } to (scene.tagged(ROOM_PANEL_TAG) != null)
            }
        }

    internal fun PixelMap.largestChange(from: PixelMap, rect: Rect): Float {
        var largest = 0f
        for (y in rect.top.toInt() until rect.bottom.toInt()) {
            for (x in rect.left.toInt() until rect.right.toInt()) {
                val now = this[x, y]
                val was = from[x, y]
                largest = maxOf(largest, abs(now.red - was.red), abs(now.green - was.green), abs(now.blue - was.blue))
            }
        }
        return largest
    }

    internal fun pullIntoTheRoomAbove() = runBare {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        var shown = 0
        repeat(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(CROSSING_PULL * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            mainClock.advanceTimeByFrame()
            waitForIdle()
            if (state.swipe.leg == 0f || seamInView(state) == null) return@repeat
            val pill = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.rect() ?: return@repeat
            assertOffThePageAbove(state, pill, "frame $frame:")
            assertInSeam(state, pill, "frame $frame:")
            shown++
        }
        assertTrue(shown >= PULL_FRAMES, "frames with the pill: $shown")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    internal fun Rect.coincides(other: Rect) =
        abs(left - other.left) <= 1f && abs(top - other.top) <= 1f && abs(right - other.right) <= 1f && abs(bottom - other.bottom) <= 1f

    internal fun ComposeUiTest.drawnOutside(area: Rect, hole: Rect): Offset? {
        val pixels = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val rows = area.top.roundToInt().coerceAtLeast(0) until area.bottom.roundToInt().coerceAtMost(pixels.height)
        val columns = area.left.roundToInt().coerceAtLeast(0) until area.right.roundToInt().coerceAtMost(pixels.width)
        for (y in rows) {
            for (x in columns) {
                val inHole = x >= hole.left - 1f && x <= hole.right + 1f && y >= hole.top - 1f && y <= hole.bottom + 1f
                if (!inHole && pixels[x, y] != pixels[0, y]) return Offset(x.toFloat(), y.toFloat())
            }
        }
        return null
    }

    internal fun ComposeUiTest.edgeRowsEmpty(rows: IntRange): Boolean = drawnInRows(rows) == null

    internal fun ComposeUiTest.drawnInRows(rows: IntRange, tolerance: Float = 0f): Offset? {
        val pixels = screenPixels()
        val hint = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.rect()
        for (y in rows) {
            for (x in 0 until pixels.width) {
                val underHint = hint != null && x >= hint.left - 1f && x <= hint.right + 1f && y >= hint.top - 1f && y <= hint.bottom + 1f
                if (!underHint && pixels[x, y].differsFrom(pixels[0, y], tolerance)) return Offset(x.toFloat(), y.toFloat())
            }
        }
        return null
    }

    internal fun Color.differsFrom(other: Color, tolerance: Float) = abs(alpha - other.alpha) > tolerance ||
        abs(red * alpha - other.red * other.alpha) > tolerance ||
        abs(green * alpha - other.green * other.alpha) > tolerance ||
        abs(blue * alpha - other.blue * other.alpha) > tolerance

    internal fun ComposeUiTest.areaRows(state: Rooms): IntRange {
        val area = checkNotNull(state.swipe.area)
        val top = area.positionInRoot().y.roundToInt()
        return top until top + area.size.height
    }

    internal fun ComposeUiTest.assertSoftEdgeAtTheSeam(state: Rooms, page: RoomView, message: String, cardAtEdge: Boolean = true): Boolean =
        sharingOneShot { softEdgeAtTheSeam(state, page, message, cardAtEdge) }

    private var sharedShot: PixelMap? = null
    private var sharing = false

    private fun <T> sharingOneShot(block: () -> T): T {
        sharing = true
        sharedShot = null
        try {
            return block()
        } finally {
            sharing = false
            sharedShot = null
        }
    }

    internal fun ComposeUiTest.screenPixels(): PixelMap = if (sharing) {
        sharedShot ?: onNodeWithTag(SCREEN).captureToImage().toPixelMap().also { sharedShot = it }
    } else {
        onNodeWithTag(SCREEN).captureToImage().toPixelMap()
    }

    private fun ComposeUiTest.softEdgeAtTheSeam(state: Rooms, page: RoomView, message: String, cardAtEdge: Boolean): Boolean {
        val offset = state.swipe.pageOffset(page.id.bytes.hex()) ?: return false
        val full = with(density) { SOFT_EDGE.toPx() }
        if (softEdgeDepth(offset, full) < full) return false
        val abovePage = offset < 0f
        val seam = seam(state)
        val edge = (if (abovePage) seam.top else seam.bottom).roundToInt()
        val soft = full.roundToInt()
        val outer = if (abovePage) edge - EDGE_ROWS until edge else edge until edge + EDGE_ROWS
        val inner = if (abovePage) edge - soft until edge - soft / 2 else edge + soft / 2 + 1..edge + soft
        val area = areaRows(state)
        if (minOf(inner.first, outer.first) < area.first || maxOf(inner.last, outer.last) > area.last) return false
        val hard = drawnInRows(outer, FAINT)
        assertTrue(hard == null, "$message: the page edge is drawn hard, rows $outer, at $hard, leg ${state.swipe.leg}")
        if (cardAtEdge) assertTrue(drawnInRows(inner) != null, "$message: the cut card is hidden behind its soft edge, rows $inner, leg ${state.swipe.leg}")
        val ramp = if (abovePage) edge - soft - EDGE_ROWS until edge else edge..edge + soft + EDGE_ROWS
        val line = lineAcross(ramp.first.coerceAtLeast(area.first)..ramp.last.coerceAtMost(area.last))
        assertTrue(line == null, "$message: a line is drawn across the page inside its soft edge at row $line")
        return true
    }

    internal fun ComposeUiTest.lineAcross(rows: IntRange): Int? {
        val pixels = screenPixels()
        return (rows.first + 1 until rows.last).firstOrNull { y ->
            val dipped = (0 until pixels.width).count { x ->
                pixels[x, y].alpha < minOf(pixels[x, y - 1].alpha, pixels[x, y + 1].alpha) - DIP
            }
            dipped > pixels.width / 4
        }
    }

    internal fun ComposeUiTest.emptyBands(state: Rooms): List<IntRange> {
        val area = checkNotNull(state.swipe.area)
        val top = area.positionInRoot().y.roundToInt()
        val pixels = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val bands = mutableListOf<IntRange>()
        var start = -1
        for (y in top until top + area.size.height) {
            val background = pixels[0, y]
            val empty = (0 until pixels.width).all { pixels[it, y] == background }
            if (empty && start < 0) start = y
            if (!empty && start >= 0) bands += start - top until y - top
            if (!empty) start = -1
        }
        if (start >= 0) bands += start - top until area.size.height
        return bands
    }

    internal fun noEmptyBandBetweenTheRooms(wheel: Boolean) = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        val restInset = emptyBands(state).firstOrNull { it.first == 0 }?.count() ?: 0
        val soft = with(density) { SOFT_EDGE.toPx() }.roundToInt()
        val allowed = state.swipe.seam + restInset + 2 * soft
        var softened = 0
        mainClock.autoAdvance = false
        if (wheel) runOnIdle { state.swipe.step(-1) } else runOnIdle { state.swipe.pressed(true) }
        var moving = 0
        repeat(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                wheel -> Unit
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(CROSSING_PULL * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            frames(1)
            if (state.swipe.leg == 0f) return@repeat
            if (assertSoftEdgeAtTheSeam(state, state.first, "frame $frame")) softened++
            val widest = emptyBands(state).maxByOrNull { it.count() }
            assertTrue(widest == null || widest.count() <= allowed + 1, "frame $frame: band $widest wider than seam, soft edges and inset, $allowed px")
            moving++
        }
        assertTrue(moving >= PULL_FRAMES, "moving frames: $moving")
        assertTrue(softened >= GAP_FRAMES, "frames with the arriving page's soft edge on screen: $softened")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    internal class Traced(val runs: List<Map<String, Int>>, val moving: List<Boolean>, val positions: List<Float>) {
        fun count(name: String, frames: Iterable<Int>) = frames.sumOf { runs[it][name] ?: 0 }

        val movingFrames get() = moving.indices.filter { moving[it] }

        val firstMove get() = positions.indexOfFirst { it != 0f }
    }

    @OptIn(InternalComposeTracingApi::class)
    internal fun ComposeUiTest.traced(state: Rooms?, frames: Int, drive: (Int) -> Unit): Traced {
        val runs = List(frames) { mutableMapOf<String, Int>() }
        var frame = 0
        val moving = mutableListOf<Boolean>()
        val positions = mutableListOf<Float>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("app.fresence.")) runs[frame].merge(info.substringBefore(" (").substringAfterLast('.'), 1, Int::plus)
            }
            override fun traceEventEnd() {}
        })
        try {
            repeat(frames) {
                frame = it
                drive(it)
                mainClock.advanceTimeBy(FRAME_MS.toLong())
                moving += state?.swipe?.travelling == true
                positions += state?.swipe?.position?.value ?: 0f
            }
        } finally {
            Composer.setTracer(null)
        }
        return Traced(runs, moving, positions)
    }

    internal fun ComposeUiTest.placedPills() = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().count { it.layoutInfo.isPlaced }
}

@OptIn(ExperimentalTestApi::class)
class RoomSwipeTest : RoomSwipeScenes() {
    @Test
    fun aCommittedPullUpNeverDrawsTheClipButtonNextToThePill() = buttonOnlyInThePill(CROSSING_PULL)
}

@OptIn(ExperimentalTestApi::class)
class RoomSwipePullUpFramesTest : RoomSwipeScenes() {
    @Test
    fun thePullDownPillStartsAsACircle() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        pull(state, 0.00001f)
        val dot = hintRect()
        assertEquals(dot.height, dot.width, 1f)
        pull(state, 1f)
        val pill = hintRect()
        assertEquals(dot.height, pill.height, 1f)
        assertTrue(pill.width > pill.height)
        pull(state, 0.5f)
        assertEquals((dot.width + pill.width) / 2f, hintRect().width, 1f)
    }

    @Test
    fun thePullDownPillSitsInTheSeamBetweenTheRooms() {
        pillInTheSeam(1f)
        pillInTheSeam(0.5f)
    }

    @Test
    fun committingAPullUpKeepsThePillInTheSeamAndLeavesNoPillAtRest() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle {
            state.swipe.pressed(true)
            state.swipe.pullTo(-state.swipe.commit * 0.8f)
        }
        frames(1)
        runOnIdle { state.swipe.pullTo(-state.swipe.commit * 1.2f) }
        frames(1)
        runOnIdle { state.swipe.pressed(false) }
        mainClock.advanceTimeBy(48)
        waitForIdle()
        assertInSeam(state, hintRect(), "landing:")
        mainClock.autoAdvance = true
        settle()
        onAllNodes(PlacedPill, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theFabRingStaysWholeWhileTheFabComesBackAfterAPullUpAndAtRest() = runEagerOnMainClock {
        val state = Rooms(tracked = true, fab = true)
        show(state)
        assertRingWhole(state)
        mainClock.autoAdvance = false
        runOnIdle {
            state.swipe.pressed(true)
            state.swipe.pullTo(-state.swipe.commit * 1.2f)
        }
        frames(1)
        runOnIdle { state.swipe.pressed(false) }
        var returning = 0
        repeat(PULL_FRAMES + SETTLE_FRAMES * 2) {
            frames(1)
            if (state.swipe.fabShown in RING_CHECKED_FROM..RING_CHECKED_TO) {
                assertRingWhole(state)
                returning++
            }
        }
        assertTrue(returning > 0, "frames with the button coming back: $returning")
        mainClock.autoAdvance = true
        settle()
        assertEquals(1f, state.swipe.fabShown, 0f)
        assertRingWhole(state)
    }

    @Test
    fun thePullHintDrawsTheCameraAtTheSizeTheClipButtonDoes() = runEagerOnMainClock {
        val state = Rooms(tracked = true, fab = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle {
            state.swipe.pressed(true)
            state.swipe.pullTo(-state.swipe.commit * 1.2f)
        }
        frames(PULL_FRAMES)
        val glyph = onAllNodesWithTag(HINT_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue(glyph != null, "the pull hint draws the camera")
        assertEquals(with(density) { ClipFabGlyph.toPx() }, glyph.size.width.toFloat(), 1f)
    }

    @Test
    fun aCancelledPullUpNeverDrawsTheClipButtonNextToThePill() = buttonOnlyInThePill(CANCELLED_PULL)

    @Test
    fun aPullUpIntoATallRoomKeepsTheFabPillOffTheCardsOfBothRooms() = pullUpOffTheCards(state = Rooms(tracked = true), from = 0, cancel = false)

    @Test
    fun aPullUpIntoAShortRoomKeepsTheFabPillOffTheCardsOfBothRooms() = pullUpOffTheCards(state = Rooms(tracked = true), from = 1, cancel = false)

    @Test
    fun aCancelledPullUpKeepsTheFabPillOffTheCardsAndRollsItBackIntoTheFab() = pullUpOffTheCards(state = Rooms(tracked = true), from = 0, cancel = true)

    @Test
    fun theHeaderNamesTheVisibleRoomWhileTheModelStaysOnTheSelectedOne() = runBare {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        mainClock.autoAdvance = false
        pull(state, 1.2f)
        frames(2)
        assertTrue(showsText(FIRST_NAME), "the header names the room past half way")
        assertTrue(!showsText(SECOND_NAME), "the room being left is out of the header")
    }

    @Test
    fun leavingTheShownRoomMovesToAnotherRoomAtOnce() = runBare {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        runOnIdle { runBlocking { state.agent.leave(state.second.id) } }
        mainClock.autoAdvance = false
        frames(2)
        assertTrue(showsText(FIRST_NAME), "the header names the room the window moved to")
        assertTrue(!showsText(SECOND_NAME), "the left room is gone from the header")
    }
}

@OptIn(ExperimentalTestApi::class)
class RoomSwipeSwitchTest : RoomSwipeScenes() {
    @Test
    fun aFlickDownOpensTheRoomAboveAndNeverTheRoomBelowAtAnyLength() {
        val wrong = mutableListOf<String>()
        for (tenths in FLICK_LENGTHS) {
            runBare {
                val state = Rooms(count = 4, tracked = true, pressFocus = false)
                show(state)
                onNodeWithTag(SCREEN).performTouchInput {
                    down(center)
                    repeat(6) { moveBy(Offset(0f, state.swipe.height * tenths / 10f / 6), delayMillis = 6) }
                    up()
                }
                settle()
                if (state.selected != state.last.id) wrong += "$tenths/10 selected ${state.selected}, wanted ${state.last.id}"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun aSwipeOnAPageStillSettlingFromACancelledPullScrollsTheListOnceThePageIsHome() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        scrollToEnd()
        val scroll = checkNotNull(state.swipe.scroll)
        val end = scroll.value
        mainClock.autoAdvance = false
        val travel = state.swipe.height * CANCELLED_PULL
        onNodeWithTag(SCREEN).performTouchInput { down(center) }
        repeat(12) {
            onNodeWithTag(SCREEN).performTouchInput { moveBy(Offset(0f, -travel / 12), delayMillis = 48) }
            frames(1)
        }
        onNodeWithTag(SCREEN).performTouchInput { up() }
        var frames = 0
        while (state.swipe.position.value >= 0.03f && frames < SETTLE_FRAMES) {
            frames(1)
            frames++
        }
        assertTrue(state.swipe.position.running, "still settling home at ${state.swipe.position.value}")
        val back = state.swipe.height * 0.4f
        onNodeWithTag(SCREEN).performTouchInput { down(center) }
        repeat(8) {
            onNodeWithTag(SCREEN).performTouchInput { moveBy(Offset(0f, back / 8), delayMillis = 16) }
            frames(1)
        }
        assertEquals(0f, state.swipe.position.value, "the page stops at its own room, not past it into the one above")
        assertTrue(scroll.value < end - back / 2, "the rest of the swipe scrolls the list: $end then ${scroll.value}")
        onNodeWithTag(SCREEN).performTouchInput { up() }
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
        assertEquals(listOf<RoomId?>(state.first.id), state.selections)
    }

    @Test
    fun aPullReleasedAtSpeedMovesThePageInTheFirstFrameAfterTheUp() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        scrollToEnd()
        mainClock.autoAdvance = false
        val travel = state.swipe.height * 0.6f
        onNodeWithTag(SCREEN).performTouchInput { down(center) }
        repeat(6) {
            onNodeWithTag(SCREEN).performTouchInput { moveBy(Offset(0f, -travel / 6), delayMillis = 8) }
            frames(1)
        }
        val drawn = state.swipe.position.value
        onNodeWithTag(SCREEN).performTouchInput { up() }
        frames(1)
        val first = state.swipe.position.value
        frames(1)
        val second = state.swipe.position.value
        assertTrue(drawn > 0f, "the pull was followed: $drawn")
        assertTrue(first > drawn, "the first frame after the up moves the page: $drawn then $first")
        assertTrue(second > first, "the next frame goes on: $first then $second")
    }

    @Test
    fun aRoomSwitchFlickLeavesNothingToTheRoomsOverscroll() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        val travel = state.swipe.height * 0.6f
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, travel / 6), delayMillis = 8) }
            up()
        }
        settle()
        assertEquals(state.last.id, state.selected)
        scrollToEnd()
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, -travel / 6), delayMillis = 8) }
            up()
        }
        settle()
        assertEquals(state.first.id, state.selected)
        assertEquals(listOf(), state.overscroll.scrolls, "drag left to the overscroll of the room under the pull")
        assertEquals(listOf(), state.overscroll.flings, "fling left to the overscroll of the room under the pull")
    }

    @Test
    fun aRoomColumnWithNeighboursAllocatesNoOverscrollEffectForTheSwitch() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag(SCREEN).performTouchInput {
            down(Offset(centerX, height * 0.22f))
            repeat(20) { moveBy(Offset(0f, height * 0.63f / 20), delayMillis = 15) }
            up()
        }
        settle()
        assertEquals(state.last.id, state.selected)
        assertEquals(0, state.overscroll.fed, "the pull at the top belongs to the room switch, no overscroll effect under the finger gets a drag or a fling")
    }

    @Test
    fun aLoneRoomKeepsTheOverscrollEffectOfItsList() = runBare {
        val state = Rooms(count = 1, tracked = true)
        show(state)
        onNodeWithTag(SCREEN).performTouchInput {
            down(Offset(centerX, height * 0.22f))
            repeat(20) { moveBy(Offset(0f, height * 0.63f / 20), delayMillis = 15) }
            up()
        }
        settle()
        assertTrue(state.overscroll.fed > 0, "a room with no neighbour has nowhere to hand the pull, its list stretches")
    }

    @Test
    fun aCaughtRoomSwitchLeavesNothingToTheRoomsOverscroll() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag(SCREEN).performTouchInput {
            down(Offset(centerX, height * 0.2f))
            repeat(6) { moveBy(Offset(0f, height * 0.65f / 6), delayMillis = 8) }
            up()
        }
        mainClock.advanceTimeBy(150)
        onNodeWithTag(SCREEN).performTouchInput {
            down(Offset(centerX, height * 0.7f))
            repeat(22) { moveBy(Offset(0f, -height * 0.4f / 22), delayMillis = 16) }
            up()
        }
        settle()
        assertEquals(listOf(), state.overscroll.scrolls, "drag left to the overscroll of the room under the pull")
        assertEquals(listOf(), state.overscroll.flings, "fling left to the overscroll of the room under the pull")
    }

    @Test
    fun aPullDownFlickedBackUpReturnsAndNeverOpensTheRoomBelow() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        val room = state.swipe.height.toFloat()
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, room * 0.45f / 20), delayMillis = 16) }
            repeat(3) { moveBy(Offset(0f, -room * 0.15f / 3), delayMillis = 8) }
        }
        assertEquals(-0.3f, state.swipe.position.value, 0.05f, "the rooms followed the pull and its flick back")
        onNodeWithTag(SCREEN).performTouchInput { up() }
        settle()
        assertEquals(listOf<RoomId?>(state.first.id), state.selections)
    }

    @Test
    fun aSecondFingerTappingACardWhileThePullIsDraggedOpensNothing() = runBare {
        val state = Rooms(count = 4, tracked = true, pressFocus = false)
        show(state)
        val room = state.swipe.height.toFloat()
        onNodeWithTag(SCREEN).performTouchInput {
            down(0, Offset(centerX, room * 0.15f))
            repeat(10) { moveBy(0, Offset(0f, room * 0.3f / 10), delayMillis = 16) }
            down(1, Offset(centerX, room * 0.6f))
            moveBy(0, Offset(0f, 1f), delayMillis = 48)
            up(1)
            moveBy(0, Offset(0f, 1f), delayMillis = 16)
            up(0)
        }
        settle()
        assertEquals(listOf(), state.actions.filter { it != null && FrameAction.CARD_TOGGLE.code in it }, "a card toggled")
    }

    @Test
    fun aDownFlickPastHalfWayThatCatchesAShortPullSettlingBackOpensTheRoomAbove() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        val room = state.swipe.height.toFloat()
        mainClock.autoAdvance = false
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(15) { moveBy(Offset(0f, room * 0.15f / 15), delayMillis = 16) }
            up()
        }
        frames(2)
        assertTrue(state.swipe.position.running && state.swipe.position.value < -0.1f, "settling back: ${state.swipe.position.value}")
        onNodeWithTag(SCREEN).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, room * 0.5f / 6), delayMillis = 8) }
            up()
        }
        mainClock.autoAdvance = true
        settle()
        assertEquals(listOf<RoomId?>(state.first.id, state.last.id), state.selections)
    }

    @Test
    fun twitchyTouchesLandOnARoomBesideWhereTheyLetGoAndNeverPassIt() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        runBare(testTimeout = twitchyTimeout(touches)) { twitchyRooms(touches) }
    }

    @Test
    fun aDragThatScrollsTheListToItsEndKeepsTheRoomAndTheNextDragSwitches() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        val scroll = checkNotNull(state.swipe.scroll)
        assertTrue(scroll.maxValue > 0, "the first room scrolls")
        drag(-PAST_THE_END)
        assertEquals(scroll.maxValue, scroll.value, "the drag scrolled the list to its end")
        assertEquals(state.first.id, state.selected, "the rest of that drag does not pull the room")
        assertEquals(0f, state.swipe.position.value)
        drag(-PAST_THE_END)
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aTouchOnASwitchThatHasAlmostLandedFinishesItAndLetsTheFingerScrollTheNewRoomFromWhereThePageIs() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.step(1) }
        var frames = 0
        while (1f - state.swipe.position.value >= 0.095f && frames < SETTLE_FRAMES) {
            frames(1)
            frames++
        }
        assertTrue(state.swipe.position.running, "still settling at ${state.swipe.position.value}")
        val drawn = state.swipe.progress.value
        val pageAt = state.swipe.pageOffset(state.second.id.bytes.hex())
        runOnIdle { state.swipe.pressed(true) }
        assertEquals(state.second.id, state.selected, "the touch lands the switch")
        assertEquals(drawn, state.swipe.progress.value, 0.001f, "the touch holds the page where it was drawn")
        frames(1)
        assertEquals(drawn, state.swipe.progress.value, 0.001f, "and the frame after it")
        assertEquals(pageAt ?: 0f, state.swipe.pageOffset(state.second.id.bytes.hex()) ?: 0f, 0.001f, "the new room's page stays put")
        runOnIdle { state.swipe.pullTo(state.swipe.offset - 4f) }
        frames(1)
        assertTrue(state.swipe.progress.value > drawn, "the finger moves it on from there: $drawn then ${state.swipe.progress.value}")
        runOnIdle { state.swipe.pressed(false) }
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
        assertEquals(listOf<RoomId?>(state.first.id, state.second.id), state.selections)
    }

    @Test
    fun aMovingPageSoftensItsSeamEdgeAndALandedPageDrawsItHard() {
        val depths = listOf(-0.5f, -0.1f, -0.05f, -0.01f, 0f).map { softEdgeDepth(it, 32f) }
        assertEquals(32f, depths.first(), "a page half away has the full soft edge")
        assertEquals(32f, depths[1])
        assertEquals(0f, depths.last(), "a landed page has none")
        assertEquals(depths.sortedDescending(), depths, "the edge shrinks as the page lands, no step: $depths")
        assertEquals(softEdgeDepth(0.05f, 32f), softEdgeDepth(-0.05f, 32f))
    }

    @Test
    fun aSelectionFromOutsideMidMoveRetargetsFromWhereTheRoomsAre() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.step(1) }
        frames(5)
        val before = state.swipe.position.value
        runOnIdle { state.selected = state.last.id }
        frames(1)
        assertTrue(abs(state.swipe.position.value - before) < 0.2f, "no jump: $before -> ${state.swipe.position.value}")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.last.id, state.selected)
        assertEquals(0, state.swipe.position.value.toInt())
        assertEquals(listOf<RoomId?>(state.first.id, state.last.id), state.selections)
    }

    @Test
    fun aRoomThatArrivesKeepsTheTitleAndTheOwnNameStillWhileTheRestDissolves() = runBare {
        val state = Rooms(count = 1, tracked = true)
        show(state)
        val me = state.model.cards.getValue(state.first.id).getValue(Sample.me).card.name
        fun region(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val own = onNodeWithText(me).fetchSemanticsNode().boundsInRoot
        val title = region("room_title")
        fun shot() = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val rest = shot()
        mainClock.autoAdvance = false
        runOnIdle { runBlocking { state.selected = state.agent.createRoom(FIRST_NAME) } }
        var moving = 0
        repeat(ARRIVAL_FRAMES) { frame ->
            frames(1)
            if (state.swipe.travelling) moving++
            val now = shot()
            for (still in listOf(own, title)) {
                assertEquals(0, changedPixels(rest, now, still), "frame $frame: $still changed at ${state.swipe.position.value}")
            }
        }
        assertTrue(moving > 5, "the rooms cross in $moving frames")
        assertEquals(state.selected.bytes.hex(), state.swipe.visible)
    }

    private fun changedPixels(before: PixelMap, after: PixelMap, area: Rect): Int {
        var count = 0
        for (x in area.left.roundToInt() until area.right.roundToInt()) {
            for (y in area.top.roundToInt() until area.bottom.roundToInt()) {
                val was = before[x, y]
                val now = after[x, y]
                if (maxOf(abs(was.red - now.red), abs(was.green - now.green), abs(was.blue - now.blue), abs(was.alpha - now.alpha)) > BLEND_ROUNDING) count++
            }
        }
        return count
    }

    @Test
    fun aPullAcrossHalfWayAndItsSettleComposeNoCards() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        fun pullTo(leg: Float) = runOnIdle { state.swipe.pullTo(-leg * state.swipe.height) }
        val heavy = setOf("RoomCards", "PersonCard")
        val before = composedFrames(PULL_FRAMES) { frame -> pullTo(0.45f * (frame + 1) / PULL_FRAMES) }
        before.assertCalm(heavy + "PullHint", perFrame = PULL_PER_FRAME)
        val across = composedFrames(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                frame < PULL_FRAMES -> pullTo(0.45f + 0.25f * (frame + 1) / PULL_FRAMES)
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
        }
        across.assertCalm(heavy, perFrame = CROSSING_PER_FRAME)
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun noRoomPageIsComposedWhileTheRoomsMoveSoTheCrossingFrameBuildsNothing() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        val after = mutableListOf<Pair<String?, Boolean>>()
        val runs = composedFrames(PULL_FRAMES + SETTLE_FRAMES + SETTLE_FRAMES) { frame ->
            if (frame > 0) after += state.swipe.visible to state.swipe.travelling
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-CROSSING_PULL * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
        }
        val crossings = (1 until after.size).filter { after[it].first != after[it - 1].first }
        assertEquals(1, crossings.size, "one crossing: ${after.map { it.first }}")
        val moving = after.indices.filter { after[it].second }
        assertTrue(crossings.single() in moving)
        assertTrue(after.last().second.not(), "the rooms rest within the frames")
        for (name in listOf("Page")) {
            val built = runs.framesComposing(name, afterFrame = -1).filter { it in moving }
            assertTrue(built.isEmpty(), "$name composed in moving frames $built, the crossing is frame ${crossings.single()}")
        }
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aPillShownOrDroppedRecomposesOnlyThePillsNotTheRoomsUnderThem() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        val second = PULL_FRAMES + 2 * SETTLE_FRAMES
        val runs = composedFrames(second + PULL_FRAMES + 2 * SETTLE_FRAMES) { frame ->
            val pull = if (frame < second) frame else frame - second
            val to = if (frame < second) CROSSING_PULL else 0.45f
            when {
                pull == 0 -> runOnIdle { state.swipe.pressed(true) }
                pull < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-to * (pull + 1) / PULL_FRAMES * state.swipe.height) }
                pull == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            if (pull == 0) runOnIdle { state.swipe.pullTo(-to / PULL_FRAMES * state.swipe.height) }
        }
        assertEquals(state.second.id, state.selected)
        assertEquals(second, runs.framesComposing("PullHint", afterFrame = second - 1).firstOrNull(), "the pill composes in the first pull frame")
        val restarts = runs.framesComposing("RoomSwipe", afterFrame = -1)
        assertTrue(restarts.isEmpty(), "RoomSwipe recomposed in frames $restarts")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
        assertEquals(0f, state.swipe.position.value)
    }

    @Test
    fun aPullFromARestedRoomComposesNoPill() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        fun pullFromRest(to: Float): List<Int> {
            mainClock.advanceTimeBy(PILL_PRIMED_MS)
            waitForIdle()
            mainClock.autoAdvance = false
            runOnIdle { state.swipe.pressed(true) }
            val armed = mutableListOf<Int>()
            val runs = composedFrames(PULL_FRAMES) { frame ->
                runOnIdle { state.swipe.pullTo(-to * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                if (state.swipe.hintArmed) armed += frame
            }
            val placed = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(1, placed.size, "one pill shows while pulling")
            runOnIdle { state.swipe.pressed(false) }
            mainClock.autoAdvance = true
            settle()
            return runs.framesComposing("PullHint", afterFrame = -1).filter { it < (armed.firstOrNull() ?: PULL_FRAMES) }
        }
        val up = pullFromRest(CROSSING_PULL)
        assertEquals(state.second.id, state.selected)
        val down = pullFromRest(-CROSSING_PULL)
        assertEquals(state.first.id, state.selected)
        assertEquals(emptyList<Int>(), up, "the pill composed during the pull up before it armed")
        assertEquals(emptyList<Int>(), down, "the pill composed during the pull down before it armed")
    }

    @Test
    fun aCompletedSwitchRecomposesNeitherRoomSwipeNorRoomPagerAtTheCrossingOrAtRest() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        val visible = mutableListOf<String?>()
        val runs = composedFrames(PULL_FRAMES + SETTLE_FRAMES + SETTLE_FRAMES) { frame ->
            visible += state.swipe.visible
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-CROSSING_PULL * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
        }
        val crossing = visible.indexOfFirst { it != visible.first() }
        val rest = state.selections.size
        val names = listOf("RoomSwipe", "SwitchableRooms", "RoomHeader", "RoomPager", "WindowPages", "SwitchedRoomPage", "RoomScroll", "RoomTitleDrum")
        val seen = names.associateWith { runs.framesComposing(it, afterFrame = -1) }
        assertTrue(crossing > 0, "the rooms cross: $visible")
        assertTrue(listOf("RoomSwipe", "RoomPager", "WindowPages").all { seen.getValue(it).isEmpty() }, "crossing $crossing, selections $rest: $seen")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun theTitleSlidesWithTheRoomsAndFadesBeforeTheCrossing() = runBare {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        fun titleTop() = onNodeWithTag("room_title").fetchSemanticsNode().boundsInRoot.top
        val rest = titleTop()
        mainClock.autoAdvance = false
        pull(state, 0.6f)
        frames(1)
        val leg = -state.swipe.position.value
        val rise = with(density) { 28.dp.toPx() }
        assertEquals(rest + leg * rise, titleTop(), 1.5f, "the title moves down with the rooms by ${leg * rise}")
        assertTrue(showsText(SECOND_NAME))
        assertTrue(!showsText(FIRST_NAME), "the arriving title stays out of semantics until it is the visible room")
    }

    @Test
    fun aRoomPickedFarAwayIsTheVisibleRoomInTheFirstFrame() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        mainClock.autoAdvance = false
        state.selected = state.far.id
        mainClock.advanceTimeByFrame()
        assertTrue(showsText(FAR_NAME), "the header names the picked room in the first frame")
    }

    @Test
    fun aSwitchWithTheScaleAtZeroShowsTheNextRoomAtOnce() = runBare(effectContext = NoMotion) {
        val state = Rooms(tracked = true)
        show(state)
        scrollToEnd()
        drag(-PAST_THE_END)
        assertEquals(state.second.id, state.selected)
        assertTrue(showsText(SECOND_NAME))
        assertEquals(0f, state.swipe.position.value, 0f)
    }

    @Test
    fun gapPillContentStaysAtItsCenterDuringEveryPixelOfPull() = hintContentSweep()

    @Test
    fun pullingUpPastTheEndOpensTheNextRoom() = runBare {
        val state = Rooms()
        show(state)
        scrollToEnd()
        drag(-PAST_THE_END)
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aRoomChangeIsMarkedAsARoomSwitchAndClearedAfterItSettles() = runBare {
        val state = Rooms()
        show(state)
        assertTrue(state.actions.none { it != null })
        scrollToEnd()
        drag(-PAST_THE_END)
        assertEquals(state.second.id, state.selected)
        assertTrue(state.actions.any { "room_switch" in it.orEmpty() }, "marked: ${state.actions}")
        assertEquals(null, state.actions.last())
    }

    @Test
    fun aDragInTheMiddleOfALongRoomOnlyScrolls() = runBare {
        val state = Rooms()
        show(state)
        drag(-MID_SCROLL)
        assertEquals(state.first.id, state.selected)
        drag(MID_SCROLL / 2)
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aFlingThatReachesTheEndDoesNotSwitch() = runBare {
        val state = Rooms()
        show(state)
        onNodeWithTag(SCREEN).performTouchInput { swipeUp(startY = bottom - 100f, endY = bottom - 300f, durationMillis = 40) }
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun neighbourTitlesStayHiddenWithoutAMouse() = runBare {
        val state = Rooms()
        show(state)
        onAllNodesWithText(SECOND_NAME).assertCountEquals(0)
        onAllNodesWithText(LAST_NAME).assertCountEquals(0)
    }

    @Test
    fun theHeaderNamesTheRoomWithoutItsOnlineCount() = runBare {
        val state = Rooms()
        show(state)
        onNodeWithText(FIRST_NAME).assertExists()
        onAllNodesWithText(" online", substring = true).assertCountEquals(0)
    }

    @Test
    fun pickingARoomInThePanelOpensThatRoom() = runBare {
        val state = Rooms()
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        onNodeWithText(SECOND_NAME).performClick()
        settle()
        assertEquals(state.second.id, state.selected)
        onNodeWithTag("room_title").performClick()
        settle()
        onNodeWithText(FIRST_NAME).performClick()
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun theRoomPanelOnAWideWindowDoesNotSpanTheWholeHeader() = runBare {
        val state = Rooms(tracked = true)
        show(state, width = WIDE_WINDOW)
        onNodeWithTag("room_title").performClick()
        settle()
        val width = checkNotNull(panelWidth())
        val cap = with(density) { RoomPanelWidth.toPx() }
        assertTrue(width <= cap + 0.5f, "the panel is $width px wide on a ${WIDE_WINDOW.value} dp window, the cap is $cap")
    }

    @Test
    fun theRoomPanelGrowsFromTheTitleOverFramesAndLeavesAsAPickedRoomSlidesIn() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        val full = checkNotNull(panelWidth())
        onNodeWithText(SECOND_NAME).performClick()
        settle()
        assertEquals(null, panelWidth())

        mainClock.autoAdvance = false
        onNodeWithTag("room_title").performClick()
        val opening = panelWidths(SETTLE_FRAMES).filterNotNull()
        val growing = opening.takeWhile { it < full - 0.5f }
        assertTrue(growing.size >= PANEL_MIN_FRAMES, "the panel reaches its size in ${growing.size} frames: $opening")
        assertTrue(growing.first() >= full * 0.75f, "the panel starts near its size, scaled from the title: ${growing.first()} of $full")
        assertTrue(opening.zipWithNext().all { (a, b) -> b >= a }, "the panel only grows while it opens: $opening")
        assertEquals(full, opening.last(), 0.5f)

        onAllNodesWithText(FIRST_NAME).onLast().performClick()
        var moved = false
        val closing = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            panelWidth().also { if (it != null && state.swipe.position.value != 0f) moved = true }
        }
        val leaving = closing.takeWhile { it != null }.filterNotNull()
        assertTrue(leaving.size >= PANEL_LEAVE_FRAMES, "the panel stays over ${leaving.size} frames after the pick: $closing")
        assertTrue(leaving.all { abs(it - full) <= 0.5f }, "the panel keeps its size while it closes: $leaving")
        assertTrue(moved, "the picked room starts to slide while the panel leaves")
        assertEquals(null, closing.last())
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aRoomPanelDismissedWhileOpeningLeavesAtTheSizeItReached() = runBare {
        val state = Rooms()
        show(state)
        mainClock.autoAdvance = false
        onNodeWithTag("room_title").performClick()
        val opening = panelWidths(PANEL_MIN_FRAMES).filterNotNull()
        val reached = opening.last()
        onNodeWithTag(SCREEN).performTouchInput { click(Offset(center.x, bottom - 4f)) }
        val closing = panelWidths(SETTLE_FRAMES)
        val leaving = closing.takeWhile { it != null }.filterNotNull()
        assertTrue(
            leaving.isNotEmpty() && leaving.first() >= reached - 0.5f,
            "the dismiss leaves the panel at $reached, not at its full size or zero: $leaving",
        )
        assertTrue(leaving.all { abs(it - leaving.first()) <= 0.5f }, "the panel keeps its size after the dismiss: $leaving")
        assertEquals(null, closing.last())
    }

    @Test
    fun theSettingsGearStaysOneAndInPlaceWhileTheRoomPanelOpensAndCloses() = runBare {
        show(Rooms(tracked = true))
        val gear = hasContentDescription("Settings")
        val rest = onNode(gear).fetchSemanticsNode().boundsInRoot
        onNodeWithTag("room_title").performClick()
        mainClock.autoAdvance = false
        val seen = mutableListOf<Pair<Int, Rect>>()
        repeat(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val nodes = onAllNodes(gear).fetchSemanticsNodes()
            seen += nodes.size to (nodes.firstOrNull()?.boundsInRoot ?: rest)
        }
        mainClock.autoAdvance = true
        settle()
        onNodeWithTag("room_title").performClick()
        assertTrue(seen.all { it.first == 1 && it.second == rest }, "one gear, never moved, while the panel opens: $seen of $rest")
        assertEquals(rest, onNode(gear).fetchSemanticsNode().boundsInRoot, "the gear stays on top of the open panel")
    }
}

@OptIn(ExperimentalTestApi::class)
class RoomSwipePanelTest : RoomSwipeScenes() {
    @Test
    fun theRoomTitleShowsOnceAndInPlaceWhileTheRoomPanelOpensAndCloses() = runBare {
        show(Rooms(tracked = true))
        val rest = onNodeWithTag("room_title").fetchSemanticsNode()
        val name = checkNotNull(rest.config.getOrNull(SemanticsProperties.Text)).joinToString { it.text }
        val title = hasText(name)
        mainClock.autoAdvance = false
        onNodeWithTag("room_title").performClick()
        val seen = mutableListOf<Pair<Int, Rect?>>()
        fun look() {
            val nodes = onAllNodes(title).fetchSemanticsNodes()
            seen += nodes.size to nodes.firstOrNull()?.boundsInRoot
        }
        repeat(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            look()
        }
        onNodeWithTag("room_title").performClick()
        repeat(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            look()
        }
        assertEquals(0, onAllNodesWithTag(ROOM_PANEL_TAG).fetchSemanticsNodes().size, "the title closed the panel")
        assertTrue(seen.all { it.first == 1 && it.second == rest.boundsInRoot }, "one title, never moved: $seen of ${rest.boundsInRoot}")
    }

    @Test
    fun theSettingsGearDoesNotBlinkWhenTheRoomPanelOpensOrCloses() = runEagerOnMainClock {
        show(Rooms(tracked = true))
        val rect = onNode(hasContentDescription("Settings")).fetchSemanticsNode().boundsInRoot
        val xs = rect.left.roundToInt() until rect.right.roundToInt()
        val ys = rect.top.roundToInt() until rect.bottom.roundToInt()
        val rest = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val background = rest[xs.first, ys.first]
        val widest = xs.maxOf { x -> ys.maxOf { y -> colorGap(rest[x, y], background) } }
        val ink = xs.flatMap { x -> ys.map { y -> x to y } }.filter { (x, y) -> colorGap(rest[x, y], background) >= widest * INK_CORE }
        assertTrue(ink.size >= INK_PIXELS_MIN, "the gear at rest has ${ink.size} core pixels in $rect")

        fun drawn(shot: PixelMap) = ink.count { (x, y) -> colorGap(shot[x, y], shot[xs.first, ys.first]) >= INK_VISIBLE }.toFloat() / ink.size

        mainClock.autoAdvance = false
        onNodeWithTag("room_title").performClick()
        val opening = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            drawn(onNodeWithTag(SCREEN).captureToImage().toPixelMap())
        }
        assertTrue(onAllNodesWithTag(ROOM_PANEL_TAG).fetchSemanticsNodes().isNotEmpty(), "the panel is open")
        onNodeWithTag(SCREEN).performTouchInput { click(Offset(center.x, bottom - 4f)) }
        val closing = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            drawn(onNodeWithTag(SCREEN).captureToImage().toPixelMap())
        }
        assertEquals(0, onAllNodesWithTag(ROOM_PANEL_TAG).fetchSemanticsNodes().size, "the panel is gone")
        assertTrue(
            opening.all { it >= INK_DRAWN } && closing.all { it >= INK_DRAWN },
            "the gear is drawn in every frame, opening $opening, closing $closing",
        )
    }

    @Test
    fun aClosingRoomPanelKeepsItsSizeAndFadesOnTheFastEffectsSpec() = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        val rect = onNodeWithTag(ROOM_PANEL_TAG).fetchSemanticsNode().boundsInRoot
        val open = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        mainClock.autoAdvance = false
        onNodeWithTag(SCREEN).performTouchInput { click(Offset(center.x, bottom - 4f)) }
        val widths = mutableListOf<Float>()
        val shots = mutableListOf<PixelMap>()
        repeat(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val width = panelWidth() ?: return@repeat
            widths += width
            shots += onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        }
        assertEquals(null, panelWidth(), "the panel leaves")
        val under = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val fades = shots.map { fadeOver(rect, under, open, it) }
        assertTrue(widths.all { abs(it - rect.width) <= 0.5f }, "the panel keeps its size while it closes: $widths of ${rect.width}")
        val spec = TargetBasedAnimation(checkNotNull(state.fadeSpec), Float.VectorConverter, 1f, 0f)
        val curve = List(fades.size) { spec.getValueFromNanos(it * FRAME_MS * NANOS_PER_MS) }
        val fits = (0..FADE_LAG_FRAMES).any { lag -> fades.indices.all { abs(fades[it] - (curve.getOrNull(it - lag) ?: 1f)) <= FADE_SLACK } }
        assertTrue(fits, "the panel fades on the fast effects spec: $fades, the spec $curve")
    }

    @Test
    fun aRoomPickedFromThePanelCrossesWithThePanelGone() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        mainClock.autoAdvance = false
        onNode(hasText(SECOND_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).performClick()
        val frames = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val title = onNodeWithTag("room_title").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            title to (panelWidth() != null)
        }
        val crossing = frames.indexOfFirst { it.first == SECOND_NAME }
        assertTrue(crossing > 0, "the picked room crosses: $frames")
        assertFalse(frames[crossing].second, "the panel draws at the crossing frame $crossing: $frames")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aRoomPickedFromThePanelHasThePanelGoneAtAQuarterOfTheMove() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        mainClock.autoAdvance = false
        onNode(hasText(SECOND_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).performClick()
        val frames = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            abs(state.swipe.position.value) to (panelWidth() != null)
        }
        val late = frames.filter { (travel, drawn) -> travel >= PANEL_GONE_TRAVEL && travel < 1f && drawn }
        assertTrue(frames.any { it.first >= PANEL_GONE_TRAVEL }, "the pick moves: $frames")
        assertTrue(late.isEmpty(), "the panel draws past a quarter of the move: $frames")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun onSlowFramesAPickedRoomCrossesWithThePanelGone() {
        val clocks = mapOf(
            "40 ms frames" to List(SLOW_PICK_FRAMES) { SLOW_FRAME_MS },
            "a stall after the tap" to listOf(FRAME_MS.toLong(), STALL_FRAME_MS) + List(SLOW_PICK_FRAMES) { MISSED_FRAME_MS },
        ).mapValues { it.value to SECOND_NAME } + mapOf("room-pick's Pixel frames, the room before through the wrap" to (PIXEL_PICK_FRAMES_MS to LAST_NAME))
        for ((clock, run) in clocks) {
            val (frameMs, pick) = run
            val frames = pickFromThePanelOn(frameMs, pick)
            val crossing = frames.indexOfFirst { it.first == pick }
            assertTrue(crossing > 0, "$clock: the picked room crosses: $frames")
            val drawn = frames.withIndex().filter { (at, frame) -> at >= crossing && frame.second }.map { it.index }
            assertEquals(emptyList(), drawn, "$clock: the panel draws in crossing frames from $crossing: $frames")
        }
    }

    @Test
    fun aRoomRowOfThePanelDrawsNoPress() = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        mainClock.autoAdvance = false
        val row = onNode(hasText(LAST_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG)))
        val rect = row.fetchSemanticsNode().boundsInRoot
        val rest = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        row.performTouchInput { down(center) }
        mainClock.advanceTimeBy(PRESS_HELD_MS)
        val pressed = onNodeWithTag(SCREEN).captureToImage().toPixelMap().largestChange(rest, rect)
        assertTrue(pressed <= PRESS_SLACK, "a held press draws on the row: $pressed")
        row.performTouchInput { cancel() }
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aRoomRowOfThePanelShowsItsFocus() = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").requestFocus().performKeyInput { pressKey(Key.Enter) }
        settle()
        val row = onNode(hasText(LAST_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG)))
        val rect = row.fetchSemanticsNode().boundsInRoot
        val rest = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        row.requestFocus().assertIsFocused()
        settle()
        val focused = onNodeWithTag(SCREEN).captureToImage().toPixelMap().largestChange(rest, rect)
        assertTrue(focused > PRESS_SLACK, "the focused row shows its focus: $focused")
    }

    @Test
    fun theRoomPanelOpensInTheAppsWindowAndAPullBesideItOnlyClosesIt() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        assertTrue(panelWidth() != null, "the panel opens")
        assertEquals(1, onAllNodes(isRoot()).fetchSemanticsNodes().size, "the room panel opens a window of its own")
        onNodeWithTag(SCREEN).performTouchInput {
            down(Offset(center.x, bottom - 4f * PULL_STEPS))
            repeat(PULL_STEPS) { moveBy(Offset(0f, -PULL / PULL_STEPS), delayMillis = 16) }
            up()
        }
        settle()
        assertEquals(null, panelWidth(), "the touch beside the panel closes it")
        assertEquals(state.first.id, state.selected)
        assertEquals(listOf<RoomId?>(state.first.id), state.selections, "the pull that closed the panel moved no room")
    }

    @Test
    fun theRoomPanelIsAPaneThatTakesFocusAndGivesItBackToTheTitle() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").requestFocus().assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        settle()
        val pane = runBlocking { getString(Res.string.room_menu) }
        onNodeWithTag(ROOM_PANEL_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, pane))
        onNode(isFocused() and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).assertExists("focus moves into the open panel")
        onNodeWithTag("room_title").requestFocus().performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(null, panelWidth(), "the title over the panel closes it")
        onNodeWithTag("room_title").assertIsFocused()
    }

    @Test
    fun oneNotchOverTheDrumSwitchesRooms() = runBare {
        val state = Rooms()
        show(state)
        onNodeWithText(FIRST_NAME).performMouseInput {
            moveTo(center)
            scroll(1f)
        }
        settle()
        assertEquals(state.second.id, state.selected)
        onNodeWithText(SECOND_NAME).performMouseInput {
            moveTo(center)
            scroll(-1f)
        }
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun theWheelOverAListAtItsEndSwitchesOnTheThirdNotch() = runBare {
        val state = Rooms()
        show(state)
        scrollToEnd()
        wheelOverList(2)
        assertEquals(state.first.id, state.selected)
        wheelOverList(1)
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aLongSpinOfTheWheelAtTheEndOfAListSwitchesOneRoom() = runBare {
        val state = Rooms()
        show(state)
        scrollToEnd()
        mainClock.autoAdvance = false
        repeat(40) {
            wheelOverList(1)
            mainClock.advanceTimeBy(48)
        }
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
        mainClock.advanceTimeBy(WHEEL_IDLE_MS)
        scrollToEnd()
        wheelOverList(3)
        settle()
        assertEquals(state.last.id, state.selected)
    }

    @Test
    fun aPauseDropsTheNotchesCountedAtTheEnd() = runBare {
        val state = Rooms()
        show(state)
        scrollToEnd()
        wheelOverList(2)
        mainClock.advanceTimeBy(WHEEL_IDLE_MS)
        wheelOverList(1)
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun controlPageDownAndUpSwitchRooms() = runBare {
        val state = Rooms()
        show(state)
        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.PageDown)
            keyUp(Key.CtrlLeft)
        }
        settle()
        assertEquals(state.second.id, state.selected)
        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.PageUp)
            keyUp(Key.CtrlLeft)
        }
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aSwitchToARoomThatIsNotANeighbourBuildsTheCardsBelowTheScreenOnlyAfterTheArrival() = runBare {
        val state = Rooms(count = 4)
        show(state)
        val names = roomUi(state.model, state.far.id, Now)!!.cards.filterIsInstance<PersonUi>().map { it.card.name.value }
        fun shown() = names.count { showsText(it) }
        mainClock.autoAdvance = false
        state.selected = state.far.id
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertTrue(shown() in 1 until names.size, "${shown()} of ${names.size} cards right after the switch")
        mainClock.autoAdvance = true
        settle()
        assertEquals(names.size, shown())
    }

    @Test
    fun aRoomPulledTo100MsAfterTheLastSwitchArrivesWithAllItsCards() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        val names = roomUi(state.model, state.far.id, Now)!!.cards.filterIsInstance<PersonUi>().map { it.card.name.value }
        fun shown() = names.count { showsText(it) }
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        repeat(PULL_FRAMES) { frame ->
            runOnIdle { state.swipe.pullTo(-0.7f * (frame + 1) / PULL_FRAMES * state.swipe.height) }
            mainClock.advanceTimeByFrame()
        }
        runOnIdle { state.swipe.pressed(false) }
        repeat(SETTLE_FRAMES * 2) { if (state.selected != state.second.id) mainClock.advanceTimeByFrame() }
        assertEquals(state.second.id, state.selected)
        mainClock.advanceTimeBy(100)
        runOnIdle { state.swipe.pressed(true) }
        var arrived: Int? = null
        repeat(PULL_FRAMES) { frame ->
            runOnIdle { state.swipe.pullTo(-0.7f * (frame + 1) / PULL_FRAMES * state.swipe.height) }
            mainClock.advanceTimeByFrame()
            if (arrived == null && state.visibleIndex() == 2) arrived = shown()
        }
        assertEquals(names.size, arrived, "cards of the room in the frame it became visible")
    }

    @Test
    fun aSwitchToANeighbourShowsAllItsCardsAtOnce() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        val names = roomUi(state.model, state.second.id, Now)!!.cards.filterIsInstance<PersonUi>().map { it.card.name.value }
        fun shown() = names.count { showsText(it) }
        mainClock.autoAdvance = false
        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.PageDown)
            keyUp(Key.CtrlLeft)
        }
        mainClock.advanceTimeBy(SLIDE_OUT_MS)
        assertEquals(1, state.visibleIndex())
        assertEquals(names.size, shown())
    }

    @Test
    fun theNamesOfHiddenRoomsStayOutOfSemantics() = runBare {
        val state = Rooms()
        show(state)
        onAllNodesWithText(roomUi(state.model, state.first.id, Now)!!.cards.filterIsInstance<PersonUi>().first { !it.me }.card.name.value).assertCountEquals(1)
    }

    @Test
    fun aSingleRoomNeitherPullsNorShowsNeighbours() = runBare {
        val state = Rooms(count = 1)
        show(state)
        onAllNodesWithText(FIRST_NAME).assertCountEquals(1)
        drag(PULL)
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aRoomPickedFromTheListSlidesInLikeANeighbourAndArrivesFilled() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        val far = state.far.id.bytes.hex()
        val names = roomUi(state.model, state.far.id, Now)!!.cards.filterIsInstance<PersonUi>().map { it.card.name.value }
        fun shown() = names.filter { showsText(it) }.toSet()
        fun onScreen() = names.filter { name ->
            onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes()
                .any { it.boundsInRoot.height > 0f && it.boundsInRoot.left < SCREEN_WIDTH_PX && it.boundsInRoot.top < SCREEN_HEIGHT_PX }
        }.toSet()
        onNodeWithTag("room_title").performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithText(FAR_NAME).performClick()
        var firstMove: Int? = null
        var sliding = 0
        var arrived: Set<String>? = null
        repeat(SETTLE_FRAMES * 2) { frame ->
            mainClock.advanceTimeByFrame()
            val p = state.swipe.position.value
            if (p == 0f) return@repeat
            if (firstMove == null) firstMove = frame + 1
            assertTrue(p > 0f, "a room further down the list arrives from below like the next room: $p")
            if (p < 1f) sliding++
            if (arrived == null && state.swipe.visible == far) arrived = shown()
            assertEquals(state.first.id, state.selected, "the model waits for the rest")
        }
        assertTrue(checkNotNull(firstMove) * FRAME_MS <= PICK_FIRST_MOVE_MS, "first moving frame ${firstMove!! * FRAME_MS} ms after the tap")
        assertTrue(sliding >= PICK_SLIDE_FRAMES, "the pick slides over $sliding frames, it does not jump")
        mainClock.autoAdvance = true
        settle()
        val visibleAtRest = onScreen()
        assertTrue(visibleAtRest.isNotEmpty())
        assertTrue(checkNotNull(arrived).containsAll(visibleAtRest), "cards on screen at rest $visibleAtRest, in the frame the room became visible $arrived")
        assertEquals(listOf<RoomId?>(state.first.id, state.far.id), state.selections)
        assertEquals(state.swipe.order, state.swipe.lane, "the picked room leaves the window at rest")
        assertTrue(showsText(FAR_NAME))
    }

    @Test
    fun leavingTheLastRoomFadesIntoTheHomeWithoutRooms() = runBare {
        val state = Rooms(count = 1, tracked = true)
        show(state)
        val invite = runBlocking { getString(Res.string.home_invite_friend) }
        val card = roomUi(state.model, state.first.id, Now)!!.cards.filterIsInstance<PersonUi>().first { !it.me }.card.name.value
        assertTrue(showsText(card))
        fun cardTop() = onAllNodesWithText(card, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            .filter { it.height > 0f && it.top >= 0f }.minOf { it.top }
        val top = cardTop()
        mainClock.autoAdvance = false
        runOnIdle { state.home.leave(state.first.id) }
        frames(2)
        assertTrue(showsText(invite), "the home without rooms comes in")
        assertTrue(showsText(FIRST_NAME), "the room fades out, it is not cut")
        assertTrue(showsText(card), "the room's cards fade with it")
        assertEquals(top, cardTop(), 1f, "the cards stay where they were")
        frames(4)
        assertTrue(showsText(card), "the cards are still there mid-fade")
        assertEquals(top, cardTop(), 1f, "the cards stay where they were mid-fade")
        mainClock.autoAdvance = true
        settle()
        assertTrue(showsText(invite))
        assertTrue(!showsText(FIRST_NAME))
        assertTrue(!showsText(card))
    }

    @Test
    fun aWheelStepKeepsThePillOffTheArrivingRoomAndInTheSeamPastHalfWay() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        runOnIdle { state.swipe.step(1) }
        settle()
        assertEquals(state.second.id, state.selected)
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.step(-1) }
        var lastHint: Float? = null
        var lastPosition = 0f
        var landing = 0
        repeat(SETTLE_FRAMES) { frame ->
            mainClock.advanceTimeByFrame()
            waitForIdle()
            val position = state.swipe.position.value
            val pill = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes()
                .singleOrNull { it.layoutInfo.isPlaced }?.rect() ?: return@repeat
            val hint = pill.center.y
            val pageStep = abs(position - lastPosition) * state.swipe.height
            lastHint?.let {
                assertTrue(abs(hint - it) <= pageStep + state.swipe.seam, "frame $frame: the pill moves ${hint - it} px while the page moves $pageStep")
            }
            assertOffThePageAbove(state, pill, "frame $frame:")
            if (state.swipe.landing) {
                assertInSeam(state, pill, "frame $frame:")
                landing++
            }
            lastHint = hint
            lastPosition = position
        }
        assertTrue(landing >= FOLD_FRAMES, "frames past half way: $landing")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun thePillNeverCoversTheRoomAboveWhilePullingIntoItAndSettling() = pullIntoTheRoomAbove()

    @Test
    fun aPullIntoATallRoomAboveDrawsItsCutCardUpToASoftEdgeAndLeavesNoOtherEmptyBand() = noEmptyBandBetweenTheRooms(wheel = false)

    @Test
    fun aWheelStepIntoATallRoomAboveDrawsItsCutCardUpToASoftEdgeAndLeavesNoOtherEmptyBand() = noEmptyBandBetweenTheRooms(wheel = true)

    @Test
    fun aPullUpOutOfATallRoomSoftensTheEdgeItsCardIsCutAtAndShowsTheRoomAsBeforeAtRest() = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state, state.first.id)
        val bottom = areaRows(state).last
        val cut = bottom - EDGE_ROWS + 1..bottom
        assertTrue(!edgeRowsEmpty(cut), "at rest the tall room's page edge cuts a card")
        val rest = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        mainClock.autoAdvance = false
        runOnIdle { state.swipe.pressed(true) }
        var checked = 0
        repeat(PULL_FRAMES + SETTLE_FRAMES) { frame ->
            when {
                frame < PULL_FRAMES -> runOnIdle { state.swipe.pullTo(-CANCELLED_PULL * (frame + 1) / PULL_FRAMES * state.swipe.height) }
                frame == PULL_FRAMES -> runOnIdle { state.swipe.pressed(false) }
            }
            frames(1)
            if (state.swipe.leg == 0f) return@repeat
            if (assertSoftEdgeAtTheSeam(state, state.first, "frame $frame")) checked++
        }
        assertTrue(checked >= GAP_FRAMES, "frames with the leaving page's edge on screen: $checked")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
        val back = onNodeWithTag(SCREEN).captureToImage().toPixelMap()
        val same = (0 until rest.height).all { y -> (0 until rest.width).all { x -> rest[x, y] == back[x, y] } }
        assertTrue(same, "at rest the room draws as it did before the pull")
        val scroll = checkNotNull(state.swipe.scroll)
        runOnIdle { runBlocking { scroll.scrollTo(scroll.maxValue) } }
        settle()
        assertTrue(scroll.value > 0 && scroll.value == scroll.maxValue, "the tall column scrolls to its end: ${scroll.value} of ${scroll.maxValue}")
        assertTrue(!edgeRowsEmpty(areaRows(state)), "the scrolled column is drawn")
    }

    @Test
    fun aRoomPickedAboveWhileScrolledSoftensTheLeavingPagesTopEdge() = runEagerOnMainClock {
        val state = Rooms(tracked = true)
        show(state, state.second.id)
        val scroll = checkNotNull(state.swipe.scroll)
        val top = areaRows(state).first
        val cut = top until top + EDGE_ROWS
        var at = 0
        while (edgeRowsEmpty(cut) && at < scroll.maxValue) {
            at += SCROLL_STEP
            runOnIdle { runBlocking { scroll.scrollTo(at) } }
            settle()
        }
        assertTrue(!edgeRowsEmpty(cut), "the scrolled room's top edge cuts a card")
        mainClock.autoAdvance = false
        runOnIdle { assertTrue(state.swipe.pick(state.first.id.bytes.hex())) }
        var checked = 0
        repeat(SETTLE_FRAMES) { frame ->
            frames(1)
            if (state.swipe.leg == 0f) return@repeat
            if (assertSoftEdgeAtTheSeam(state, state.second, "frame $frame", cardAtEdge = false)) checked++
        }
        assertTrue(checked >= GAP_FRAMES, "frames with the leaving page's top edge on screen: $checked")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
    }

    @Test
    fun aRoomSwitchInAWideWindowMovesTheCappedCenteredColumn() = runSkikoOnMainClock(
        size = androidx.compose.ui.geometry.Size(WIDE_WIDTH_PX, SCREEN_HEIGHT_PX),
    ) {
        val state = Rooms(tracked = true)
        show(state, state.second.id, width = WIDE_WIDTH_PX.dp)
        val columnLeft = (WIDE_WIDTH_PX - ROOMS_WIDTH_PX) / 2
        fun assertPagesInColumn(what: String) = onAllNodesWithTag("room_page").fetchSemanticsNodes().forEach { page ->
            assertEquals(columnLeft, page.positionInRoot.x, 1f, "$what: a page's left")
            assertEquals(ROOMS_WIDTH_PX, page.size.width.toFloat(), 1f, "$what: a page's width")
        }
        fun assertPillCentered(what: String) = onAllNodes(PlacedPill, useUnmergedTree = true).fetchSemanticsNodes().forEach {
            assertEquals(WIDE_WIDTH_PX / 2, it.rect().center.x, 1f, "$what: the pill's center")
        }
        assertPagesInColumn("at rest")
        mainClock.autoAdvance = false
        pull(state, 1.2f)
        assertEquals(WIDE_WIDTH_PX / 2, hintRect().center.x, 1f, "the pulled pill's center")
        runOnIdle { state.swipe.pressed(false) }
        var moving = 0
        repeat(SETTLE_FRAMES) { frame ->
            frames(1)
            if (!state.swipe.travelling) return@repeat
            assertPagesInColumn("frame $frame")
            assertPillCentered("frame $frame")
            moving++
        }
        assertTrue(moving >= FOLD_FRAMES, "moving frames: $moving")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.first.id, state.selected)
        assertPagesInColumn("after the switch")
    }

    @Test
    fun aSwitchRecomposesOnlyThePagesWhoseRoomChanged() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        mainClock.autoAdvance = false
        val step = traced(state, SETTLE_FRAMES * 3) { if (it == 0) runOnIdle { state.swipe.step(1) } }
        val crossing = step.movingFrames.map { step.count("RoomScroll", listOf(it)) }
        assertTrue(crossing.all { it <= 2 }, "a moving frame recomposes the scaffolding of the two pages trading places, not the window: $crossing")
        val rest = step.moving.indices.filter { it > step.movingFrames.last() }
        assertEquals(0, step.count("RoomScroll", rest.take(LANDING_FRAMES)), "the landing composes no page")
        assertEquals(1, step.count("RoomScroll", rest), "at rest only the page joining the window composes")
    }

    @Test
    fun aRoomPickedFarAwayMountsACardInEveryFrameUntilItCoversTheScreen() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        val far = state.far.id.bytes.hex()
        val covered = mutableListOf<Boolean>()
        traced(state, PICK_SLIDE_FRAMES * 2) {
            if (it == 0) onNodeWithText(FAR_NAME).performClick() else covered += state.swipe.arrives(far)
        }
        assertTrue(covered[FAR_PICK_COVER_CARDS], "the picked room mounts a card a frame and covers the screen after its first $FAR_PICK_COVER_CARDS: $covered")
    }

    @Test
    fun openingTheRoomPanelLeavesTheRoomPagesAlone() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        mainClock.autoAdvance = false
        val open = traced(state, PANEL_MIN_FRAMES) { if (it == 0) onNodeWithTag("room_title").performClick() }
        assertTrue(panelWidth() != null, "the panel opens")
        assertEquals(0, open.count("RoomPager", open.runs.indices), "the pager recomposed on the panel open")
        assertEquals(0, open.count("Page", open.runs.indices), "a room page recomposed on the panel open")
    }

    @Test
    fun aRestingRoomOpensItsPanelWithoutComposingIt() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        fun open(what: String, listed: String, current: String) {
            mainClock.advanceTimeBy(PANEL_PRIME_MS)
            waitForIdle()
            onAllNodes(hasText(listed) and hasClickAction()).assertCountEquals(0)
            mainClock.autoAdvance = false
            val open = traced(state, PANEL_MIN_FRAMES) { if (it == 0) onNodeWithTag("room_title").performClick() }
            assertTrue(panelWidth() != null, "$what: the panel opens")
            assertEquals(0, PANEL.sumOf { open.count(it, open.runs.indices) }, "$what: the panel composes its rows when it opens")
            mainClock.autoAdvance = true
            settle()
            onNode(hasText(listed) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).assertExists("$what: the panel lists $listed")
            onNodeWithTag("room_title").assert(hasText(current))
        }
        open("the first open", SECOND_NAME, FIRST_NAME)
        onNode(hasText(SECOND_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).performClick()
        settle()
        assertEquals(state.second.id, state.selected)
        open("an open after a pick", FIRST_NAME, SECOND_NAME)
    }

    @Test
    fun aSteppedRoomComposesItsPillBeforeThePageMoves() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        mainClock.autoAdvance = false
        val primed = state.swipe.pillSides.size == 2
        val placedBefore = mutableListOf<Int>()
        val move = traced(state, PICK_SLIDE_FRAMES) {
            if (it == 0) runOnIdle { state.swipe.step(-1) }
            placedBefore += placedPills()
        }
        val first = move.firstMove
        assertTrue(first > 0, "the page moves after the frame it starts in: ${move.positions}")
        assertTrue(primed || PILL.sumOf { move.count(it, 0 until first) } > 0, "the pill composes before the page moves")
        assertEquals(0, PILL.sumOf { move.count(it, listOf(first)) }, "the first moving frame composes the pill")
        assertEquals(List(first + 1) { 0 }, placedBefore.take(first + 1), "the pill shows only once the page moves")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.last.id, state.selected)
    }

    @Test
    fun aRoomPickedFromTheOpenPanelFindsItsPillComposedWhileThePanelRested() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        fun pick(what: String, name: String, picked: RoomView) {
            mainClock.autoAdvance = false
            val primed = state.swipe.pillSides.size == 2
            val widths = mutableListOf<Float?>()
            val open = traced(state, SETTLE_FRAMES) {
                if (it == 0) onNodeWithTag("room_title").performClick()
                widths += panelWidth()
            }
            val full = checkNotNull(widths.last())
            val opening = open.runs.indices.filter { widths.getOrNull(it + 1)?.let { w -> w < full - 0.5f } != false }
            assertEquals(0, PILL.sumOf { open.count(it, opening) }, "$what: the pill composes while the panel grows")
            assertTrue(primed || PILL.sumOf { open.count(it, open.runs.indices) } > 0, "$what: the pill composes once the panel rests open")
            val placed = mutableListOf<Int>()
            val move = traced(state, PICK_SLIDE_FRAMES) {
                if (it == 0) onAllNodesWithText(name).onLast().performClick()
                placed += placedPills()
            }
            val first = move.firstMove
            assertTrue(first > 0, "$what: the page moves after the tap frame: ${move.positions}")
            assertEquals(0, PILL.sumOf { move.count(it, 0..first) }, "$what: the tap or the first moving frame composes the pill")
            assertEquals(List(first + 1) { 0 }, placed.take(first + 1), "$what: the pill shows only once the page moves")
            assertEquals(1, placed.last(), "$what: one pill shows while the room slides in")
            mainClock.autoAdvance = true
            settle()
            assertEquals(picked.id, state.selected)
        }
        pick("a pick of the room above, out of a room", LAST_NAME, state.last)
        pick("a pick of the next room above", SECOND_NAME, state.second)
    }

    @Test
    fun theRoomPanelClosingOverAPickedRoomKeepsItsRowsAsTheyWere() = runBare {
        val state = Rooms(tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        mainClock.autoAdvance = false
        val close = traced(state, SETTLE_FRAMES) { if (it == 0) onNodeWithText(LAST_NAME).performClick() }
        assertTrue(close.movingFrames.isNotEmpty(), "the picked room slides in")
        assertEquals(0, PANEL.sumOf { close.count(it, close.runs.indices) }, "the closing panel rebuilds its rows when the room changes")
    }

    @Test
    fun theSettleFrameOfAPickComposesOnlyWhatTheSelectionChanges() = runBare {
        val state = Rooms(count = 4, tracked = true)
        show(state)
        onNodeWithTag("room_title").performClick()
        settle()
        mainClock.autoAdvance = false
        val selections = mutableListOf<Int>()
        val pick = traced(state, SETTLE_FRAMES * 2) {
            if (it == 0) onNode(hasText(SECOND_NAME) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))).performClick()
            selections += state.selections.size
        }
        val settleFrame = selections.indexOfFirst { it > selections.first() } - 1
        assertTrue(settleFrame > 0, "the pick selects at rest: $selections")
        val frames = settleFrame..settleFrame + 1
        val ran = pick.runs[settleFrame]
        assertEquals(0, pick.count("RoomHeader", frames), "the settle frame rebuilds the header that shows the same rooms: $ran")
        assertEquals(0, pick.count("OwnName", frames), "the settle frame rebuilds the own name that did not change: $ran")
        assertEquals(1, pick.count("RoomTitle", frames), "the settle frame composes a title other than the one joining the drum: $ran")
        mainClock.autoAdvance = true
        settle()
        assertEquals(state.second.id, state.selected)
    }

    @Test
    fun aPickFromThePanelRecomposesNoHomeScreen() = runSkikoOnMainClock(Size(SCREEN_WIDTH_PX, SCREEN_HEIGHT_PX)) { pickFromThePanelTraced() }

    private fun ComposeUiTest.pickFromThePanelTraced() {
        val clock = DemoClock()
        setContent {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(SampleAgent(clock), "test", scope) {} }
            MaterialTheme { TestShell(app, BarePlatform(), scope, computer = false, clock = clock) }
        }
        settle()
        fun title() = onNodeWithTag("room_title").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        val from = title()
        onNodeWithTag("room_title").performClick()
        settle()
        fun row(name: String) = hasText(name) and hasAnyAncestor(hasTestTag(ROOM_PANEL_TAG))
        val picked = sampleModel(clock.now()).rooms.map { it.name.value }.first { it != from && onAllNodes(row(it)).fetchSemanticsNodes().isNotEmpty() }
        mainClock.autoAdvance = false
        val pick = traced(null, SETTLE_FRAMES * 2) { if (it == 0) onNode(row(picked)).performClick() }
        mainClock.autoAdvance = true
        settle()
        assertEquals(picked, title())
        val home = pick.runs.indexOfFirst { "HomeScreen" in it }
        assertEquals(-1, home, "the pick recomposes HomeScreen in frame $home: ${pick.runs.getOrNull(home)}")
    }
}
