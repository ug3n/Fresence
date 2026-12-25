package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.assertTicksSpaced
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.platform.mark
import app.fresence.ui.status.StatusState
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.Fingers
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MotionLog
import app.fresence.uikit.chaos
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

private const val TWITCHY_SEED = 20261120
private const val TWITCHY_TOUCHES = 150
private const val CANCEL_MENU_SEED = 20261215
private const val CANCEL_MENU_TOUCHES = 100
private const val CANCEL_LIST_TOUCHES = 100
private const val CANCELLED_TOUCH = "cancelled"
private const val BACK_ONE_IN = 3
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val TWITCHY_MIN_PLAYED = 2
private const val REACH = 140f
private const val NEAR_MENU_PX = 40f
private const val PRESS_MIN_MS = 300L
private const val PRESS_MAX_MS = 1100L
private const val PRESS_ONE_IN = 3
private const val ANYWHERE_ONE_IN = 5
private const val TAIL_FRAMES = 5
private const val SETTLE_FRAMES = 200
private const val EDGE_PX = 2f
private const val MIN_TOUCH_PX = 48f
private const val REVEAL_SLACK = 0.01f
private const val WINDOW_WIDTH = 400f
private const val WINDOW_HEIGHT = 800f
private const val CARD = "card"
private const val FREE = "free"
private const val CLAIMED = "claimed"
private const val LIST_SEED = 20261122
private const val LIST_TOUCHES = 150
private const val LIST_REACH = 320f
private const val LIST_CARDS = 4
private const val LIST_MIN_PLAYED = 3
private const val LIST_WAIT_FRAMES = 30
private const val RING_MS = 180L
private const val HOLD_MS = 500L
private val SECOND_DOWN = Regex("second finger down at \\((\\d+), (\\d+)\\)")
private val DURATIONS = setOf("15 minutes", "1 hour", "3 hours", "Until morning", "No end")

private enum class Item(val closes: Boolean) {
    NOTE(false),
    HIDE_OPTIONS(false),
    BACK(false),
    DURATION(true),
    SHOW(true),
    EDIT(true),
    CHANGE_PHOTO(true),
    RENAME(true),
}

private val HANDLES = setOf(Item.NOTE, Item.CHANGE_PHOTO, Item.RENAME)

private data class Spot(val item: Item, val bounds: Rect)

private fun Rect.hasOnItsEdge(point: Offset) = inflate(EDGE_PX).contains(point) && !deflate(EDGE_PX).contains(point)

private fun spotOf(texts: List<String>, description: String?, bounds: Rect): Spot? {
    val text = texts.firstOrNull()
    val item = when {
        description in DURATIONS -> Item.DURATION
        description == "Back" -> Item.BACK
        text == "Hide" -> Item.HIDE_OPTIONS
        text == "Edit card" -> Item.EDIT
        description == "Change photo" -> Item.CHANGE_PHOTO
        description == "Rename" -> Item.RENAME
        text == "Show up" -> Item.SHOW
        description == "With a note…" || description == "Edit the note" -> Item.NOTE
        else -> null
    }
    return item?.let { Spot(it, bounds.withTouchTarget()) }
}

// Compose widens the touch area of a control under 48 dp past its semantics bounds (minimumInteractiveComponentSize).
private fun Rect.withTouchTarget() = Rect(
    center.x - maxOf(width, MIN_TOUCH_PX) / 2,
    center.y - maxOf(height, MIN_TOUCH_PX) / 2,
    center.x + maxOf(width, MIN_TOUCH_PX) / 2,
    center.y + maxOf(height, MIN_TOUCH_PX) / 2,
)

@OptIn(ExperimentalTestApi::class)
class HoldMenuChaosTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val menu = HoldMenu()
    private val cards = CardAmbient()
    private val felt = mutableListOf<Any>()
    private var charging = false
    private var edits = 0
    private val profileRows = mutableListOf<Item>()

    private fun changePhoto() {
        profileRows += Item.CHANGE_PHOTO
    }

    private fun rename() {
        profileRows += Item.RENAME
    }
    private var actions = ""
    private var reveal = 0f to 0f
    private lateinit var status: StatusState
    private lateinit var list: ScrollState
    private var fingers: Fingers? = null
    private val breaches = mutableListOf<String>()
    private var now: () -> Long = { 0L }
    private val ticks = mutableListOf<Long>()

    private val engine = object : HapticEngine {
        override val deviceClass = HapticClass.ON_OFF

        override fun play(haptic: Haptic): Boolean {
            if (haptic.token.frequent) ticks += now()
            if (haptic == Haptic.HOLD_CHARGING) {
                charging = true
                heard("the ring charged", RING_MS)
            }
            return false
        }

        override fun stop() {
            charging = false
        }
    }
    private val haptics = Haptics(
        engine,
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
                if (hapticFeedbackType == HapticFeedbackType.LongPress) heard("the menu opened", HOLD_MS)
            }
        },
    ) { now() }

    @Test
    fun twitchyTouchesOnTheHoldMenuEndClosedOrOpenAndRestingOrWithOneItemChosenUnderTheFinger() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.HOLD_MENU) reveal = samples.values[samples.size - 1] to samples.targets[samples.size - 1]
        }
        try {
            runSkikoOnMainClock(
                Size(WINDOW_WIDTH, WINDOW_HEIGHT),
                testTimeout = twitchyTimeout(touches),
            ) { twitchyMenu(touches, TWITCHY_SEED, cancels = false) }
        } finally {
            FrameMarks.motionLog = null
        }
    }

    @Test
    fun aSecondFingerTappingTheScrimWhileTheFirstSlidesToAnItemLeavesTheMenuClosedAndChoosesNothing() = runSkikoOnMainClock(Size(WINDOW_WIDTH, WINDOW_HEIGHT)) {
        scene()
        onRoot().performTouchInput { down(0, Offset(274f, 240f)) }
        mainClock.advanceTimeBy(915)
        assertTrue(menu.open, "the hold did not open the menu")
        val edit = onNodeWithText("Edit card").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(1, Offset(312f, 218f)) }
        mainClock.advanceTimeBy(36)
        onRoot().performTouchInput { up(1) }
        frames(1)
        assertTrue(!menu.open, "a tap on the scrim did not close the menu")
        onRoot().performTouchInput { moveTo(0, edit, delayMillis = 18L) }
        frames(1)
        assertEquals(null, menu.hovered, "an item of the closed menu is hovered")
        onRoot().performTouchInput { up(0) }
        frames(1)
        assertEquals(0, edits, "lifting on an item of the closed menu chose it")
    }

    @Test
    fun twitchyTouchesOnCardsInAListChargeAndOpenTheMenuOnlyForAFingerRestingNearItsDownOnACardThatStayedPut() {
        val touches = twitchyTouches(LIST_TOUCHES)
        runSkikoOnMainClock(Size(WINDOW_WIDTH, WINDOW_HEIGHT), testTimeout = twitchyTimeout(touches)) { twitchyList(touches, LIST_SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesOnCardsInAListCancelledByTheSystemLeaveNoCardHeldAndNoChargeRunning() {
        val touches = twitchyTouches(CANCEL_LIST_TOUCHES)
        runSkikoOnMainClock(Size(WINDOW_WIDTH, WINDOW_HEIGHT), testTimeout = twitchyTimeout(touches)) { twitchyList(touches, LIST_SEED + 1, cancels = true) }
    }

    @Test
    fun twitchyTouchesOnTheHoldMenuCancelledByTheSystemChooseNoItemAndLeaveNothingHeldOrHovered() {
        val touches = twitchyTouches(CANCEL_MENU_TOUCHES)
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.HOLD_MENU) reveal = samples.values[samples.size - 1] to samples.targets[samples.size - 1]
        }
        try {
            runSkikoOnMainClock(
                Size(WINDOW_WIDTH, WINDOW_HEIGHT),
                testTimeout = twitchyTimeout(touches),
            ) { twitchyMenu(touches, CANCEL_MENU_SEED, cancels = true) }
        } finally {
            FrameMarks.motionLog = null
        }
    }

    private fun heard(what: String, window: Long) {
        fingers?.breach(what, window)?.let(breaches::add)
    }

    private fun ComposeUiTest.listScene() {
        runBlocking { agent.editAccount(null) { it.copy(incognito = null) } }
        mainClock.autoAdvance = false
        now = { mainClock.currentTime }
        val fingers = Fingers({ mainClock.currentTime }) { list.value }.also { fingers = it }
        setContent {
            CompositionLocalProvider(LocalHaptics provides haptics, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                TileTime(clock.now(), *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize().then(fingers.recorder)) {
                            val scope = rememberCoroutineScope()
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            list = rememberScrollState()
                            Column(Modifier.offset(40.dp, 100.dp).size(320.dp, 600.dp).testTag(CARD).verticalScroll(list)) {
                                repeat(LIST_CARDS) { Box(Modifier.fillMaxWidth().height(200.dp).holdMenu(menu, haptics)) }
                            }
                            HoldMenuOverlay(menu, status, onChangePhoto = ::changePhoto, onRename = ::rename) { edits++ }
                        }
                    }
                }
            }
        }
        frames(3)
    }

    private fun ComposeUiTest.twitchyList(touches: Int, fixedSeed: Int, cancels: Boolean) {
        listScene()
        val column = bounds(CARD)
        val fingers = checkNotNull(fingers)
        chaos(fixedSeed, touches, listOf("held", "rested away", "stretched"), if (cancels) 0 else LIST_MIN_PLAYED, cancels = cancels) {
            if (menu.open) {
                runOnIdle { menu.dismiss() }
                frame()
            }
            val opens = menu.opens
            val press = if (random.nextInt(PRESS_ONE_IN) == 0) random.nextLong(PRESS_MIN_MS, PRESS_MAX_MS + 1) else 0L
            val mark = fingers.mark()
            twitch(onRoot(), LIST_REACH, column, press)
            assertTrue(breaches.isEmpty(), "${what()}: ${breaches.joinToString("; ")}")
            if (menu.opens != opens) played("held")
            fingers.restAway(mark, HOLD_MS)?.let {
                played("rested away")
                if (it.scroll == 0 || it.scroll == list.maxValue) played("stretched")
            }
            wait(LIST_WAIT_FRAMES)
            assertFalse(menu.holding, "${what()} leaves the card held with no finger down")
            assertTrue(!charging, "${what()} leaves the hold charge running with no finger down")
            !list.isScrollInProgress
        }
    }

    private fun ComposeUiTest.frames(count: Int) {
        repeat(count) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private fun ComposeUiTest.spots(): List<Spot> = enabledClicks().filter { !it.boundsInRoot.isEmpty }.mapNotNull { node ->
        val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        spotOf(texts, node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull(), node.boundsInRoot)
    }.map { if (it.item in HANDLES) it.copy(bounds = it.bounds.intersect(bounds(CARD))) else it }

    private fun ComposeUiTest.enabledClicks() = onAllNodes(hasClickAction() and isEnabled()).fetchSemanticsNodes()

    private fun ComposeUiTest.scene() {
        runBlocking { agent.editAccount(null) { it.copy(incognito = null) } }
        mainClock.autoAdvance = false
        now = { mainClock.currentTime }
        setContent {
            val marks = remember { FrameMarks { key, value -> if (key == FRAME_ACTION) actions = value.orEmpty() } }
            val runner = rememberRunner(rememberCoroutineScope())
            CompositionLocalProvider(LocalFrameMarks provides marks, LocalHaptics provides haptics, LocalRunner provides runner) {
                TileTime(clock.now(), *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize()) {
                            val scope = rememberCoroutineScope()
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            val own = rememberHeldCard(menu)
                            Column(Modifier.offset(40.dp, 200.dp).width(320.dp).testTag(CARD).holdMenu(menu, haptics, card = own)) {
                                Row(Modifier.fillMaxWidth().height(60.dp).testTag(FREE)) {
                                    Box(Modifier.size(48.dp).holdAnchor(own, HoldAnchor.AVATAR))
                                    Column {
                                        Box(Modifier.size(120.dp, 24.dp).holdAnchor(own, HoldAnchor.NAME))
                                        Box(Modifier.size(120.dp, 24.dp).holdAnchor(own, HoldAnchor.LINE))
                                    }
                                }
                                Box(Modifier.fillMaxWidth().height(20.dp).testTag(CLAIMED).claimsHold(cards.claims))
                                Box(Modifier.fillMaxWidth().holdSlot(own, 8.dp))
                            }
                            HoldMenuOverlay(menu, status, onChangePhoto = ::changePhoto, onRename = ::rename) { edits++ }
                        }
                    }
                }
            }
        }
        frames(3)
    }

    private fun ComposeUiTest.bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun running() = FrameAction.HOLD_MENU.code in actions.split("+")

    private fun ComposeUiTest.twitchyMenu(touches: Int, fixedSeed: Int, cancels: Boolean) {
        scene()
        val card = bounds(CARD)
        val free = bounds(FREE)
        val slop = onRoot().fetchSemanticsNode().layoutInfo.viewConfiguration.touchSlop
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val kinds = listOf("held", "slid", "tapped", "dismissed", "second", "caught", "kept", "rested", "backed")
        val played = (if (cancels) kinds + CANCELLED_TOUCH else kinds).associateWith { 0 }.toMutableMap()
        val chosen = mutableSetOf<Item>()
        fun played(what: String) {
            played[what] = played.getValue(what) + 1
        }
        var previous = ""
        repeat(touches) { touch ->
            if (menu.open && random.nextInt(BACK_ONE_IN) == 0) {
                runOnIdle { menu.dismiss() }
                frames(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES))
                played("backed")
            }
            val startedOpen = menu.open
            if (startedOpen != (reveal.second == 1f) || running()) played("caught")
            val opens = menu.opens
            var seenOpens = opens
            val feltFrom = felt.size
            val editsFrom = edits
            val profileFrom = profileRows.size
            var step = menu.step
            var navigated = listOf<Item>()
            var spots = listOf<Spot>()
            var lastSpots = listOf<Spot>()
            val seen = mutableSetOf<Spot>()
            fun track() {
                if (menu.opens != seenOpens) {
                    seenOpens = menu.opens
                    step = menu.step
                    return
                }
                if (menu.open && menu.step != step) {
                    navigated = navigated + when {
                        menu.step == HoldStep.NOTE -> Item.NOTE
                        menu.step == HoldStep.HIDE && step == HoldStep.MAIN -> Item.HIDE_OPTIONS
                        else -> Item.BACK
                    }
                }
                step = menu.step
            }
            fun observe() {
                assertTrue(menu.hovered == null || menu.open, "touch $touch of seed $seed hovers ${menu.hovered} on a closed menu at ${mainClock.currentTime}")
                track()
                if (menu.open) {
                    lastSpots = spots
                    spots = spots()
                    seen += spots
                    spots.filter { it.item == Item.EDIT }.forEach {
                        val b = it.bounds
                        assertTrue(
                            b.left >= 0f && b.top >= 0f && b.right <= WINDOW_WIDTH && b.bottom <= WINDOW_HEIGHT,
                            "touch $touch of seed $seed opens the menu with ${it.item} at $b outside the window at ${mainClock.currentTime}",
                        )
                    }
                }
            }
            val press = if (!startedOpen && random.nextInt(PRESS_ONE_IN) != 0) random.nextLong(PRESS_MIN_MS, PRESS_MAX_MS + 1) else 0L
            val origin = when {
                random.nextInt(ANYWHERE_ONE_IN) == 0 -> null
                startedOpen -> spots().randomOrNull(random)?.bounds
                random.nextInt(ANYWHERE_ONE_IN) == 0 -> card
                else -> free
            }
            val gesture = twitch(onRoot(), random, REACH, origin, press, cancels) { observe() }
            track()
            val lift = gesture.start + gesture.net
            val what = "touch $touch of seed $seed, ${gesture.text} (open at the start: $startedOpen; the touch before: $previous)"
            val second = gesture.text.contains("second finger")
            if (gesture.cancelled) played(CANCELLED_TOUCH)
            val effects = navigated +
                List(edits - editsFrom) { Item.EDIT } +
                profileRows.drop(profileFrom) +
                felt.drop(feltFrom).mapNotNull {
                    when (it) {
                        HapticFeedbackType.ToggleOn -> Item.DURATION
                        HapticFeedbackType.ToggleOff -> Item.SHOW
                        else -> null
                    }
                }
            val held = menu.opens != opens
            val sure = spots.isNotEmpty() && spots == lastSpots && spots.none { it.bounds.hasOnItsEdge(lift) }
            val under = spots.firstOrNull { it.bounds.contains(lift) }
            if (gesture.cancelled && !second) {
                assertTrue(effects.isEmpty(), "$what was cancelled and still chose $effects")
                if (startedOpen) assertTrue(menu.open, "$what was cancelled on the open menu and it closed")
            } else if (second) {
                played("second")
                val fingers = listOf(lift) + SECOND_DOWN.findAll(gesture.text).map { Offset(it.groupValues[1].toFloat(), it.groupValues[2].toFloat()) }
                assertTrue(effects.size <= fingers.size, "$what chose ${effects.size} items with ${fingers.size} fingers: $effects")
                if (!gesture.cancelled) {
                    effects.forEach { item ->
                        assertTrue(
                            seen.any { spot -> spot.item == item && fingers.any { spot.bounds.inflate(EDGE_PX).contains(it) } },
                            "$what chose $item and no finger was down or lifted on it, fingers $fingers",
                        )
                    }
                }
            } else {
                assertTrue(effects.size <= 1, "$what chose ${effects.size} items: $effects")
                val item = effects.singleOrNull()
                if (item != null) {
                    chosen += item
                    played(if (held) "slid" else "tapped")
                    if (held) assertTrue(gesture.farthest > slop, "$what chose $item without sliding off its down point")
                    if (sure) assertEquals(item, under?.item, "$what chose $item with the finger lifted on ${under?.item} at $lift")
                    assertEquals(!item.closes, menu.open, "$what chose $item and the menu is open: ${menu.open}")
                } else {
                    if (held) {
                        played("kept")
                        assertTrue(menu.open, "$what: a hold opened the menu and the touch closed it without choosing an item")
                        if (sure && gesture.farthest > slop && under != null && under.item != Item.BACK) {
                            fail("$what lifted on ${under.item} at $lift of the menu this touch opened and chose nothing")
                        }
                    }
                    if (startedOpen && !menu.open) played("dismissed")
                }
                if (held) played("held")
            }
            val waits = random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES)
            repeat(waits) {
                frames(1)
                track()
            }
            assertEquals(null, menu.hovered, "$what leaves an item hovered with no finger down")
            assertFalse(menu.holding, "$what leaves the card held with no finger down")
            assertTrue(!charging, "$what leaves the hold charge running with no finger down")
            if (restCheck(what)) played("rested")
            previous = gesture.text
        }
        frames(SETTLE_FRAMES)
        assertTrue(restCheck("after the last touch"), "the menu still moves three seconds after the last touch")
        assertTicksSpaced(ticks, HapticClass.ON_OFF, "seed $seed")
        if (seed == fixedSeed && cancels) {
            assertTrue(played.getValue(CANCELLED_TOUCH) >= TWITCHY_MIN_PLAYED, "a cancelled touch is played: $played")
        } else if (seed == fixedSeed) {
            assertTrue(played.filterKeys { it != "caught" }.values.all { it >= TWITCHY_MIN_PLAYED }, "every kind of touch is played: $played")
            assertTrue(chosen.size >= 2, "items chosen: $chosen")
        }
    }

    private fun ComposeUiTest.restCheck(what: String): Boolean {
        repeat(TAIL_FRAMES) {
            frames(1)
            if (running()) return false
        }
        val target = if (menu.open) 1f else 0f
        assertEquals(target, reveal.second, "$what rests with the menu open=${menu.open} and the reveal aimed at ${reveal.second}")
        assertTrue(abs(reveal.first - target) <= REVEAL_SLACK, "$what rests with the menu open=${menu.open} and the reveal at ${reveal.first}")
        val shown = when (menu.step) {
            HoldStep.MAIN -> Item.EDIT
            HoldStep.HIDE -> Item.DURATION
            HoldStep.NOTE -> Item.BACK
        }
        val mounted = spots().any { it.item == shown }
        assertEquals(menu.open, mounted, "$what rests with the menu open=${menu.open} on step ${menu.step} and its items mounted=$mounted")
        return true
    }
}
