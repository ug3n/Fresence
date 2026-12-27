package app.fresence.ui.room

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.LocalRetainedValuesStoreProvider
import androidx.compose.runtime.retain.ManagedRetainedValuesStore
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.translate
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.SlidingKeyboard
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.deleteOwnPosts
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.PaperNames
import app.fresence.ui.room.sticker.draw
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.OwnName
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.status.HiddenLine
import app.fresence.ui.status.StatusState
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalKeyboardInsets
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Runner
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.StateLayerIndication
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Incognito
import fresence.local.v1.QuickActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private object HoldPlatform : BarePlatform()

private class Motor : HapticEngine {
    var playing: Haptic? = null
        private set
    override val deviceClass = HapticClass.RICH

    override fun play(haptic: Haptic): Boolean {
        playing = haptic
        return true
    }

    override fun stop() {
        playing = null
    }
}

@OptIn(ExperimentalTestApi::class)
private class RecreatedActivity {
    private var registry = bundle(null)
    private val retained = ManagedRetainedValuesStore()
    private var alive by mutableStateOf(true)

    private fun bundle(saved: Map<String, List<Any?>>?) = SaveableStateRegistry(saved) { true }

    @Composable
    fun Content(content: @Composable () -> Unit) {
        if (!alive) return
        CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { LocalRetainedValuesStoreProvider(retained, content) }
    }

    fun recreate(test: ComposeUiTest, whileGone: () -> Unit = {}, firstFrames: () -> Unit = {}) {
        val saved = registry.performSave()
        retained.enableRetainingExitedValues()
        alive = false
        test.waitForIdle()
        whileGone()
        registry = bundle(saved)
        alive = true
        firstFrames()
        test.waitForIdle()
        retained.disableRetainingExitedValues()
        test.waitForIdle()
    }
}

private fun Rect.fitsIn(window: Rect) = left >= window.left && top >= window.top && right <= window.right && bottom <= window.bottom

private const val DIMMED = 0.05f
private const val REVEAL_FIRST_STEP = 0.15
private const val REVEAL_MAX_STEP = 0.25
private const val HOLD_FRAMES = 50
private const val WHOLE_INK = 0.9f
private const val FRAME_MS = 16L
private const val PRESS_OFFSET_PX = 150f
private const val HEADER_HOLD_MS = 1000L
private const val FADE_UNDERWAY_MS = 48L
private const val RING_DELAY_MS = 180L
private val HEADER_POINTS = listOf(0.15f, 0.45f, 0.77f, 0.9f)
private val ROOM_WIDTH = 400.dp
private val TALL_ROOM = Size(1024f, 4000f)
private val TALL_CARD = 300.dp
private val TWO_CARDS = Size(400f, 1600f)
private val HEADER_DEPTH = 30.dp
private const val SCRIM_FRAMES = 30
private const val SCRIM_ALPHA_FULL = 0.6f
private const val MEDIA_WAIT_MS = 20_000L
private const val JITTER_EVERY_MS = 25L
private const val SETTLED_MS = 500L
private const val FILL_TOLERANCE = 40
private const val NOTICE_LIFETIME_MS = 10_000L
private const val NOTICE_SHOWN_MS = 2_000L
private val PORTRAIT = DpSize(411.dp, 891.dp)
private val LANDSCAPE = DpSize(891.dp, 411.dp)
private val SHORT = DpSize(411.dp, 400.dp)
private val NO_LIST = DpSize(411.dp, 48.dp)
private val ROTATING_SCREEN = Size(891f, 891f)
private val LANDSCAPE_PHONE = Size(640f, 360f)
private val PORTRAIT_PHONE = Size(411f, 640f)
private const val LANDSCAPE_KEYBOARD = 230
private const val TALL_KEYBOARD = 260
private const val COVERING_KEYBOARD = 340
private const val PORTRAIT_KEYBOARD = 320
private const val SLIDE_FRAMES = 12
private val FOOTER_PADDING = 8.dp
private val DURATIONS = listOf("15 minutes", "1 hour", "3 hours", "Until morning", "No end")
private const val SCRIM_PROBE = 3
private const val RESTORE_FRAMES = 60
private const val REVEAL_FRAMES = 60
private const val PAST_CARD_PX = 60
private const val DOCKED_DEPTH = 24
private const val ACCENT = 0.5f
private const val NOTES_BELOW_PX = 10
private const val NOTE_EDGE_NOISE = 0.15f
private const val ALPHA_NOISE = 0.02f

@OptIn(ExperimentalTestApi::class)
class HoldMenuTest : MainClockTest() {
    private val clock = DemoClock()
    private val now = clock.now()
    private val agent = SampleAgent(clock)
    private val menu = HoldMenu()
    private val felt = FeltHaptics()
    private val cards = CardAmbient()
    private lateinit var status: StatusState

    private fun Instant.wire() = ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong())

    private lateinit var runner: Runner

    private fun ComposeUiTest.room(
        hidden: Incognito? = null,
        withNotices: Boolean = false,
        dims: Boolean = true,
        hover: Boolean = false,
        onFreeTap: (() -> Unit)? = null,
        activity: RecreatedActivity? = null,
    ) {
        runBlocking { agent.editAccount(null) { it.copy(incognito = hidden) } }
        val content: @Composable () -> Unit = {
            WithRunner {
                runner = LocalRunner.current
                TileTime(now, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize()) {
                            primary = MaterialTheme.colorScheme.primary.toArgb()
                            val haptics = Haptics(null, LocalHapticFeedback.current)
                            val scope = rememberCoroutineScope()
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            val held = if (activity == null) menu else rememberHoldMenu(QuickActions())
                            Column(Modifier.testTag("card").holdMenu(held, haptics)) {
                                Box(Modifier.size(100.dp).testTag("free").then(if (onFreeTap != null) Modifier.clickable(onClick = onFreeTap) else Modifier))
                                Box(Modifier.size(100.dp).testTag("claimed").claimsHold(cards.claims))
                            }
                            HoldMenuOverlay(held, status, dims = dims, hover = hover) {}
                            if (withNotices) NoticeHost(runner.notices)
                        }
                    }
                }
            }
        }
        setContent { if (activity == null) content() else activity.Content(content) }
    }

    private fun ComposeUiTest.hold(tag: String) {
        onNodeWithTag(tag).performTouchInput { down(center) }
        mainClock.advanceTimeBy(1000)
    }

    private fun ComposeUiTest.releaseOver(target: SemanticsNodeInteraction?) {
        val card = onNodeWithTag("card").fetchSemanticsNode().boundsInRoot.topLeft
        val point = target?.fetchSemanticsNode()?.boundsInRoot?.center?.minus(card) ?: Offset(50f, 50f)
        onNodeWithTag("card").performTouchInput {
            moveTo(point)
            up()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.settled(done: () -> Boolean) {
        waitUntil(timeoutMillis = 5_000, condition = done)
    }

    @Test
    fun aTapOnARowOfAClosedMenuStillFadingOutPicksNothing() {
        val menu = HoldMenu()
        val picked = mutableListOf<HoldItem>()
        menu.onPick = { picked += it }
        menu.show()
        menu.dismiss()
        menu.pick(HoldItem.ChangePhoto)
        menu.pick(HoldItem.Rename)
        menu.pick(HoldItem.EditCard)
        assertEquals(emptyList(), picked)
    }

    @Test
    fun holdOnTheCardOpensTheMenu() = runOnMainClock {
        room()
        hold("free")
        assertTrue(menu.open)
    }

    @Test
    fun aNoticeRaisedUnderTheHoldMenuWaitsUntilItCloses() = runOnMainClock {
        mainClock.autoAdvance = false
        room(withNotices = true)
        menu.show()
        mainClock.advanceTimeBy(SETTLED_MS)
        runner.tell("Copied")
        mainClock.advanceTimeBy(NOTICE_LIFETIME_MS)
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)

        menu.dismiss()
        mainClock.advanceTimeBy(SETTLED_MS)
        onNodeWithTag(NOTICE_TAG).assertExists()
        mainClock.advanceTimeBy(NOTICE_SHOWN_MS)
        onNodeWithTag(NOTICE_TAG).assertExists()
        mainClock.advanceTimeBy(NOTICE_SHOWN_MS)
        onAllNodesWithTag(NOTICE_TAG).assertCountEquals(0)
    }

    private fun ComposeUiTest.closeAndStayMidFade() {
        mainClock.autoAdvance = false
        onRoot().performTouchInput { click(Offset(width / 2f, height - 2f)) }
        mainClock.advanceTimeBy(FADE_UNDERWAY_MS)
    }

    @Test
    fun aHoldStartedWhileTheClosedMenuStillFadesOpensItAgain() = runOnMainClock {
        room()
        hold("free")
        onNodeWithTag("free").performTouchInput { up() }
        waitForIdle()
        closeAndStayMidFade()
        assertFalse(menu.open)
        onNodeWithText("Hide").assertExists()

        hold("free")

        assertTrue(menu.open)
    }

    @Test
    fun aTapWhileTheClosedMenuStillFadesReachesTheScreenUnderIt() = runOnMainClock {
        var taps = 0
        room(onFreeTap = { taps++ })
        runOnIdle { menu.show() }
        waitForIdle()
        closeAndStayMidFade()
        onNodeWithText("Hide").assertExists()

        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeBy(HEADER_HOLD_MS)

        assertEquals(1, taps)
    }

    @Test
    fun theSecondTapOfADoubleTapOnTheScrimStaysOutOfTheRoom() = runOnMainClock {
        var taps = 0
        room(onFreeTap = { taps++ })
        runOnIdle { menu.show() }
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeBy(FADE_UNDERWAY_MS)

        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeByFrame()
        assertEquals(0, taps)

        mainClock.advanceTimeBy(HEADER_HOLD_MS)
        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeBy(HEADER_HOLD_MS)
        assertEquals(1, taps)
    }

    @Test
    fun theSecondTapStaysOutOfTheRoomWithAnimationsOff() = runOnMainClock(effectContext = NoMotion) {
        var taps = 0
        room(onFreeTap = { taps++ })
        runOnIdle { menu.show() }
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeBy(FADE_UNDERWAY_MS)

        onNodeWithTag("free").performTouchInput { click() }
        mainClock.advanceTimeByFrame()

        assertEquals(0, taps)
    }

    @Test
    fun aTapBeforeTheRecreatedHoldMenuIsBackDoesNotReachTheRoom() = runOnMainClock {
        var taps = 0
        val activity = RecreatedActivity()
        room(onFreeTap = { taps++ }, activity = activity)
        onNodeWithTag("free").performMouseInput { rightClick() }
        waitForIdle()
        onNodeWithText("Hide").assertExists()

        activity.recreate(this) {
            mainClock.autoAdvance = false
            mainClock.advanceTimeByFrame()
            onNodeWithTag("free").performTouchInput { click() }
            mainClock.advanceTimeByFrame()
            onNodeWithTag("free").performTouchInput { click() }
            mainClock.autoAdvance = true
        }

        assertEquals(0, taps)
    }

    @Test
    fun rightClickOnTheCardOpensTheMenuWithoutWaiting() = runOnMainClock {
        room()
        onNodeWithTag("free").performMouseInput { rightClick() }
        waitForIdle()
        assertTrue(menu.open)
    }

    private fun ComposeUiTest.rightClickWhereTheClosedMenuStillShows(part: () -> SemanticsNodeInteraction) {
        friendAndOwnCards()
        onNodeWithTag("own").performMouseInput { rightClick(center) }
        waitForIdle()
        val card = onNodeWithTag("own").fetchSemanticsNode().boundsInRoot
        val at = part().fetchSemanticsNode().boundsInRoot.center
        assertTrue(at in card, "the press misses the part or the card")
        mainClock.autoAdvance = false
        runOnIdle { menu.dismiss() }
        mainClock.advanceTimeBy(FADE_UNDERWAY_MS)
        part().assertExists()

        onNodeWithTag("own").performMouseInput { rightClick(at - card.topLeft) }
        mainClock.advanceTimeByFrame()
    }

    @Test
    fun aRightClickWhereTheClosedFooterStillFadesOpensTheMenuAgain() = runOnMainClock {
        rightClickWhereTheClosedMenuStillShows { onNodeWithText("Hide") }

        assertTrue(menu.open)
    }

    @Test
    fun aRightClickWhereAClosedHandleStillFadesOpensTheMenuAgain() = runOnMainClock {
        rightClickWhereTheClosedMenuStillShows { onNodeWithContentDescription("Rename") }

        assertTrue(menu.open)
    }

    @Test
    fun aRightClickOnTheOpenFooterDoesNotReachTheCardUnderIt() = runOnMainClock {
        friendAndOwnCards()
        onNodeWithTag("own").performMouseInput { rightClick(center) }
        waitForIdle()
        val pressed = menu.pressAt
        val card = onNodeWithTag("own").fetchSemanticsNode().boundsInRoot.topLeft
        val footer = onNodeWithText("Hide").fetchSemanticsNode().boundsInRoot.center

        onNodeWithTag("own").performMouseInput { rightClick(footer - card) }
        waitForIdle()

        assertEquals(pressed, menu.pressAt)
    }

    @Test
    fun rightClickOnAClaimedAreaLeavesTheMenuClosed() = runOnMainClock {
        room()
        onNodeWithTag("claimed").performMouseInput { rightClick() }
        waitForIdle()
        assertFalse(menu.open)
    }

    private var renamedTo: String? = null

    private fun ComposeUiTest.cardBeingRenamed() {
        setContent {
            WithRunner {
                TileTime(now, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme {
                        val place = remember { NameField() }
                        Box(Modifier.fillMaxSize().endsRenameOnTouchOutside(place, LocalFocusManager.current)) {
                            val haptics = Haptics(null, LocalHapticFeedback.current)
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            Box(Modifier.size(300.dp, 200.dp).holdMenu(menu, haptics).testTag("card")) {
                                OwnName("Nika", renamable = true, place) { renamedTo = it }
                            }
                            HoldMenuOverlay(menu, status, onEditCard = {})
                        }
                    }
                }
            }
        }
        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Robin")
    }

    @Test
    fun aRightClickBesideTheNameBeingRenamedEndsTheRenameAndOpensOnlyTheHoldMenu() = runOnMainClock {
        cardBeingRenamed()
        onNodeWithTag("card").performMouseInput { rightClick(Offset(width - 10f, 10f)) }
        waitForIdle()
        assertTrue(menu.open)
        assertEquals("Robin", renamedTo)
        onNodeWithTag("own_name_field").assertDoesNotExist()
        onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun aRightClickInTheTextBeingRenamedOpensOnlyTheTextMenu() = runOnMainClock {
        cardBeingRenamed()
        onNodeWithTag("own_name_field").performMouseInput { rightClick(Offset(5f, center.y)) }
        waitForIdle()
        onNodeWithText("Copy").assertExists()
        assertFalse(menu.open)
        onNodeWithTag("own_name_field").assertExists()
        assertNull(renamedTo)
    }

    @Test
    fun leftClickOnTheCardLeavesTheMenuClosed() = runOnMainClock {
        room()
        onNodeWithTag("free").performMouseInput { click() }
        mainClock.advanceTimeBy(1000)
        assertFalse(menu.open)
    }

    @Test
    fun aTapNeverChargesTheHoldAndAHoldChargesBeforeTheMenuOpens() = runOnMainClock {
        room()
        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(100)
        assertNull(menu.chargingTarget)
        onNodeWithTag("free").performTouchInput { up() }
        mainClock.advanceTimeBy(1000)
        assertNull(menu.chargingTarget)

        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(300)
        assertEquals(HoldTarget.Own, menu.chargingTarget)
        assertFalse(menu.open)
    }

    private fun ComposeUiTest.twoFingerTargets(engine: HapticEngine? = null): Pair<Offset, Offset> {
        friendAndOwnCards(engine = engine)
        mainClock.autoAdvance = false
        val (onTheo, onOwn) = listOf("theo", "own").map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.center }
        return onTheo to onOwn
    }

    @Test
    fun aFingerLiftedFromOneCardLeavesTheRingOfTheHoldOnAnotherCard() = runOnMainClock {
        val (onTheo, onOwn) = twoFingerTargets()
        onRoot().performTouchInput { down(0, onTheo) }
        mainClock.advanceTimeBy(100)
        onRoot().performTouchInput { down(1, onOwn) }
        mainClock.advanceTimeBy(300)
        assertEquals(HoldTarget.Own, menu.chargingTarget)
        onRoot().performTouchInput { up(0) }
        mainClock.advanceTimeByFrame()
        assertEquals(HoldTarget.Own, menu.chargingTarget, "the finger lifted from Theo dropped the ring of the own card")
        assertTrue(menu.holding, "the finger lifted from Theo left the own card not held")
    }

    @Test
    fun theLaterFingerLiftedFromOneCardLeavesTheEarlierHoldItsRing() = runOnMainClock {
        val (onTheo, onOwn) = twoFingerTargets()
        onRoot().performTouchInput { down(0, onTheo) }
        mainClock.advanceTimeBy(100)
        onRoot().performTouchInput { down(1, onOwn) }
        mainClock.advanceTimeBy(300)
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeByFrame()
        assertEquals(theo, menu.chargingTarget, "the finger lifted from the own card dropped the ring of Theo")
        assertTrue(menu.holding, "the finger lifted from the own card left Theo not held")
    }

    @Test
    fun theEarlierFingerLiftedFromOneCardDoesNotCutTheVibrationOfTheHoldOnAnother() = runOnMainClock {
        assertVibrationOutlivesTheLift(lifted = 0, kept = 1)
    }

    @Test
    fun theLaterFingerLiftedFromOneCardDoesNotCutTheVibrationOfTheHoldOnAnother() = runOnMainClock {
        assertVibrationOutlivesTheLift(lifted = 1, kept = 0)
    }

    private fun ComposeUiTest.assertVibrationOutlivesTheLift(lifted: Int, kept: Int) {
        val motor = Motor()
        val (onTheo, onOwn) = twoFingerTargets(motor)
        onRoot().performTouchInput { down(0, onTheo) }
        mainClock.advanceTimeBy(100)
        onRoot().performTouchInput { down(1, onOwn) }
        mainClock.advanceTimeBy(300)
        onRoot().performTouchInput { up(lifted) }
        mainClock.advanceTimeByFrame()
        assertEquals(Haptic.HOLD_CHARGING, motor.playing, "the lifted finger cut the vibration of the card still held")
        onRoot().performTouchInput { up(kept) }
        mainClock.advanceTimeByFrame()
        assertNull(motor.playing, "the vibration went on with no finger left on a card")
    }

    @Test
    fun aTapOnAnotherCardAfterTheRingStartedKeepsTheRingAndTheUnseenFooter() = runOnMainClock {
        val (onTheo, onOwn) = twoFingerTargets()
        onRoot().performTouchInput { down(0, onTheo) }
        mainClock.advanceTimeBy(250)
        onRoot().performTouchInput { down(1, onOwn) }
        mainClock.advanceTimeBy(30)
        assertEquals(theo, menu.chargingTarget, "a finger landing on the own card dropped the ring of Theo")
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeByFrame()
        assertEquals(theo, menu.chargingTarget, "the tap on the own card dropped the ring of Theo")
        assertTrue(menu.preparing, "the tap on the own card dropped the footer composed for Theo")
        assertEquals(theo, menu.shownTarget)
    }

    @Test
    fun aTapOnAnotherCardBeforeTheRingStartsLeavesTheHoldItsRing() = runOnMainClock {
        val (onTheo, onOwn) = twoFingerTargets()
        onRoot().performTouchInput { down(0, onTheo) }
        mainClock.advanceTimeBy(50)
        onRoot().performTouchInput { down(1, onOwn) }
        mainClock.advanceTimeBy(30)
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeBy(220)
        assertEquals(theo, menu.chargingTarget, "the tap on the own card dropped the ring of Theo")
        assertTrue(menu.holding, "the tap on the own card left Theo not held")
    }

    @Test
    fun holdOnAClaimedAreaLeavesTheMenuClosed() = runOnMainClock {
        room()
        hold("claimed")
        assertFalse(menu.open)
    }

    @Test
    fun slidingToHideOpensTheDurationsAndATapHides() = runOnMainClock {
        room()
        hold("free")
        onNodeWithContentDescription("1 hour").assertDoesNotExist()
        releaseOver(onNodeWithText("Hide"))
        assertTrue(menu.open)
        assertEquals(HoldStep.HIDE, menu.step)
        onNodeWithContentDescription("1 hour").performClick()
        settled { status.ui.value.hidden != null }
        assertEquals(HiddenLine(note = null, until = now + 1.hours), status.ui.value.hidden)
        assertFalse(menu.open)
    }

    @Test
    fun releasingOutsideTheItemsKeepsTheMenuForTaps() = runOnMainClock {
        room()
        hold("free")
        releaseOver(null)
        assertTrue(menu.open)
        onNodeWithText("Hide").performClick()
        onNodeWithContentDescription("3 hours").performClick()
        settled { status.ui.value.hidden != null }
        assertEquals(HiddenLine(note = null, until = now + 3.hours), status.ui.value.hidden)
    }

    @Test
    fun theNoteGoesWithTheDurationPickedAfterIt() = runOnMainClock {
        room()
        menu.show(HoldStep.NOTE)
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("  in class ")
        onNodeWithContentDescription("15 minutes").performClick()
        settled { status.ui.value.hidden != null }
        assertEquals("in class", status.ui.value.hidden?.note)
    }

    @Test
    fun typingIntoARestoredNoteDoesNotLandBeforeIt() = runOnMainClock {
        room(hidden = Incognito(note = "in class", until = (now + 1.hours).wire()))
        settled { status.ui.value.hidden != null }
        menu.show(HoldStep.NOTE)
        waitForIdle()

        onNode(hasSetTextAction()).performTextInput(" till five")

        onNodeWithText("in class till five").assertExists()
    }

    @Test
    fun aCaretInTheMiddleOfTheNoteStaysThereWhenTheFieldIsRecreated() = runOnMainClock {
        var shown by mutableStateOf(true)
        var registry = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        setContent {
            if (shown) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    var note by rememberSaveable { mutableStateOf("in class") }
                    MaterialTheme { NoteField(note, { note = it }) {} }
                }
            }
        }
        onNode(hasSetTextAction()).performTextInputSelection(TextRange(2))

        val saved = registry.performSave()
        shown = false
        waitForIdle()
        registry = SaveableStateRegistry(restoredValues = saved, canBeSaved = { true })
        shown = true
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput(" the")

        onNodeWithText("in the class").assertExists()
    }

    @Test
    fun showingUpWhileHiddenClearsIncognito() = runOnMainClock {
        room(hidden = Incognito(note = "away", until = (now + 1.hours).wire()))
        hold("free")
        releaseOver(onNodeWithText("Show up"))
        settled { status.ui.value.hidden == null }
        assertNull(status.ui.value.hidden)
    }

    @Test
    fun theMenuOpensAtTheHeldCardWhileTheSameCardSitsOnANeighbourRoomPage() = runOnMainClock {
        setContent {
            TileTime(now, LocalRunner provides rememberRunner(rememberCoroutineScope()), *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        val scope = rememberCoroutineScope()
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Box(Modifier.fillMaxSize().clipToBounds()) {
                            Box(Modifier.padding(start = 40.dp, top = 40.dp).size(200.dp).testTag("card").holdMenu(menu, haptics))
                            Box(Modifier.offset(x = 4000.dp).size(200.dp).holdMenu(menu, haptics))
                        }
                        HoldMenuOverlay(menu, status) {}
                    }
                }
            }
        }
        hold("card")
        val card = onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        val item = menuRows()
        assertTrue(item.top > card.center.y && item.left < card.right, "menu item at $item, held card at $card")
    }

    private fun ComposeUiTest.menuRows(): Rect = listOf("Hide", "Edit card").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }.reduce { a, b ->
        Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }

    @Test
    fun aHoldAtAnEdgeOfTheWindowKeepsTheWholeMenuInsideIt() = runOnMainClock {
        setContent {
            TileTime(now, LocalRunner provides rememberRunner(rememberCoroutineScope()), *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        val scope = rememberCoroutineScope()
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Box(Modifier.fillMaxSize().testTag("card").holdMenu(menu, haptics))
                        HoldMenuOverlay(menu, status) {}
                    }
                }
            }
        }
        val window = onRoot().fetchSemanticsNode().boundsInRoot
        val corners = listOf(Offset(2f, 2f), Offset(window.width - 2f, 2f), Offset(2f, window.height - 2f), Offset(window.width - 2f, window.height - 2f))
        corners.forEach { corner ->
            onNodeWithTag("card").performTouchInput { down(corner) }
            mainClock.advanceTimeBy(1000)
            assertTrue(menu.open, "no menu for a hold at $corner")
            val rows = menuRows()
            val inside = Rect(Offset.Zero, window.size)
            assertTrue(rows.fitsIn(inside), "rows $rows leave the window $window for a hold at $corner")
            onNodeWithTag("card").performTouchInput { up() }
            runOnIdle { menu.dismiss() }
            mainClock.advanceTimeBy(SETTLED_MS)
        }
    }

    @Test
    fun everyDurationStaysInsideTheWindowForAHoldAtTheBottomEdge() = runOnMainClock {
        setContent {
            TileTime(now, LocalRunner provides rememberRunner(rememberCoroutineScope()), *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        val scope = rememberCoroutineScope()
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Box(Modifier.fillMaxSize().testTag("card").holdMenu(menu, haptics))
                        HoldMenuOverlay(menu, status) {}
                    }
                }
            }
        }
        val window = onRoot().fetchSemanticsNode().boundsInRoot
        listOf(Offset(2f, window.height - 2f), Offset(window.width - 2f, window.height - 2f)).forEach { corner ->
            onNodeWithTag("card").performTouchInput { down(corner) }
            mainClock.advanceTimeBy(1000)
            onNodeWithTag("card").performTouchInput { up() }
            onNodeWithText("Hide").performClick()
            mainClock.advanceTimeBy(SETTLED_MS)
            val inside = Rect(Offset.Zero, window.size)
            val cells = listOf("15 minutes", "1 hour", "3 hours", "Until morning", "No end")
            val bounds = cells.map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }
            bounds.forEach {
                assertTrue(it.fitsIn(inside), "a row at $it leaves the window $window for a hold at $corner")
            }
            runOnIdle { menu.dismiss() }
            mainClock.advanceTimeBy(SETTLED_MS)
        }
    }

    private fun ComposeUiTest.friendAndOwnCards(
        onSticker: (HoldTarget.Friend) -> Unit = {},
        reads: ReadLog = ReadLog(),
        friend: HoldTarget.Friend = theo,
        onChangePhoto: () -> Unit = {},
        onRename: () -> Unit = {},
        engine: HapticEngine? = null,
        probe: @Composable () -> Unit = {},
    ) {
        setContent {
            TileTime(
                now,
                LocalHaptics provides felt.haptics,
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
                *
                LocalCardAmbient providesWithMedia cards,
            ) {
                MaterialTheme {
                    CountingResources(reads) {
                        Box(Modifier.fillMaxSize()) {
                            val haptics = Haptics(engine, LocalHapticFeedback.current)
                            val scope = rememberCoroutineScope()
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            Column {
                                Box(Modifier.size(200.dp).testTag("theo").holdMenu(menu, haptics, friend))
                                val own = rememberHeldCard(menu)
                                Column(Modifier.size(200.dp).testTag("own").holdMenu(menu, haptics, card = own)) {
                                    Box(Modifier.size(48.dp).holdAnchor(own, HoldAnchor.AVATAR))
                                    Box(Modifier.size(120.dp, 24.dp).holdAnchor(own, HoldAnchor.NAME))
                                    Box(Modifier.size(120.dp, 24.dp).holdAnchor(own, HoldAnchor.LINE))
                                    Box(Modifier.fillMaxWidth().holdSlot(own, 8.dp))
                                }
                            }
                            HoldMenuOverlay(
                                menu,
                                status,
                                onSticker = onSticker,
                                warmup = reads::warmup,
                                onChangePhoto = onChangePhoto,
                                onRename = onRename,
                                onEditCard = {},
                            )
                            probe()
                        }
                    }
                }
            }
        }
    }

    private val theo = HoldTarget.Friend(Sample.theo, "Theo")

    @Test
    fun theHandlesOfACardScrolledHalfOutStayUnderTheBarAboveTheList() = runOnMainClock {
        setContent {
            WithRunner {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Column {
                            Box(Modifier.size(200.dp, 100.dp).background(Color.White).testTag("bar"))
                            val own = rememberHeldCard(menu)
                            val scroll = rememberScrollState(with(LocalDensity.current) { 56.dp.roundToPx() })
                            Box(Modifier.size(200.dp).verticalScroll(scroll)) {
                                Column(Modifier.size(200.dp, 400.dp).testTag("own").holdMenu(menu, haptics, card = own)) {
                                    Box(Modifier.size(48.dp).holdAnchor(own, HoldAnchor.AVATAR))
                                    Box(Modifier.size(120.dp, 24.dp).holdAnchor(own, HoldAnchor.NAME))
                                }
                            }
                        }
                        HoldMenuOverlay(menu, status, dims = false, onEditCard = {})
                    }
                }
            }
        }
        fun bar() = onNodeWithTag("bar").captureToImage().toPixelMap().buffer
        val rest = bar()
        onNodeWithTag("own").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1000)
        onNodeWithContentDescription("Rename").assertExists()
        assertContentEquals(rest, bar())
    }

    @Test
    fun aSlideOntoAHandleClippedAwayUnderTheBarChangesNoPhoto() = runOnMainClock {
        var photo = 0
        setContent {
            WithRunner {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Column {
                            Box(Modifier.size(200.dp, 100.dp).testTag("bar"))
                            val own = rememberHeldCard(menu)
                            val scroll = rememberScrollState(with(LocalDensity.current) { 56.dp.roundToPx() })
                            Box(Modifier.size(200.dp).verticalScroll(scroll)) {
                                Column(Modifier.size(200.dp, 400.dp).testTag("own").holdMenu(menu, haptics, card = own)) {
                                    Box(Modifier.size(48.dp).holdAnchor(own, HoldAnchor.AVATAR))
                                }
                            }
                        }
                        HoldMenuOverlay(menu, status, dims = false, onChangePhoto = { photo++ }, onEditCard = {})
                    }
                }
            }
        }
        val card = onNodeWithTag("own").fetchSemanticsNode()
        onNodeWithTag("own").performTouchInput { down(center) }
        mainClock.advanceTimeBy(1000)
        val clipped = card.positionInRoot + with(density) { Offset(24.dp.toPx(), 24.dp.toPx()) }
        onRoot().performTouchInput { moveTo(clipped) }
        waitForIdle()
        assertNull(menu.hovered)
        onRoot().performTouchInput { up() }
        waitForIdle()
        assertEquals(0, photo)
    }

    @Test
    fun imeDoneOnTheNoteFadingOutAfterBackClosesNothing() = runOnMainClock {
        room()
        runOnIdle { menu.show(HoldStep.NOTE) }
        mainClock.advanceTimeBy(SETTLED_MS)
        mainClock.autoAdvance = false
        runOnIdle { menu.back(hidden = false) }
        mainClock.advanceTimeBy(48)
        onNode(hasSetTextAction()).performImeAction()
        assertTrue(menu.open)
    }

    @Test
    fun aPencilFadingOutOnTheWayToTheDurationsRenamesNothing() = runOnMainClock {
        var rename = 0
        friendAndOwnCards(onRename = { rename++ })
        hold("own")
        onNodeWithTag("own").performTouchInput { up() }
        waitForIdle()
        mainClock.autoAdvance = false
        menu.pick(HoldItem.HideOptions)
        mainClock.advanceTimeBy(48)
        assertFalse(HoldItem.Rename in menu.targets)
        assertFalse(HoldItem.ChangePhoto in menu.targets)
        onNodeWithContentDescription("Rename").performClick()
        mainClock.advanceTimeByFrame()
        assertEquals(0, rename)
    }

    @Test
    fun aSlideTheSystemCancelsChoosesNothing() = runOnMainClock {
        var rename = 0
        friendAndOwnCards(onRename = { rename++ })
        hold("own")
        val card = onNodeWithTag("own").fetchSemanticsNode().boundsInRoot.topLeft
        val pencil = onNodeWithContentDescription("Rename").fetchSemanticsNode().boundsInRoot.center
        onNodeWithTag("own").performTouchInput { moveTo(pencil - card) }
        assertEquals(HoldItem.Rename, menu.hovered)
        cancelTouch(onNodeWithTag("own"))
        waitForIdle()
        assertEquals(0, rename)
        assertTrue(menu.open)
    }

    @Test
    fun aDurationFadingOutOnTheWayBackFromTheNoteHidesNothing() = runOnMainClock {
        friendAndOwnCards()
        hold("own")
        onNodeWithTag("own").performTouchInput { up() }
        menu.pick(HoldItem.HideOptions)
        waitForIdle()
        menu.pick(HoldItem.Note)
        mainClock.advanceTimeBy(SETTLED_MS)
        mainClock.autoAdvance = false
        menu.back(hidden = false)
        mainClock.advanceTimeBy(48)
        val hours = onAllNodesWithContentDescription("1 hour")
        var taps = 0
        fun onScreen() = hours.fetchSemanticsNodes().map { it.boundsInRoot }.filterNot { it.isEmpty }.sortedBy { it.top }
        while (onScreen().size == 2) {
            val fading = onScreen().last().center
            onRoot().performTouchInput { click(fading) }
            mainClock.advanceTimeByFrame()
            assertTrue(menu.open, "tap ${++taps} on the fading duration closed the menu")
        }
        assertTrue(taps > 1, "the durations did not fade for long enough to be tapped")
        assertEquals(HoldStep.HIDE, menu.step)
    }

    @Test
    fun aHoldOnTheOwnCardOffersChangePhotoOnTheAvatarAndRenameAtTheName() = runOnMainClock {
        var photo = 0
        var rename = 0
        friendAndOwnCards(onChangePhoto = { photo++ }, onRename = { rename++ })
        hold("own")
        onNodeWithText("Edit card").assertExists()
        onNodeWithContentDescription("Change photo").performClick()
        assertEquals(1, photo)
        assertFalse(menu.open)
        hold("own")
        onNodeWithContentDescription("Rename").performClick()
        assertEquals(1, rename)
        assertEquals(listOf(Haptic.MENU_PICKED, Haptic.MENU_PICKED), felt.played)
        assertEquals(1, photo)
        hold("theo")
        onNodeWithContentDescription("Change photo").assertDoesNotExist()
        onNodeWithContentDescription("Rename").assertDoesNotExist()
    }

    @Test
    fun aHoldOnTheOwnNameLeavesNoHighlightBehindIt() = runOnMainClock {
        setContent {
            WithRunner {
                MaterialTheme {
                    CompositionLocalProvider(LocalIndication provides StateLayerIndication) {
                        Box(Modifier.fillMaxSize()) {
                            val haptics = Haptics(null, LocalHapticFeedback.current)
                            status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                            Box(Modifier.size(200.dp).holdMenu(menu, haptics).padding(40.dp)) {
                                OwnName("Nika", renamable = false) {}
                            }
                            HoldMenuOverlay(menu, status, onEditCard = {})
                        }
                    }
                }
            }
        }
        val name = onNodeWithTag("own_name")
        fun behindTheName() = name.captureToImage().toPixelMap()[1, 1]
        val rest = behindTheName()
        name.performMouseInput {
            moveTo(center)
            press()
        }
        val held = List(8) {
            mainClock.advanceTimeBy(125)
            behindTheName()
        }
        assertTrue(menu.open)
        name.performMouseInput { release() }
        waitForIdle()
        mainClock.advanceTimeBy(1000)
        assertEquals(List(9) { rest }, held + behindTheName())
    }

    @Test
    fun aHoldOnTheAvatarLiftedWithoutSlidingKeepsTheMenuAndChangesNoPhoto() = runOnMainClock {
        var photo = 0
        friendAndOwnCards(onChangePhoto = { photo++ })
        val onAvatar = with(density) { Offset(24.dp.toPx(), 24.dp.toPx()) }
        onNodeWithTag("own").performTouchInput { down(onAvatar) }
        mainClock.advanceTimeBy(1000)
        onNodeWithTag("own").performTouchInput { up() }
        waitForIdle()
        assertTrue(menu.open)
        assertEquals(0, photo)
    }

    @Test
    fun aHiddenOwnCardOffersNeitherPhotoNorRenameOnlyShowingUpAndTheNote() = runOnMainClock {
        runBlocking { agent.editAccount(null) { it.copy(incognito = Incognito()) } }
        friendAndOwnCards()
        settled { status.ui.value.hidden != null }
        hold("own")
        onNodeWithText("Show up").assertExists()
        onNodeWithContentDescription("With a note…").assertExists()
        onNodeWithContentDescription("Change photo").assertDoesNotExist()
        onNodeWithContentDescription("Rename").assertDoesNotExist()
        onNodeWithText("Hide").assertDoesNotExist()
    }

    @Test
    fun aStillHoldOnAFriendsCardOffersASticker() = runOnMainClock {
        var picked: HoldTarget.Friend? = null
        friendAndOwnCards(onSticker = { picked = it })
        hold("theo")
        assertTrue(menu.open)
        onNodeWithText("Sticker").performClick()
        assertEquals(theo, picked)
        onNodeWithText("Hide").assertDoesNotExist()
    }

    @Test
    fun aSlideOntoTheDisabledStickerRowOfAFullFriendLightsNothingAndTheLiftLeavesTheMenuOpen() = runOnMainClock {
        var picked: HoldTarget.Friend? = null
        friendAndOwnCards(onSticker = { picked = it }, friend = theo.copy(stickers = STICKERS_PER_ROOM))
        hold("theo")
        val card = onNodeWithTag("theo").fetchSemanticsNode().boundsInRoot.topLeft
        val row = onNodeWithText("No room for another sticker").fetchSemanticsNode().boundsInRoot.center - card
        onNodeWithTag("theo").performTouchInput { moveTo(row) }
        waitForIdle()
        assertNull(menu.hovered)
        onNodeWithTag("theo").performTouchInput { up() }
        waitForIdle()
        assertTrue(menu.open)
        assertNull(picked)
    }

    @Test
    fun theMenuOnAFriendReadsTheStickerStringsOffTheMainThreadBeforeTheTrayNeedsThem() = runOnMainClock {
        coldResources()
        val reads = ReadLog()
        var tray by mutableStateOf(false)
        val warmed = reads.warmups.get()
        friendAndOwnCards(reads = reads) {
            if (tray) PaperNames.values.forEach { Text(stringResource(it)) }
        }
        hold("theo")
        waitUntil(timeoutMillis = WARMUP_WAIT_MS) { reads.warmups.get() > warmed }
        reads.clear()
        tray = true
        mainClock.advanceTimeBy(100)
        assertEquals(emptyList(), reads.toList(), "the tray read its paper names itself")
    }

    @Test
    fun aHoldThatMovesBeforeTheMenuOpensLeavesItClosed() = runOnMainClock {
        friendAndOwnCards()
        onNodeWithTag("theo").performTouchInput { down(center) }
        mainClock.advanceTimeBy(300)
        onNodeWithTag("theo").performTouchInput { moveBy(Offset(0f, 60f)) }
        mainClock.advanceTimeBy(1000)
        assertFalse(menu.open)
    }

    private fun ComposeUiTest.pixels() = onRoot().captureToImage().toPixelMap().buffer

    @Test
    fun theBodyIsMountedBeforeTheRevealMoves() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        val closed = pixels()
        runOnIdle { menu.show() }
        mainClock.advanceTimeByFrame()
        onNodeWithText("Hide").assertExists()
        assertTrue(pixels().contentEquals(closed), "the first frame of the open already draws the menu or the scrim")
        mainClock.advanceTimeBy(600)
        assertFalse(pixels().contentEquals(closed))
    }

    @Test
    fun theRevealAt60HzSpreadsOverSeveralFramesAndDoesNotSkipItsStart() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        val closed = pixels()
        runOnIdle { menu.show() }
        val frames = List(40) {
            mainClock.advanceTimeBy(16L)
            pixels()
        }
        val end = frames.last()
        fun distance(from: IntArray): Long {
            var sum = 0L
            for (i in end.indices) {
                val a = end[i]
                val b = from[i]
                sum += abs((a and 0xFF) - (b and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) + abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF))
            }
            return sum
        }
        val total = distance(closed)
        val shown = (listOf(closed) + frames).map { 1 - distance(it).toDouble() / total }
        val steps = shown.zipWithNext { a, b -> b - a }
        assertTrue(steps.first { it > 0.0 } <= REVEAL_FIRST_STEP, "the reveal starts with a step of ${steps.first { it > 0.0 }} of the move at 60 Hz: $shown")
        assertTrue(steps.max() <= REVEAL_MAX_STEP, "a 60 Hz frame of the reveal moves ${steps.max()} of the move: $shown")
    }

    @Test
    fun theBodyStaysMountedUntilTheCloseHasRun() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        runOnIdle { menu.show() }
        mainClock.advanceTimeBy(600)
        runOnIdle { menu.dismiss() }
        mainClock.advanceTimeBy(48)
        onNodeWithText("Hide").assertExists()
        mainClock.advanceTimeBy(1000)
        onNodeWithText("Hide").assertDoesNotExist()
    }

    @OptIn(InternalComposeTracingApi::class)
    private fun ComposeUiTest.menuRowsComposedWhile(advanceMs: Long): Int {
        val rows = CardRuns("app.fresence.ui.room.Slab")
        Composer.setTracer(rows)
        try {
            mainClock.advanceTimeBy(advanceMs)
        } finally {
            Composer.setTracer(null)
        }
        return rows.count
    }

    @Test
    fun theBodyIsComposedWhileTheHoldChargesAndNothingOfItShowsOrAnswersTaps() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        val closed = pixels()
        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(100)
        assertTrue(menuRowsComposedWhile(200) > 0, "the charging hold composed no menu row, so the open frame has to")
        assertFalse(menu.open, "the hold is still charging")
        assertTrue(onAllNodesWithText("Hide").fetchSemanticsNodes().isEmpty(), "the unopened body is in the accessibility tree")
        assertTrue(pixels().contentEquals(closed), "the charging hold already draws the menu or the scrim")
    }

    @Test
    fun theOpenFrameComposesNoMenuRowBecauseTheChargeComposedThemAlready() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(300)
        val composed = menuRowsComposedWhile(400)
        assertTrue(menu.open)
        assertEquals(0, composed, "the open composed a button of the menu body")
    }

    @Test
    fun aHoldLiftedBeforeItOpensLeavesTheMenuClosedAndTheNextHoldComposesTheBodyAgain() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(300)
        onNodeWithTag("card").performTouchInput { up() }
        mainClock.advanceTimeBy(600)
        assertFalse(menu.open)
        mainClock.advanceTimeBy(100)
        onNodeWithTag("free").performTouchInput { down(center) }
        mainClock.advanceTimeBy(100)
        assertTrue(menuRowsComposedWhile(200) > 0, "the second hold did not compose the body again")
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun openingTheMenuRecomposesNoCardButTheHeldOne() = runOnMainClock {
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, HoldPlatform, actions, computer = false, clock = clock)
        }
        mainClock.advanceTimeBy(20_000)
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithText("Nika").performTouchInput { down(center) }
        mainClock.advanceTimeBy(48)
        val rings = CardRuns("app.fresence.ui.room.holdRing")
        Composer.setTracer(rings)
        try {
            mainClock.advanceTimeBy(800)
        } finally {
            Composer.setTracer(null)
        }
        onNodeWithText("Hide").assertExists()
        assertTrue(rings.count <= 1, "the open recomposed ${rings.count} cards")
    }

    @OptIn(InternalComposeTracingApi::class, InternalComposeUiApi::class)
    private fun ComposeUiTest.shellWithCards() {
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            CompositionLocalProvider(LocalSystemTheme provides SystemTheme.Light) {
                TestShell(state, HoldPlatform, actions, computer = false, clock = clock)
            }
        }
        mainClock.advanceTimeBy(20_000)
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.nameWidth(name: String) = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot.width

    private fun ComposeUiTest.nameLeft(name: String) = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot.left

    @Test
    fun noCardMovesWhileOneIsHeldAndTheMenuIsOpen() = runOnMainClock {
        shellWithCards()
        val names = listOf("Nika", "Theo", "Ilya")
        val rest = names.associateWith { nameLeft(it) to nameWidth(it) }
        onAllNodesWithText("Nika").onFirst().performTouchInput { down(center) }
        mainClock.advanceTimeBy(1500)
        onNodeWithText("Hide").assertExists()
        names.forEach { assertEquals(rest.getValue(it), nameLeft(it) to nameWidth(it), "$it moved while Nika was held and the menu open") }
    }

    @Test
    fun aHeldCardKeepsItsSizeThroughTheHoldAndWhileTheMenuIsOpen() = runOnMainClock {
        runBlocking { agent.deleteOwnPosts() }
        shellWithCards()
        val rest = nameLeft("Nika")
        onAllNodesWithContentDescription("Details").onFirst().performTouchInput { down(Offset(center.x - PRESS_OFFSET_PX, center.y)) }
        val lefts = mutableListOf<Float>()
        repeat(HOLD_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            lefts += nameLeft("Nika")
        }
        onNodeWithText("Hide").assertExists()
        val movedAt = lefts.indexOfFirst { abs(it - rest) > 0.01f }.let { if (it == -1) null else (it + 1) * FRAME_MS }
        assertTrue(movedAt == null, "the held card moved at $movedAt ms: $lefts")
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun startingAHoldRecomposesNoOtherCard() = runOnMainClock {
        shellWithCards()
        onAllNodesWithText("Nika").onFirst().performTouchInput { down(center) }
        val cards = CardRuns()
        Composer.setTracer(cards)
        try {
            mainClock.advanceTimeBy(1500)
        } finally {
            Composer.setTracer(null)
        }
        onNodeWithText("Hide").assertExists()
        assertTrue(cards.count <= 1, "the hold recomposed ${cards.count} cards")
    }

    @Test
    fun atScaleZeroTheMenuOpensAndClosesInOneFrame() = runOnMainClock(effectContext = NoMotion) {
        room()
        mainClock.autoAdvance = false
        val closed = pixels()
        runOnIdle { menu.show() }
        mainClock.advanceTimeBy(48)
        assertFalse(pixels().contentEquals(closed))
        runOnIdle { menu.dismiss() }
        mainClock.advanceTimeBy(48)
        onNodeWithText("Hide").assertDoesNotExist()
    }

    @Test
    fun theScrimOfTheOpenMenuKeepsAHoleForItsCard() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        runOnIdle { menu.show() }
        mainClock.advanceTimeBy(600)
        val center = onNodeWithTag("free").fetchSemanticsNode().boundsInRoot.center
        val pixels = onRoot().captureToImage().toPixelMap()
        val open = pixels[center.x.toInt(), center.y.toInt()]
        val scrim = pixels[pixels.width - 2, pixels.height - 2]
        assertNotEquals(scrim, open, "the open menu has no hole for its card")
    }

    private fun ComposeUiTest.cornerAlpha() = onRoot().captureToImage().toPixelMap().let { it[it.width - 2, it.height - 2].alpha }

    @Test
    fun aMenuWithoutADimDrawsNoScrimAtAnyFrame() = runOnMainClock {
        room(dims = false)
        mainClock.autoAdvance = false
        runOnIdle { menu.show() }
        repeat(SCRIM_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertEquals(0f, cornerAlpha(), "a menu without a dim darkens the window at frame $it")
        }
        assertTrue(menu.open)
    }

    @Test
    fun theScrimFadesInOverSeveralFramesInsteadOfSnapping() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        runOnIdle { menu.show() }
        val alphas = List(SCRIM_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            cornerAlpha()
        }
        assertTrue(alphas.last() > 0.5f, "the scrim never came: $alphas")
        val steps = alphas.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it >= -0.001f }, "the scrim flickers: $alphas")
        assertTrue(steps.max() < alphas.last() * 0.6f, "the scrim snaps in one frame: $alphas")
    }

    @Test
    fun theScrimFadesOutOverSeveralFramesInsteadOfSnapping() = runOnMainClock {
        room()
        mainClock.autoAdvance = false
        runOnIdle { menu.show() }
        mainClock.advanceTimeBy(600)
        runOnIdle { menu.dismiss() }
        val alphas = List(SCRIM_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            cornerAlpha()
        }
        val full = SCRIM_ALPHA_FULL
        val steps = alphas.zipWithNext { a, b -> a - b }
        assertTrue(alphas.last() < 0.05f, "the scrim stays: $alphas")
        assertTrue(steps.max() < full * 0.6f, "the scrim snaps off in one frame: $alphas")
    }

    // The lowest row drawn in the footer's accent, counted from the held card's bottom edge: positive is past it.
    private fun ComposeUiTest.accentFromCardBottom(): Int {
        val card = checkNotNull(menu.card).boundsInRoot()
        val pixels = onRoot().captureToImage().toPixelMap()
        val from = ceil(card.bottom).toInt() + 1
        val lowest = (minOf(pixels.height, from + PAST_CARD_PX) - 1 downTo card.top.toInt()).firstOrNull { y ->
            (card.left.toInt() until card.right.toInt()).any { x -> pixels[x, y].let { it.red - it.green > ACCENT && it.blue - it.green > ACCENT } }
        }
        return (lowest ?: card.top.toInt()) - from + 1
    }

    private fun ComposeUiTest.footerFramesPastTheCard(held: PersonUi): List<String> {
        val past = mutableListOf<String>()
        fun frames(phase: String) = repeat(REVEAL_FRAMES) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            val reveal = menu.motion?.value ?: 0f
            val rows = if (reveal > 0f) accentFromCardBottom() else 0
            if (rows > 0) past += "$phase frame $frame at $reveal: ${rows}px"
        }
        mainClock.autoAdvance = false
        val name = onAllNodesWithText(held.card.name.value).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(name.left, name.center.y)) }
        frames("open")
        assertTrue(menu.open)
        assertTrue(accentFromCardBottom() >= -DOCKED_DEPTH, "no footer docked at the card's bottom")
        onRoot().performTouchInput { up() }
        runOnIdle { menu.dismiss() }
        frames("close")
        return past
    }

    @Test
    fun theDockedFooterNeverLeavesTheOwnCardWhileTheMenuOpensAndCloses() = runSkikoOnMainClock(size = TWO_CARDS) {
        val own = roomCards(accent = Color.Magenta) {}.first { it.me }
        assertEquals(emptyList(), footerFramesPastTheCard(own))
    }

    @Test
    fun aHeldFriendsCardStaysWhereAndAsItWasBeforeTheStickerButton() = runSkikoOnMainClock(size = TWO_CARDS) {
        val friend = roomCards {}.first { !it.me }
        fun cardAndChevrons() = cardOf(friend.card.name.value) to
            onAllNodesWithContentDescription("Details").fetchSemanticsNodes().map { it.boundsInRoot }
        val rest = cardAndChevrons()
        val seen = mutableListOf(rest)
        fun frames() = repeat(REVEAL_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            seen += cardAndChevrons()
        }
        mainClock.autoAdvance = false
        onRoot().performTouchInput { down(rest.first.centerLeft) }
        frames()
        onNodeWithText("Sticker").assertIsDisplayed()
        assertEquals(1f, menu.reveal, 0.01f)
        onRoot().performTouchInput { up() }
        runOnIdle { menu.dismiss() }
        frames()
        assertEquals(listOf(rest), seen.distinct(), "the card moved, grew or folded its chevron for the sticker button")
    }

    private fun ComposeUiTest.rightClickInTheHeaderOfAnExpandedCard(name: String) {
        val header = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot
        onAllNodesWithText(name).onFirst().performTouchInput { click() }
        mainClock.advanceTimeBy(SETTLED_MS)
        mainClock.autoAdvance = false
        onRoot().performMouseInput { rightClick(Offset(header.left, header.center.y)) }
        assertTrue(menu.open)
    }

    private fun ComposeUiTest.assertTheHeldCardOnlyLifts(rest: Pair<Int, List<Float>>, row: SemanticsNodeInteraction) {
        val seen = List(REVEAL_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            heldSizeAndChevron()
        }
        val card = checkNotNull(menu.card).boundsInRoot()
        val footer = row.fetchSemanticsNode().boundsInRoot
        assertTrue(footer.bottom < card.bottom - DOCKED_DEPTH * 2, "the footer at $footer does not float over the card $card")
        assertEquals(listOf(rest), seen.distinct(), "the card opened a slot or folded its chevron for a footer that floats")
    }

    private fun ComposeUiTest.heldSizeAndChevron(): Pair<Int, List<Float>> {
        val card = checkNotNull(menu.card)
        val bounds = card.boundsInRoot()
        val chevrons = onAllNodesWithContentDescription("Details").fetchSemanticsNodes().map { it.boundsInRoot }
        return card.size.height to chevrons.filter { bounds.contains(it.center) }.map { it.height }
    }

    @Test
    fun aTallOwnCardKeepsItsHeightAndChevronUnderAFloatingFooter() = runSkikoOnMainClock(size = TWO_CARDS) {
        val own = roomCards {}.first { it.me }
        rightClickInTheHeaderOfAnExpandedCard(own.card.name.value)
        val rest = heldSizeAndChevron()
        assertTheHeldCardOnlyLifts(rest, onNodeWithText("Hide"))
        val notes = runBlocking { checkNotNull(checkNotNull(menu.holder).notesCopy).toImageBitmap() }.toPixelMap()
        assertTrue(notes.buffer.any { it ushr 24 > 0 }, "the notes stepped aside for a footer that floats")
        mainClock.autoAdvance = true
        onNodeWithText("Hide").performClick()
        mainClock.advanceTimeBy(SETTLED_MS)
        mainClock.autoAdvance = false
        assertTheHeldCardOnlyLifts(rest, onNodeWithContentDescription("1 hour"))
    }

    @Test
    fun aTallFriendsCardKeepsItsHeightAndChevronUnderAFloatingFooter() = runSkikoOnMainClock(size = TWO_CARDS) {
        val friend = roomCards {}.first { !it.me }
        rightClickInTheHeaderOfAnExpandedCard(friend.card.name.value)
        assertTheHeldCardOnlyLifts(heldSizeAndChevron(), onNodeWithText("Sticker"))
    }

    // Pixels under the held card's bottom edge, where its notes hang, that are dimmed less than the bare screen.
    private fun ComposeUiTest.litUnderTheCard(): Int {
        val card = checkNotNull(menu.card).boundsInRoot()
        val pixels = onRoot().captureToImage().toPixelMap()
        val scrim = pixels[pixels.width - 2, pixels.height - 2].alpha
        val below = ceil(card.bottom).toInt() + 1
        return (below until below + NOTES_BELOW_PX).sumOf { y ->
            (card.left.toInt() until card.right.toInt()).count { x -> pixels[x, y].alpha < scrim - ALPHA_NOISE }
        }
    }

    @Test
    fun theHiddenStickersOfTheHeldOwnCardLeaveNoHoleInTheScrim() = runSkikoOnMainClock(size = TWO_CARDS) {
        val own = roomCards {}.first { it.me }
        assertTrue(own.stickers.isNotEmpty())
        val lit = mutableListOf<String>()
        fun frames(phase: String) = repeat(REVEAL_FRAMES) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            val pixels = if ((menu.motion?.value ?: 0f) > 0f) litUnderTheCard() else 0
            if (pixels > 0) lit += "$phase frame $frame: ${pixels}px"
        }
        mainClock.autoAdvance = false
        val name = onAllNodesWithText(own.card.name.value).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(name.left, name.center.y)) }
        frames("open")
        assertTrue(menu.open)
        onRoot().performTouchInput { up() }
        runOnIdle { menu.dismiss() }
        frames("close")
        assertEquals(emptyList(), lit)
    }

    // The held card without the four corners its rounded shape leaves to the screen.
    private fun ComposeUiTest.heldCardPixels(): List<Color> {
        val card = checkNotNull(menu.card).boundsInRoot()
        val pixels = onRoot().captureToImage().toPixelMap()
        val corner = 28
        return (card.top.toInt() until card.bottom.toInt()).flatMap { y ->
            val inset = if (y < card.top + corner || y >= card.bottom - corner) corner else 1
            (card.left.toInt() + inset until card.right.toInt() - inset).map { x -> pixels[x, y] }
        }
    }

    private fun List<Color>.differingFrom(other: List<Color>) = if (size != other.size) maxOf(size, other.size) else indices.count { this[it] != other[it] }

    private fun ComposeUiTest.notesOverTheCard(): List<Color> {
        val notes = checkNotNull(menu.holder?.notesPlace).bounds
        val card = checkNotNull(menu.card).boundsInRoot()
        val pixels = onRoot().captureToImage().toPixelMap()
        val shape = RoundRect(card.deflate(1f), CornerRadius(27f))
        return (notes.top.toInt() until card.bottom.toInt()).flatMap { y ->
            (notes.left.toInt() until notes.right.toInt()).map { x ->
                if (shape.contains(Offset(x + 0.5f, y + 0.5f))) pixels[x, y] else Color.Transparent
            }
        }
    }

    @Test
    fun aButtonLyingOverTheHeldCardIsNotSeenWhileTheMenuIsOpen() = runSkikoOnMainClock(size = TALL_ROOM) {
        var covered by mutableStateOf(false)
        val friend = roomCards(floating = { Box(Modifier.matchParentSize().drawBehind { if (covered) drawRect(Color.Magenta) }) }) {}
            .first { !it.me && it.stickers.isNotEmpty() }
        holdFriend(friend.card.name.value)
        waitForIdle()
        val clear = heldCardPixels()

        covered = true
        waitForIdle()

        assertEquals(0, heldCardPixels().differingFrom(clear), "what lies over the held card shows on it")
    }

    @Test
    fun theNotesOfTheHeldFriendCardStayOnTopOfIt() = runSkikoOnMainClock(size = TALL_ROOM) {
        val friend = roomCards {}.first { !it.me && it.stickers.isNotEmpty() }
        holdFriend(friend.card.name.value)
        waitForIdle()
        val held = notesOverTheCard()

        runOnIdle { menu.dismiss() }
        waitForIdle()

        val rest = notesOverTheCard()
        assertEquals(held.size, rest.size)
        val gone = held.indices.count { i ->
            val (a, b) = held[i] to rest[i]
            maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > NOTE_EDGE_NOISE
        }
        assertEquals(0, gone, "the notes over the held card are not as at rest")
    }

    @Test
    fun theCopyOfTheHeldCardFollowsATileThatMoves() = runSkikoOnMainClock(size = TALL_ROOM) {
        var covered by mutableStateOf(false)
        val ticker = mutableStateOf(now)
        val friend = roomCards(ticker = ticker, floating = { Box(Modifier.matchParentSize().drawBehind { if (covered) drawRect(Color.Magenta) }) }) {}
            .first { !it.me }
        holdFriend(friend.card.name.value)
        covered = true
        waitForIdle()
        val before = heldCardPixels()

        ticker.value = now + 3.hours
        waitForIdle()

        assertTrue(heldCardPixels().differingFrom(before) > 0, "the copy shows the card as it was before the time moved")
    }

    @Test
    fun thePageBesideTheNotesOfAHeldFriendCardIsDimmed() = runSkikoOnMainClock(size = TALL_ROOM) {
        val friend = roomCards {}.first { !it.me && it.stickers.isNotEmpty() }
        holdFriend(friend.card.name.value)
        waitForIdle()

        assertEquals(0, litUnderTheCard(), "a box around the notes is left undimmed")
    }

    @Test
    fun theNotesBelowAHeldFriendCardStayBrightWhileThePageDims() = runSkikoOnMainClock(size = TALL_ROOM) {
        val friend = roomCards {}.first { !it.me && it.stickers.isNotEmpty() }
        mainClock.autoAdvance = false
        val name = onAllNodesWithText(friend.card.name.value).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(name.left, name.center.y)) }
        val opening = List(REVEAL_FRAMES) { dimmedNotePixels() }
        onRoot().performTouchInput { up() }
        assertTrue(menu.open, "the friend card is not held")
        runOnUiThread { menu.dismiss() }
        val closing = List(REVEAL_FRAMES) { dimmedNotePixels() }

        assertTrue(opening.any { it != null } && closing.any { it != null }, "no note pixel below the card was looked at")
        assertEquals(0, (opening + closing).filterNotNull().max(), "note pixels dimmed with the page, by frame: $opening, then $closing")
    }

    private fun ComposeUiTest.dimmedNotePixels(): Int? {
        mainClock.advanceTimeBy(FRAME_MS)
        val held = menu.holder ?: return null
        val copy = held.notesCopy?.takeIf { menu.reveal > 0f } ?: return null
        val at = checkNotNull(held.notesPlace).origin
        val notes = runBlocking { copy.toImageBitmap() }.toPixelMap()
        val screen = onRoot().captureToImage().toPixelMap()
        val bottom = menu.cardBounds.bottom + 1
        val left = at.x.roundToInt()
        val top = at.y.roundToInt()
        val darker = (0 until notes.height).filter { top + it > bottom && top + it < screen.height }.flatMap { y ->
            (0 until notes.width).filter { x -> left + x in 0 until screen.width && notes[x, y].alpha == 1f }
                .map { x -> notes[x, y].luminance() - screen[left + x, top + y].luminance() }
        }
        return darker.takeIf { it.isNotEmpty() }?.count { it > DIMMED }
    }

    @Test
    fun theNotesOfTheHeldOwnCardStillFadeOutInTheirCopy() = runSkikoOnMainClock(size = TWO_CARDS) {
        val own = roomCards {}.first { it.me }
        assertTrue(own.stickers.isNotEmpty())
        mainClock.autoAdvance = false
        val name = onAllNodesWithText(own.card.name.value).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(name.left, name.center.y)) }

        val strongest = buildList {
            repeat(REVEAL_FRAMES) {
                mainClock.advanceTimeBy(FRAME_MS)
                if (menu.open) {
                    val copy = checkNotNull(checkNotNull(menu.holder).notesCopy)
                    val pixels = runBlocking { copy.toImageBitmap() }.toPixelMap()
                    add(pixels.buffer.maxOf { it ushr 24 })
                }
            }
        }

        assertEquals(0, strongest.last(), "the notes stay on the held own card: $strongest")
        assertTrue(strongest.any { it in 30..225 }, "the notes go in one frame: $strongest")
    }

    private fun ComposeUiTest.roomCards(
        accent: Color? = null,
        keyboard: SlidingKeyboard? = null,
        ticker: MutableState<Instant> = mutableStateOf(now),
        floating: @Composable BoxScope.() -> Unit = {},
        onSticker: (HoldTarget.Friend) -> Unit,
    ): List<PersonUi> {
        val room = checkNotNull(roomUi(agent.model.value, Sample.friends, now))
        val confined = Dispatchers.Default.limitedParallelism(1)
        val files = MediaFiles(agent, CoroutineScope(SupervisorJob() + confined))
        val posts = agent.model.value.media.items.values.flatten().map { it.ref.id }
        runBlocking(confined) { files.show("card", posts.toSet()) }
        waitUntil(timeoutMillis = MEDIA_WAIT_MS) { posts.all { files.file(it.bytes.hex()) != null } }
        setContent {
            MaterialTheme(accent?.let { lightColorScheme(primary = it) } ?: MaterialTheme.colorScheme) {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                TileTime(
                    ticker,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(ticker),
                    LocalKeyboardInsets provides keyboard?.insets,
                    *LocalCardAmbient providesWithMedia cards,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        RoomCards(room, onUpdate = {}, onLeave = {}, Modifier.width(ROOM_WIDTH), hold = menu, media = files)
                        floating()
                        HoldMenuOverlay(menu, status, onSticker = onSticker, onEditCard = {})
                    }
                }
            }
        }
        waitForIdle()
        return room.cards.filterIsInstance<PersonUi>()
    }

    private fun ComposeUiTest.pressInHeader(name: String, across: Float) {
        val top = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot.top
        val at = with(density) { Offset(ROOM_WIDTH.toPx() * across, top + HEADER_DEPTH.toPx()) }
        onRoot().performTouchInput { down(at) }
        repeat((HEADER_HOLD_MS / JITTER_EVERY_MS).toInt()) { step ->
            mainClock.advanceTimeBy(JITTER_EVERY_MS)
            onRoot().performTouchInput { moveTo(at + Offset(if (step % 2 == 0) 1f else -1f, 0f)) }
        }
    }

    private fun ComposeUiTest.holdInHeader(name: String, across: Float): Boolean {
        pressInHeader(name, across)
        val opened = menu.open
        onRoot().performTouchInput { up() }
        waitForIdle()
        menu.dismiss()
        waitForIdle()
        return opened
    }

    @Test
    fun aStillHoldOnTheHeaderOfAnOfflineFriendWithDetailOffersASticker() = runSkikoOnMainClock(size = TALL_ROOM) {
        var picked: HoldTarget.Friend? = null
        roomCards { picked = it }
        pressInHeader("Ilya", 0.77f)
        assertTrue(menu.open)
        onNodeWithText("Sticker").performClick()
        assertEquals(Sample.ilya, picked?.account)
    }

    @Test
    fun aStillHoldOnTheHeaderOfIlyaInTheShellOffersASticker() = runSkikoOnMainClock(size = Size(411f, 891f)) {
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, HoldPlatform, actions, computer = false, clock = clock)
        }
        waitForIdle()
        onAllNodesWithText("Ilya").onFirst().performScrollTo()
        waitForIdle()
        val card = onAllNodesWithText("Ilya").onFirst().fetchSemanticsNode().boundsInRoot
        val at = Offset(card.left + card.width * 0.77f, card.top + 30f)
        onRoot().performTouchInput { down(at) }
        mainClock.advanceTimeBy(HEADER_HOLD_MS)
        onNodeWithText("Sticker").assertExists()
    }

    private var window by mutableStateOf(PORTRAIT)

    private fun ComposeUiTest.recreatableHome(): RecreatedActivity {
        val activity = RecreatedActivity()
        setContent {
            Box(Modifier.requiredSize(window)) {
                activity.Content {
                    val actions = rememberCoroutineScope()
                    val state = remember { AppState(agent, "test", actions) {} }
                    TestShell(state, remember { CountingPlatform() }, actions, computer = false, clock = clock)
                }
            }
        }
        waitForIdle()
        return activity
    }

    private fun runRecreation(block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock(size = ROTATING_SCREEN) { block() }

    private fun ComposeUiTest.nameIcons() =
        onAllNodesWithContentDescription("Change name", useUnmergedTree = true).fetchSemanticsNodes().count { !it.boundsInRoot.isEmpty }

    @Test
    fun aHeldOwnCardWithTheGeneratedNameShowsOnlyTheHandlesPencil() = runOnMainClock {
        runBlocking { agent.editConfig { it.copy(generated_name = "Nika") } }
        shellWithCards()
        assertEquals(1, nameIcons())
        val rest = nameLeft("Nika")
        onAllNodesWithText("Nika").onFirst().performTouchInput { down(center) }
        val lefts = mutableListOf<Float>()
        fun frames() = repeat(HOLD_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            lefts += nameLeft("Nika")
        }
        frames()
        frames()
        onNodeWithContentDescription("Rename").assertExists()
        assertEquals(0, nameIcons(), "the name keeps its own pencil next to the handle")
        onRoot().performTouchInput { up() }
        onRoot().performTouchInput { click(Offset(width / 2f, height - 2f)) }
        frames()
        onNodeWithContentDescription("Rename").assertDoesNotExist()
        assertEquals(1, nameIcons())
        assertEquals(List(lefts.size) { rest }, lefts, "the name moved sideways")
    }

    @Test
    fun theHandlesPencilStandsWhereTheNamesOwnPencilStood() = runOnMainClock {
        runBlocking { agent.editConfig { it.copy(generated_name = "Nika") } }
        shellWithCards()
        val marks = onAllNodesWithContentDescription("Change name", useUnmergedTree = true).fetchSemanticsNodes()
        val mark = marks.single { !it.boundsInRoot.isEmpty }.boundsInRoot
        val overhang = mark.width.toInt() / 3
        fun inkCentre(from: Int): Int? {
            val pixels = onRoot().captureToImage().toPixelMap()
            val rows = mark.top.toInt() until mark.bottom.toInt()
            val paper = pixels[from, rows.first]
            val ink = (from until from + 3 * mark.width.toInt()).filter { x -> rows.any { y -> pixels[x, y] != paper } }
            return if (ink.isEmpty()) null else (ink.first() + ink.last()) / 2
        }
        val rest = inkCentre(mark.left.toInt() - overhang)
        onAllNodesWithText("Nika").onFirst().performMouseInput {
            moveTo(center)
            press()
        }
        repeat(2 * HOLD_FRAMES) { mainClock.advanceTimeBy(FRAME_MS) }
        onRoot().performMouseInput { release() }
        onNodeWithContentDescription("Rename").assertExists()
        assertEquals(rest, inkCentre(mark.left.toInt() - overhang), "the pencil moved sideways as the handle took over")
        onRoot().performMouseInput { click(Offset(width / 2f, height - 2f)) }
        repeat(HOLD_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertNull(inkCentre(mark.right.toInt() + overhang), "a second pencil beside the name on close")
        }
    }

    @Test
    fun thePencilBesideTheNameStaysWholeWhileTheMenuOpensAndCloses() = runOnMainClock {
        runBlocking { agent.editConfig { it.copy(generated_name = "Nika") } }
        shellWithCards()
        val marks = onAllNodesWithContentDescription("Change name", useUnmergedTree = true).fetchSemanticsNodes()
        val mark = marks.single { !it.boundsInRoot.isEmpty }.boundsInRoot
        fun ink(): Float {
            val pixels = onRoot().captureToImage().toPixelMap()
            val shades = (mark.top.toInt() until mark.bottom.toInt()).flatMap { y ->
                (mark.left.toInt() until mark.right.toInt()).map { x -> pixels[x, y].luminance() }
            }
            return shades.max() - shades.min()
        }
        val rest = ink()
        fun frames() = List(HOLD_FRAMES) {
            mainClock.advanceTimeBy(FRAME_MS)
            ink() / rest
        }
        onAllNodesWithText("Nika").onFirst().performMouseInput {
            moveTo(center)
            press()
        }
        val opening = frames() + frames()
        onRoot().performMouseInput { release() }
        onNodeWithContentDescription("Rename").assertExists()
        onRoot().performMouseInput { click(Offset(width / 2f, height - 2f)) }
        val closing = frames()

        assertTrue(closing.min() > WHOLE_INK, "the pencil dims on close: $closing")
        assertTrue(opening.min() > WHOLE_INK, "the pencil dims on open: $opening")
    }

    private fun ComposeUiTest.assertFooterStartsBelowTheHeaderOfATallCard(name: String, row: String) {
        roomCards {}
        val details = onAllNodesWithContentDescription("Details")
        repeat(details.fetchSemanticsNodes().size) { details[it].performClick() }
        waitForIdle()
        mainClock.autoAdvance = false
        val title = onAllNodesWithText(name, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(title.left, title.center.y)) }
        mainClock.advanceTimeBy(HEADER_HOLD_MS)
        val held = checkNotNull(menu.holder)
        val tall = with(density) { TALL_CARD.toPx() }
        assertTrue(held.slot.top - checkNotNull(menu.card).boundsInRoot().top > tall, "$name's card is not tall enough for a floating footer")
        val header = held.anchor(HoldAnchor.HEADER).bottom
        val footer = onNodeWithText(row).fetchSemanticsNode().boundsInRoot.top - with(density) { FOOTER_PADDING.toPx() }
        assertTrue(footer >= header, "the footer starts at $footer, over the header of $name that ends at $header")
    }

    @Test
    fun theFloatingFooterOfATallOwnCardStartsBelowItsHeader() = runSkikoOnMainClock(size = TALL_ROOM) {
        runBlocking { agent.deleteOwnPosts() }
        assertFooterStartsBelowTheHeaderOfATallCard("Nika", "Edit card")
    }

    @Test
    fun theFloatingFooterOfAFriendsTallCardStartsBelowItsHeader() = runSkikoOnMainClock(size = TALL_ROOM) {
        assertFooterStartsBelowTheHeaderOfATallCard("Theo", "Sticker")
    }

    private fun ComposeUiTest.holdOwnCard(keyboard: SlidingKeyboard) {
        val own = roomCards(keyboard = keyboard) {}.first { it.me }
        val name = onAllNodesWithText(own.card.name.value).onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(Offset(name.left, name.center.y)) }
        mainClock.advanceTimeBy(HEADER_HOLD_MS)
    }

    private fun ComposeUiTest.openOwnNoteStep(keyboard: SlidingKeyboard) {
        holdOwnCard(keyboard)
        onRoot().performTouchInput { up() }
        onNodeWithText("Hide").performClick()
        mainClock.advanceTimeBy(SETTLED_MS)
        onNodeWithContentDescription("With a note…").performClick()
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.slide(keyboard: SlidingKeyboard, to: Int, eachFrame: () -> Unit = {}) {
        mainClock.autoAdvance = false
        keyboard.slideTo(to, SLIDE_FRAMES) {
            mainClock.advanceTimeByFrame()
            eachFrame()
        }
        mainClock.autoAdvance = true
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.noteStepNodes() = DURATIONS.map { onNodeWithContentDescription(it) } + onNode(hasSetTextAction())

    private fun SemanticsNodeInteraction.assertWhollyAbove(keyboardTop: Float) {
        val node = fetchSemanticsNode()
        val shown = node.boundsInRoot
        assertTrue(
            shown.height == node.size.height.toFloat() && shown.bottom <= keyboardTop,
            "${node.config} laid out at ${node.positionInRoot} size ${node.size} shows only $shown with the keyboard from y=$keyboardTop",
        )
    }

    private fun SemanticsNode.topInTheStep() = positionInRoot.y - checkNotNull(parent).positionInRoot.y

    private fun SemanticsNodeInteraction.isShown() = runCatching { fetchSemanticsNode() }.isSuccess

    @Test
    fun inLandscapeTheHideDurationsOfTheNoteStepCanBeReachedAboveTheKeyboard() = runSkikoOnMainClock(size = LANDSCAPE_PHONE) {
        val keyboard = SlidingKeyboard()
        openOwnNoteStep(keyboard)
        val keyboardTop = LANDSCAPE_PHONE.height - LANDSCAPE_KEYBOARD

        slide(keyboard, LANDSCAPE_KEYBOARD) {
            val top = LANDSCAPE_PHONE.height - keyboard.height
            noteStepNodes().forEach {
                val shown = it.fetchSemanticsNode().boundsInRoot
                assertTrue(shown.isEmpty || shown.bottom <= top, "$shown is under the keyboard while it slides, its top at y=$top")
            }
        }

        onNode(hasSetTextAction()).assertIsFocused()
        noteStepNodes().forEach { it.assertWhollyAbove(keyboardTop) }

        slide(keyboard, TALL_KEYBOARD)
        val tallTop = LANDSCAPE_PHONE.height - TALL_KEYBOARD
        onNode(hasSetTextAction()).assertWhollyAbove(tallTop)
        DURATIONS.forEach {
            val cell = onNodeWithContentDescription(it)
            cell.performScrollTo()
            mainClock.advanceTimeBy(SETTLED_MS)
            cell.assertWhollyAbove(tallTop)
        }
        onNode(hasSetTextAction()).assertIsFocused()
        onNodeWithContentDescription("1 hour").performClick()
        settled { status.ui.value.hidden != null }
        assertFalse(menu.open)
    }

    @Test
    fun theNoteStepRisesWholeAboveAPortraitKeyboardAndReturnsWhereItWas() = runSkikoOnMainClock(size = PORTRAIT_PHONE) {
        val keyboard = SlidingKeyboard()
        openOwnNoteStep(keyboard)
        val rest = noteStepNodes().map { it.fetchSemanticsNode().boundsInRoot }
        val keyboardTop = PORTRAIT_PHONE.height - PORTRAIT_KEYBOARD
        assertTrue(rest.any { it.bottom > keyboardTop }, "nothing has to rise: $rest rests above y=$keyboardTop")

        slide(keyboard, PORTRAIT_KEYBOARD)
        noteStepNodes().forEach { it.assertWhollyAbove(keyboardTop) }
        slide(keyboard, 0)

        assertEquals(rest, noteStepNodes().map { it.fetchSemanticsNode().boundsInRoot })
    }

    @Test
    fun rowsFadingOutOfAScrolledMenuKeepTheirPlaceInTheCard() = runSkikoOnMainClock(size = LANDSCAPE_PHONE) {
        val keyboard = SlidingKeyboard()
        openOwnNoteStep(keyboard)
        slide(keyboard, TALL_KEYBOARD)
        val back = onNodeWithContentDescription("Back")
        back.performScrollTo()
        mainClock.advanceTimeBy(SETTLED_MS)
        val title = onNodeWithText("Hide from the room", useUnmergedTree = true)
        val before = title.fetchSemanticsNode().topInTheStep()
        mainClock.autoAdvance = false
        runOnUiThread { menu.back(hidden = false) }
        mainClock.advanceTimeByFrame()

        val fading = mutableListOf<Float>()
        while (fading.size < SLIDE_FRAMES && title.isShown()) {
            fading += title.fetchSemanticsNode().topInTheStep()
            mainClock.advanceTimeByFrame()
        }

        assertTrue(fading.size > 2, "the rows left at once: $fading")
        fading.forEach { assertEquals(before, it, 1f, "the fading rows moved: $fading") }
    }

    @Test
    fun aSlideBelowAMenuTallerThanTheWindowPicksNoRowScrolledOutOfSight() = runSkikoOnMainClock(size = LANDSCAPE_PHONE) {
        val keyboard = SlidingKeyboard()
        keyboard.slideTo(COVERING_KEYBOARD, frames = 1) {}
        holdOwnCard(keyboard)
        mainClock.advanceTimeBy(SETTLED_MS)
        val row = onNodeWithText("Edit card").fetchSemanticsNode()
        val unseen = row.positionInRoot + Offset(row.size.width / 2f, row.size.height / 2f)
        val sight = LANDSCAPE_PHONE.height - COVERING_KEYBOARD
        assertTrue(unseen.y > sight, "the row at $unseen is in sight above y=$sight")

        onRoot().performTouchInput { moveTo(unseen) }
        mainClock.advanceTimeByFrame()
        assertNull(menu.hovered)

        onRoot().performTouchInput { moveTo(Offset(unseen.x, sight / 2f)) }
        mainClock.advanceTimeByFrame()
        assertEquals(HoldItem.EditCard, menu.hovered)
    }

    private fun ComposeUiTest.cardOf(name: String) = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.holdFriend(name: String) {
        onAllNodesWithText(name).onFirst().performTouchInput { longClick(Offset(width * 0.77f, HEADER_DEPTH.toPx()), HEADER_HOLD_MS) }
        onNodeWithText("Sticker").assertExists()
    }

    private fun ComposeUiTest.assertMenuOnCard(name: String) {
        val card = cardOf(name)
        assertFalse(card.isEmpty, "$name's card is out of view")
        val row = onNodeWithText("Sticker").fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
        assertTrue(row.fitsIn(card), "the menu row leaves $name's card: card $card, row $row")
        assertTrue(row.fitsIn(Rect(0f, 0f, window.width.value, window.height.value)), "the menu row leaves the window $window: $row")
    }

    @Test
    fun theOpenHoldMenuStaysOnItsNoteStepWhenRotationRecreatesTheActivity() = runRecreation {
        val activity = recreatableHome()
        onAllNodesWithText(Sample.ME_NAME).onFirst().performTouchInput { longClick(durationMillis = HEADER_HOLD_MS) }
        onNodeWithText("Hide").performClick()
        onNodeWithContentDescription("With a note…").performClick()
        onNode(hasSetTextAction()).performTextInput("In a call")

        repeat(2) { activity.recreate(this) }

        onNodeWithText("In a call").assertExists()
        onNodeWithContentDescription("15 minutes").assertExists()
    }

    @Test
    fun theOpenHoldMenuFollowsItsFriendsCardToItsNewPlaceWhenTheScreenRotates() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Theo")
        val upright = cardOf("Theo")

        activity.recreate(this) { window = LANDSCAPE }

        assertNotEquals(upright.topLeft, cardOf("Theo").topLeft)
        assertMenuOnCard("Theo")
    }

    @Test
    fun theHoldMenuOfACardLeftBelowTheFoldOpensOnItWithTheCardInView() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Maya")
        assertTrue(cardOf("Maya").top > SHORT.height.value, "Maya's card has to be below the fold of the short window")

        activity.recreate(this) { window = SHORT }

        assertMenuOnCard("Maya")
        val postButton = onNodeWithContentDescription("Photos and clips").fetchSemanticsNode().boundsInRoot
        assertTrue(cardOf("Maya").bottom <= postButton.top, "the post button covers Maya's card: card ${cardOf("Maya")}, button $postButton")
    }

    @Test
    fun theHoldMenuStaysClosedWhenTheRecreatedWindowCannotShowItsCard() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Maya")
        activity.recreate(this)
        onNodeWithText("Sticker").assertExists()

        activity.recreate(this) { window = NO_LIST }
        onNodeWithText("Sticker").assertDoesNotExist()
        window = PORTRAIT
        waitForIdle()

        onNodeWithText("Sticker").assertDoesNotExist()
    }

    @Test
    fun theHoldMenuStaysClosedWhenItsFriendIsGoneAfterARecreation() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Theo")
        activity.recreate(this)
        onNodeWithText("Sticker").assertExists()

        activity.recreate(this) { runBlocking { agent.kick(Sample.friends, Sample.theo) } }

        onNodeWithText("Sticker").assertDoesNotExist()
    }

    @Test
    fun theRoomStaysDimmedWhileARecreationBringsTheHoldMenuBack() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Maya")
        fun corner() = onRoot().captureToImage().toPixelMap()[SCRIM_PROBE, SCRIM_PROBE]
        val dimmed = corner()
        val frames = mutableListOf<Color>()

        activity.recreate(this) {
            mainClock.autoAdvance = false
            repeat(SCRIM_FRAMES) {
                mainClock.advanceTimeByFrame()
                frames += corner()
            }
            mainClock.autoAdvance = true
        }

        onNodeWithText("Sticker").assertExists()
        assertEquals(List(SCRIM_FRAMES) { dimmed }, frames)
    }

    @Test
    fun theRestoredHoldMenuIsAtRestInItsFirstFrame() = runRecreation {
        val activity = recreatableHome()
        holdFriend("Maya")
        val frames = mutableListOf<PixelMap>()
        val shown = mutableListOf<Boolean>()

        activity.recreate(this, whileGone = { window = SHORT }) {
            mainClock.autoAdvance = false
            repeat(RESTORE_FRAMES) {
                mainClock.advanceTimeByFrame()
                frames += onRoot().captureToImage().toPixelMap()
                shown += onAllNodesWithText("Sticker").fetchSemanticsNodes().any { !it.boundsInRoot.isEmpty }
            }
            mainClock.autoAdvance = true
        }

        val rest = onRoot().captureToImage().toPixelMap()
        val row = onNodeWithText("Sticker").fetchSemanticsNode().boundsInRoot
        val slab = IntOffset(row.left.toInt() + SCRIM_PROBE, row.center.y.toInt())
        val probes = listOf(
            IntOffset(SCRIM_PROBE, SCRIM_PROBE),
            slab,
            IntOffset(row.center.x.toInt(), row.top.toInt() + SCRIM_PROBE),
            IntOffset(row.center.x.toInt(), row.bottom.toInt() - SCRIM_PROBE),
            IntOffset(row.center.x.toInt(), cardOf("Maya").top.toInt() + SCRIM_PROBE),
        )
        fun PixelMap.menu() = probes.map { this[it.x, it.y] }
        val drawn = shown.indexOf(true)
        assertTrue(drawn >= 0, "the menu did not come back within $RESTORE_FRAMES frames")
        assertEquals(List(frames.size - drawn) { rest.menu() }, frames.drop(drawn).map { it.menu() })
    }

    @Test
    fun aStillHoldAcrossTheHeaderOfEveryFriendCardOpensTheMenu() = runSkikoOnMainClock(size = TALL_ROOM) {
        val friends = roomCards {}.filter { !it.me }
        val swallowed = friends.flatMap { friend ->
            HEADER_POINTS.filterNot { holdInHeader(friend.card.name.value, it) }.map { "${friend.card.name.value} at $it" }
        }
        assertTrue(friends.size > 1)
        assertEquals(emptyList(), swallowed, "holds a friend card swallowed in the header")
    }

    @Test
    fun theScrimBuildsItsHolePathOnceWhileTheDimChanges() {
        val hole = HoleMask()
        val card = RoundRect(10f, 10f, 60f, 60f, CornerRadius(8f))
        val canvas = Canvas(ImageBitmap(100, 100))
        fun frame(alpha: Float, card: RoundRect) = CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(100f, 100f)) {
            hole.drawScrim(this, card, Color.Black, alpha)
        }
        repeat(30) { frame(it / 30f, card) }
        assertEquals(1, hole.builds)
        frame(1f, card.translate(Offset(0f, 5f)))
        assertEquals(2, hole.builds)
    }

    private fun ComposeUiTest.cardsInAList(count: Int) {
        setContent {
            TileTime(now, LocalRunner provides rememberRunner(rememberCoroutineScope()), *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        val haptics = Haptics(null, LocalHapticFeedback.current)
                        val scope = rememberCoroutineScope()
                        status = remember { closing(StatusState(agent, clock, TimeZone.UTC)) }
                        Column(Modifier.size(200.dp, 400.dp).verticalScroll(rememberScrollState())) {
                            repeat(count) { Box(Modifier.size(200.dp).testTag("card$it").holdMenu(menu, haptics, theo)) }
                        }
                        HoldMenuOverlay(menu, status, onEditCard = {})
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.driftThenRest() {
        onNodeWithTag("card0").performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, -10f), 16) }
        }
        mainClock.advanceTimeBy(1000)
    }

    @Test
    fun aFingerThatDriftsBeforeTheHoldAndRestsOnACardThatStayedPutStillOpensTheMenu() = runOnMainClock {
        cardsInAList(2)
        driftThenRest()
        assertTrue(menu.open, "the drift cancelled the hold for good")
        onNodeWithText("Sticker").assertExists()
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun aHoldRearmedAfterADriftComposesNoMenuBodyUntilItOpens() = runOnMainClock {
        cardsInAList(2)
        mainClock.autoAdvance = false
        val rows = CardRuns("app.fresence.ui.room.Slab")
        Composer.setTracer(rows)
        var charged = false
        var composedWhileCharging = 0
        try {
            onNodeWithTag("card0").performTouchInput {
                down(center)
                repeat(6) { moveBy(Offset(0f, -10f), 16) }
            }
            repeat(80) {
                if (menu.open) return@repeat
                mainClock.advanceTimeByFrame()
                if (menu.chargingTarget != null && !menu.open) {
                    charged = true
                    composedWhileCharging = rows.count
                }
            }
        } finally {
            Composer.setTracer(null)
        }
        assertTrue(charged, "the rearmed hold never charged")
        assertTrue(menu.open)
        assertEquals(0, composedWhileCharging, "a finger that was moving a moment ago had the menu body composed for it")
    }

    @Test
    fun aDragThatScrolledTheListAndRestsOpensNoMenu() = runOnMainClock {
        cardsInAList(4)
        driftThenRest()
        assertFalse(menu.open, "a scroll paused under the finger opened the menu")
    }

    @Test
    fun aSwipeIntoTheListStretchThatRestsNeitherChargesNorOpensTheMenu() = runOnMainClock {
        cardsInAList(2)
        mainClock.autoAdvance = false
        onNodeWithTag("card0").performTouchInput {
            down(center)
            repeat(30) { moveBy(Offset(0f, -10f), 16) }
        }
        var charged = false
        repeat(80) {
            mainClock.advanceTimeByFrame()
            if (menu.chargingTarget != null) charged = true
        }
        assertFalse(charged, "a swipe held still in the list stretch charged the hold ring")
        assertFalse(menu.open, "a swipe held still in the list stretch opened the menu")
    }

    @Test
    fun aSwipeWhoseFirstMoveIsDeliveredJustAfterTheRingDelayNeverShowsTheRing() = runOnMainClock {
        cardsInAList(4)
        mainClock.autoAdvance = false
        onNodeWithTag("card0").performTouchInput { down(center) }
        mainClock.advanceTimeBy(RING_DELAY_MS + 4)
        assertNull(menu.chargingTarget, "the ring started before events queued behind a stall were delivered")
        onNodeWithTag("card0").performTouchInput { moveBy(Offset(0f, -30f)) }
        mainClock.advanceTimeBy(1000)
        assertNull(menu.chargingTarget)
        assertFalse(menu.open)
    }

    private var primary = 0

    private fun ComposeUiTest.filled(item: HoldItem): Boolean {
        val bounds = menu.targets.getValue(item).boundsInRoot()
        val pixel = onRoot().captureToImage().toPixelMap()[bounds.center.x.toInt(), bounds.top.toInt() + 3].toArgb()
        val distance = listOf(16, 8, 0).sumOf { abs(((pixel shr it) and 0xFF) - ((primary shr it) and 0xFF)) }
        return distance < FILL_TOLERANCE
    }

    private fun ComposeUiTest.openMenu(hover: Boolean) {
        room(hover = hover)
        runOnIdle { menu.show() }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.assertKeepsFill(items: List<HoldItem>, hovered: SemanticsNodeInteraction) {
        onRoot().performMouseInput { moveTo(Offset.Zero) }
        mainClock.advanceTimeBy(SETTLED_MS)
        val before = items.associateWith { fillOf(it) }
        hovered.performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(SETTLED_MS)
        items.forEach { assertEquals(before[it], fillOf(it), "$it changed color under the mouse") }
    }

    private fun ComposeUiTest.fillOf(item: HoldItem): Int {
        val bounds = menu.targets.getValue(item).boundsInRoot()
        return onRoot().captureToImage().toPixelMap()[bounds.center.x.toInt(), bounds.top.toInt() + 3].toArgb()
    }

    @Test
    fun menuRowsAndDurationCellsKeepTheirColorUnderTheMouseOnDesktop() = runOnMainClock {
        openMenu(hover = true)
        assertKeepsFill(listOf(HoldItem.EditCard, HoldItem.HideOptions), onNodeWithText("Edit card"))
        runOnIdle { menu.step = HoldStep.HIDE }
        mainClock.advanceTimeBy(SETTLED_MS)
        assertKeepsFill(listOf(HoldItem.Hide(IncognitoChoice.HOUR)), onNodeWithContentDescription("1 hour"))
    }

    @Test
    fun aMenuRowStaysPlainUnderTheMouseWhereThereIsNoHover() = runOnMainClock {
        openMenu(hover = false)
        onNodeWithText("Hide").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(SETTLED_MS)
        assertFalse(filled(HoldItem.HideOptions), "a phone menu lights a row under a mouse")
    }

    @Test
    fun aSlowSwipeThatScrollsTheListNeverChargesTheHoldRing() = runOnMainClock {
        cardsInAList(4)
        mainClock.autoAdvance = false
        onNodeWithTag("card0").performTouchInput { down(center) }
        var charged = false
        repeat(60) {
            onNodeWithTag("card0").performTouchInput { moveBy(Offset(0f, -3f)) }
            mainClock.advanceTimeBy(16)
            if (menu.chargingTarget != null) charged = true
        }
        assertFalse(charged, "a swipe that scrolled the list charged the hold ring")
        assertFalse(menu.open)
    }
}
