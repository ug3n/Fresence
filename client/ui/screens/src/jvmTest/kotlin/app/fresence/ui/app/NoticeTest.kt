package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.MediaMenuShell
import app.fresence.ui.room.NoMotion
import app.fresence.ui.room.clip.ClipFromVideoScreen
import app.fresence.ui.room.clip.directSend
import app.fresence.ui.settings.AvatarCropScreen
import app.fresence.uikit.Button
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.HoldNotices
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.NoticeLayer
import app.fresence.uikit.NoticePill
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.Notices
import app.fresence.uikit.Runner
import app.fresence.uikit.assertNoticeOnScreen
import app.fresence.uikit.now
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.runDesktopComposeUiTest
import app.fresence.uikit.traceFrames
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val PHONE_WIDTH = 360
private const val PHONE_HEIGHT = 760
private const val TALL_SHEET_FILLER = 580
private const val TOUCH_AREA = "notice_touch_area"
private const val TWITCHY_SEED = 20261118
private const val TWITCHY_TOUCHES = 300
private const val TWITCHY_SLOW_FACTOR = 3
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val TWITCHY_REACH = 90f
private const val TWITCHY_MIN_PLAYED = 3
private const val DISMISS_DISTANCE = 24f
private const val DISMISS_VELOCITY = 250f
private const val TOUCH_SLOP = 18f
private const val TOUCH_MARGIN = 40f
private const val SETTLE_MS = 600L
private const val REPLACED_FRAMES = 30
private const val CROP_PREVIEW_WIDTH = 768
private const val CROP_PREVIEW_HEIGHT = 1024
private const val TAP_MS = 300
private const val LONG_PRESS_MS = 600
private const val FLICK_WINDOW_MS = 100
private const val REFUSED_TOLD = "Couldn't join the room Cabin"

@OptIn(ExperimentalTestApi::class)
class NoticeTest {
    private class Shown(var result: NoticeResult? = null)

    private fun ComposeUiTest.hosted(sheet: Boolean = false, withHost: Boolean = true): Pair<Notices, CoroutineScope> {
        val notices = Notices()
        lateinit var scope: CoroutineScope
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            Box(Modifier.size(400.dp, 800.dp)) {
                if (withHost) NoticeHost(notices)
                if (sheet) NoticeHost(notices, layer = NoticeLayer.SHEET)
            }
        }
        return notices to scope
    }

    private fun ComposeUiTest.show(notices: Notices, scope: CoroutineScope, notice: Notice): Shown {
        val shown = Shown()
        scope.launch { shown.result = notices.show(notice) }
        mainClock.advanceTimeBy(500)
        return shown
    }

    @Test
    fun infoHidesAfterThreeSeconds() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        mainClock.advanceTimeBy(2_000)
        onNodeWithText("Copied").assertExists()
        assertNoticeOnScreen()
        assertNull(shown.result)
        mainClock.advanceTimeBy(1_500)
        assertEquals(NoticeResult.LAPSED, shown.result)
        onNodeWithText("Copied").assertDoesNotExist()
    }

    private fun Notices.recordErrors(): List<Pair<String, Map<String, Any?>>> {
        val events = mutableListOf<Pair<String, Map<String, Any?>>>()
        logError = { event, fields, _ -> events += event to fields.toMap() }
        return events
    }

    @Test
    fun aNoticeNoHostComposesIsLoggedOnceAsStrandedAfterTwiceItsDuration() = runComposeUiTest {
        val (notices, scope) = hosted(withHost = false)
        val events = notices.recordErrors()
        val shown = show(notices, scope, Notice("Copied"))
        mainClock.advanceTimeBy(5_000)
        assertTrue(events.isEmpty(), "no log before twice the 3 s duration")
        mainClock.advanceTimeBy(31_000)
        assertNull(shown.result)
        assertEquals(listOf("notice_stranded"), events.map { it.first })
        assertEquals(mapOf("hostOf" to null, "holds" to 0, "hosts" to ""), events.single().second)
    }

    @Test
    fun aStrandedNoticeNamesTheHostsAndTheHolds() = runComposeUiTest {
        lateinit var runner: Runner
        lateinit var scope: CoroutineScope
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            runner = rememberRunner(scope)
            CompositionLocalProvider(LocalRunner provides runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    NoticeHost(runner.notices)
                    NoticeHost(runner.notices, layer = NoticeLayer.SHEET)
                    HoldNotices()
                }
            }
        }
        mainClock.advanceTimeBy(500)
        val notices = runner.notices
        val events = notices.recordErrors()
        show(notices, scope, Notice("Copied"))
        mainClock.advanceTimeBy(7_000)
        assertEquals(mapOf("hostOf" to "sheet", "holds" to 1, "hosts" to "screen,sheet"), events.single().second)
    }

    @Test
    fun aNoticeThatExpiresOrIsDismissedLogsNothing() = runComposeUiTest {
        val (notices, scope) = hosted()
        val events = notices.recordErrors()
        show(notices, scope, Notice("Copied"))
        mainClock.advanceTimeBy(10_000)
        val acted = show(notices, scope, Notice("Deleted", "Undo"))
        notices.close(checkNotNull(notices.shown), NoticeResult.DISMISSED)
        mainClock.advanceTimeBy(30_000)
        assertEquals(NoticeResult.DISMISSED, acted.result)
        assertTrue(events.isEmpty(), "got $events")
    }

    @Test
    fun theWordsAndTheActionOfANoticeStandInTheMiddleOfThePill() {
        for (compact in listOf(false, true)) {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        NoticePill(Notice("Deleted", "Undo", window = 6.seconds), Modifier.testTag(NOTICE_TAG), { 6.seconds }, compact) {}
                    }
                }
                val pill = onNodeWithTag(NOTICE_TAG, useUnmergedTree = true).getBoundsInRoot()
                for (text in listOf("Deleted", "Undo")) {
                    val words = onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot()
                    val off = (words.top + words.bottom - pill.top - pill.bottom) / 2
                    assertEquals(0f, off.value, 0.6f, "$text at $words in $pill, compact $compact")
                }
            }
        }
    }

    @Test
    fun noticeAboveACornerAnchorStaysCentered() = runComposeUiTest {
        val (notices, scope) = hosted()
        val corner = with(density) { Rect(Offset(320.dp.toPx(), 700.dp.toPx()), Size(64.dp.toPx(), 64.dp.toPx())) }
        notices.anchors[Any()] = corner
        show(notices, scope, Notice("Pack applied", "Undo"))
        val bounds = onNodeWithTag(NOTICE_TAG).getBoundsInRoot()
        assertEquals(200f, ((bounds.left + bounds.right) / 2).value, 1f)
        assertTrue(bounds.bottom < 700.dp)
        assertNoticeOnScreen()
    }

    @Test
    fun anEmptyAnchorCannotPushTheNoticeOffTheWindow() = runComposeUiTest {
        val (notices, scope) = hosted()
        notices.anchors[Any()] = Rect.Zero
        show(notices, scope, Notice("Copied"))
        assertNoticeOnScreen()
    }

    @Test
    fun aNewNoticeReplacesTheShownOneAtOnce() = runComposeUiTest {
        val (notices, scope) = hosted()
        show(notices, scope, Notice("Pack applied", "Undo"))
        scope.launch { notices.show(Notice("Pack replaced", "Undo")) }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(32)
        onNodeWithText("Pack applied").assertDoesNotExist()
        onNodeWithText("Pack replaced").assertExists()
    }

    private fun ComposeUiTest.cutWidth(): Float = onAllNodesWithTag(NOTICE_TAG)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .maxOfOrNull { it.size.width - it.boundsInRoot.width } ?: 0f

    @Test
    fun aWiderNoticeThatReplacesTheShownOneIsNotCutAtItsEnds() = runComposeUiTest {
        val (notices, scope) = hosted()
        show(notices, scope, Notice("+1", "Undo"))
        val trace = traceFrames(REPLACED_FRAMES, probes = mapOf("cut" to { cutWidth() })) { frame ->
            if (frame == 0) scope.launch { notices.show(Notice("+1 cup, the third one today", "Undo")) }
        }
        onNodeWithText("+1 cup, the third one today").assertExists()
        assertEquals(emptyList(), trace.series.getValue("cut").filter { it > 1f }, "px of the pill cut off, frame by frame")
    }

    @Test
    fun actionStaysSixSecondsAndReportsTheAction() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Pack applied", "Undo"))
        mainClock.advanceTimeBy(4_500)
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(NoticeResult.ACTION, shown.result)
        onNodeWithText("Pack applied").assertDoesNotExist()
    }

    @Test
    fun holdingPausesTheTimer() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        onNodeWithText("Copied").performTouchInput { down(center) }
        mainClock.advanceTimeBy(10_000)
        assertNull(shown.result)
        onNodeWithText("Copied").performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        assertNull(shown.result)
        mainClock.advanceTimeBy(3_000)
        assertEquals(NoticeResult.LAPSED, shown.result)
    }

    @Test
    fun tapDismisses() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Clip deleted", "Undo"))
        onNodeWithText("Clip deleted").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(NoticeResult.DISMISSED, shown.result)
    }

    @Test
    fun swipeSidewaysOrDownDismisses() = runComposeUiTest {
        val (notices, scope) = hosted()
        val first = show(notices, scope, Notice("Copied"))
        onNodeWithText("Copied").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 150f, durationMillis = 400) }
        mainClock.advanceTimeBy(500)
        assertEquals(NoticeResult.DISMISSED, first.result)
        val second = show(notices, scope, Notice("Saved"))
        onNodeWithText("Saved").performTouchInput { swipeDown(endY = centerY + 150f, durationMillis = 400) }
        mainClock.advanceTimeBy(500)
        assertEquals(NoticeResult.DISMISSED, second.result)
    }

    @Test
    fun aSwipedNoticeKeepsGoingAwayFromTheFinger() = runComposeUiTest {
        val (notices, scope) = hosted()
        show(notices, scope, Notice("Copied"))
        onNodeWithTag(NOTICE_TAG).performTouchInput { swipeLeft(startX = centerX, endX = centerX - 80f, durationMillis = 300) }
        val released = onNodeWithText("Copied", useUnmergedTree = true).getBoundsInRoot().left
        mainClock.advanceTimeBy(48)
        assertTrue(onNodeWithText("Copied", useUnmergedTree = true).getBoundsInRoot().left < released - 20.dp)
    }

    @Test
    fun atScaleZeroANoticeAppearsFullAndLeavesAtOnce() = runComposeUiTest(effectContext = NoMotion) {
        val (notices, scope) = hosted()
        val shown = Shown()
        scope.launch { shown.result = notices.show(Notice("Copied", "Undo")) }
        mainClock.advanceTimeBy(64)
        onNodeWithTag(NOTICE_TAG).assertExists()
        val full = onNodeWithTag(NOTICE_TAG).getBoundsInRoot()
        mainClock.advanceTimeBy(1_000)
        assertEquals(full, onNodeWithTag(NOTICE_TAG).getBoundsInRoot())
        notices.close(notices.shown!!, NoticeResult.DISMISSED)
        mainClock.advanceTimeBy(64)
        onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
    }

    @Test
    fun atScaleZeroASwipedNoticeIsGoneAtOnce() = runComposeUiTest(effectContext = NoMotion) {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        val rest = onNodeWithTag(NOTICE_TAG).getBoundsInRoot()
        onNodeWithTag(NOTICE_TAG).performTouchInput { swipeLeft(startX = centerX, endX = centerX - 150f, durationMillis = 300) }
        mainClock.advanceTimeBy(48)
        assertEquals(NoticeResult.DISMISSED, shown.result)
        assertNull(notices.shown)
        onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
        show(notices, scope, Notice("Copied"))
        assertEquals(rest, onNodeWithTag(NOTICE_TAG).getBoundsInRoot())
        onNodeWithTag(NOTICE_TAG).assertIsDisplayed()
    }

    @Test
    fun aThrownNoticeCarriesTheSpeedOfTheFlick() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        onNodeWithTag(NOTICE_TAG).performTouchInput { swipeLeft(startX = centerX, endX = centerX - 120f, durationMillis = 100) }
        val released = onNodeWithText("Copied", useUnmergedTree = true).getBoundsInRoot().left
        mainClock.advanceTimeBy(48)
        val early = onNodeWithText("Copied", useUnmergedTree = true).getBoundsInRoot().left
        assertTrue(released - early > 8.dp, "a flick must not stall at the release point: $released -> $early")
        mainClock.advanceTimeBy(1_000)
        assertEquals(NoticeResult.DISMISSED, shown.result)
    }

    @Test
    fun aShortDragWithAJitterBackOnReleaseSpringsBack() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        val rest = onNodeWithTag(NOTICE_TAG).getBoundsInRoot().left
        onNodeWithTag(NOTICE_TAG).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(8f, 0f), delayMillis = 16) }
            repeat(2) { moveBy(Offset(-8f, 0f), delayMillis = 16) }
            up()
        }
        mainClock.advanceTimeBy(600)
        assertNull(shown.result)
        assertEquals(rest.value, onNodeWithTag(NOTICE_TAG).getBoundsInRoot().left.value, 1f)
    }

    @Test
    fun aDragMostlyUpThatJerksLeftAndBackSpringsBack() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Copied"))
        val rest = onNodeWithTag(NOTICE_TAG).getBoundsInRoot().left
        onNodeWithTag(NOTICE_TAG).performTouchInput {
            down(center)
            moveBy(Offset(-5f, -7f), delayMillis = 8)
            repeat(2) { moveBy(Offset(2.7f, -9.05f), delayMillis = 22) }
            up()
        }
        mainClock.advanceTimeBy(600)
        assertNull(shown.result)
        assertEquals(rest.value, onNodeWithTag(NOTICE_TAG).getBoundsInRoot().left.value, 1f)
    }

    @Test
    fun aNoticeClosedMidGlideLeavesFromWhereItWas() = runComposeUiTest {
        val (notices, scope) = hosted()
        val anchor = Any()
        notices.anchors[anchor] = with(density) { Rect(Offset(0f, 700.dp.toPx()), Size(400.dp.toPx(), 64.dp.toPx())) }
        val shown = show(notices, scope, Notice("Copied"))
        notices.anchors[anchor] = with(density) { Rect(Offset(0f, 400.dp.toPx()), Size(400.dp.toPx(), 64.dp.toPx())) }
        mainClock.advanceTimeBy(64)
        val gliding = onNodeWithTag(NOTICE_TAG).getBoundsInRoot().bottom
        notices.close(notices.shown!!, NoticeResult.DISMISSED)
        mainClock.advanceTimeBy(16)
        assertEquals(NoticeResult.DISMISSED, shown.result)
        assertEquals(gliding.value, onNodeWithTag(NOTICE_TAG).getBoundsInRoot().bottom.value, 40f)
    }

    @Test
    fun undoLastsExactlyItsWindow() = runComposeUiTest {
        val (notices, scope) = hosted()
        val shown = show(notices, scope, Notice("Clip deleted", "Undo", window = 8.seconds))
        mainClock.advanceTimeBy(7_000)
        assertNull(shown.result)
        mainClock.advanceTimeBy(1_000)
        assertEquals(NoticeResult.LAPSED, shown.result)
    }

    @Test
    fun anInfoWaitsUntilTheUndoBeforeItIsGone() = runComposeUiTest {
        val (notices, scope) = hosted()
        val undo = show(notices, scope, Notice("Photo deleted", "Undo", window = 8.seconds))
        show(notices, scope, Notice("Copied"))
        onNodeWithText("Photo deleted").assertExists()
        onNodeWithText("Copied").assertDoesNotExist()
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(NoticeResult.ACTION, undo.result)
        onNodeWithText("Copied").assertExists()
    }

    @Test
    fun theRemovalNoticeIsNotClosedByALaterNotice() = runComposeUiTest {
        val clock = DemoClock()
        val removal = mapOf(RoomId("flat".encodeUtf8()) to RoomName("Flat"))
        val agent = SampleAgent(clock, sampleModel(clock.now()).copy(removedFrom = removal))
        lateinit var runner: Runner
        mainClock.autoAdvance = false
        setContent {
            runner = rememberRunner(rememberCoroutineScope())
            WithRunner(runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    NoticeHost(runner.notices)
                    RemovalNotices(agent, BarePlatform())
                }
            }
        }
        val told = "You were removed from Flat"
        waitUntil {
            mainClock.advanceTimeByFrame()
            onAllNodesWithText(told).fetchSemanticsNodes().isNotEmpty()
        }
        runner.tell("Copied")
        runner.offer("Could not save", "Retry") {}
        mainClock.advanceTimeBy(1_000)
        onNodeWithText(told).assertExists()
        assertEquals(removal, agent.model.value.removedFrom)
        mainClock.advanceTimeBy(6_000)
        onNodeWithText(told).assertDoesNotExist()
        assertEquals(emptyMap(), agent.model.value.removedFrom)
    }

    private class Refused(val agent: SampleAgent, val room: RoomId) {
        val onScreen = MutableStateFlow(emptySet<RoomId>())
        val opened = mutableListOf<RoomId>()
        var composed by mutableStateOf(true)

        fun told(): Boolean = agent.model.value.rooms.single { it.id == room }.refusalSeen
    }

    private fun refused(removedFrom: Map<RoomId, RoomName> = emptyMap()): Refused {
        val clock = DemoClock()
        val sample = sampleModel(clock.now())
        val room = sample.rooms.first().id
        val rooms = sample.rooms.map { if (it.id == room) it.copy(name = RoomName("Cabin"), refused = true) else it }
        return Refused(SampleAgent(clock, sample.copy(rooms = rooms, removedFrom = removedFrom)), room)
    }

    private fun ComposeUiTest.hostedRefusal(refused: Refused) {
        mainClock.autoAdvance = false
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            WithRunner(runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    NoticeHost(runner.notices)
                    if (refused.composed) {
                        RemovalNotices(refused.agent, BarePlatform())
                        RefusalNotices(refused.agent, BarePlatform(), refused.onScreen) { refused.opened += it }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.shows(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.awaitFrames(condition: () -> Boolean) = waitUntil {
        mainClock.advanceTimeByFrame()
        condition()
    }

    @Test
    fun aRefusedJoinElsewhereIsToldAndOpenShowsThatRoom() = runComposeUiTest {
        val refused = refused()
        hostedRefusal(refused)
        awaitFrames { shows(REFUSED_TOLD) }
        mainClock.advanceTimeBy(4_000)
        assertTrue(shows(REFUSED_TOLD))
        onNodeWithText("Open").performClick()
        mainClock.advanceTimeBy(1_000)
        assertEquals(listOf(refused.room), refused.opened)
        assertTrue(refused.told())
    }

    @Test
    fun aRefusedJoinIsNotToldOnItsRoomNorAfterLeavingIt() = runComposeUiTest {
        val refused = refused()
        refused.onScreen.value = setOf(refused.room)
        hostedRefusal(refused)
        awaitFrames { refused.told() }
        mainClock.advanceTimeBy(1_000)
        assertFalse(shows(REFUSED_TOLD))
        refused.onScreen.value = emptySet()
        mainClock.advanceTimeBy(1_000)
        assertFalse(shows(REFUSED_TOLD))
    }

    @Test
    fun aToldRefusalIsNotToldAgainByAFreshComposition() = runComposeUiTest {
        val refused = refused()
        hostedRefusal(refused)
        awaitFrames { shows(REFUSED_TOLD) }
        mainClock.advanceTimeBy(7_000)
        assertFalse(shows(REFUSED_TOLD))
        refused.composed = false
        mainClock.advanceTimeBy(500)
        refused.composed = true
        mainClock.advanceTimeBy(1_000)
        assertFalse(shows(REFUSED_TOLD))
    }

    @Test
    fun aRefusalAndARemovalEachKeepTheirWholeWindow() = runComposeUiTest {
        val refused = refused(removedFrom = mapOf(RoomId("flat".encodeUtf8()) to RoomName("Flat")))
        hostedRefusal(refused)
        val notices = listOf(REFUSED_TOLD, "You were removed from Flat")
        awaitFrames { notices.any { shows(it) } }
        val first = notices.single { shows(it) }
        val second = notices.single { it != first }
        mainClock.advanceTimeBy(5_000)
        assertTrue(shows(first))
        assertFalse(shows(second))
        awaitFrames { shows(second) }
        mainClock.advanceTimeBy(5_000)
        assertTrue(shows(second))
        assertFalse(shows(first))
        mainClock.advanceTimeBy(2_000)
        assertFalse(shows(second))
    }

    @Test
    fun newerNoticeReplacesTheShownOne() = runComposeUiTest {
        val (notices, scope) = hosted()
        val first = show(notices, scope, Notice("Copied"))
        show(notices, scope, Notice("Saved"))
        assertEquals(NoticeResult.LAPSED, first.result)
        onNodeWithText("Copied").assertDoesNotExist()
        onNodeWithText("Saved").assertExists()
    }

    private class Offered(var dismissed: Int = 0, var acted: Int = 0)

    private fun ComposeUiTest.offered(): Pair<Runner, Offered> {
        lateinit var runner: Runner
        mainClock.autoAdvance = false
        setContent {
            runner = rememberRunner(rememberCoroutineScope())
            WithRunner(runner) { Box(Modifier.size(400.dp, 800.dp)) { NoticeHost(runner.notices) } }
        }
        mainClock.advanceTimeBy(500)
        return runner to Offered()
    }

    private fun Runner.offerTo(offered: Offered, text: String, within: Duration = Duration.INFINITE) =
        offer(text, "Add", within = within, onDismiss = { offered.dismissed++ }) { offered.acted++ }

    @Test
    fun anOfferSwipedAwayReportsADismiss() = runComposeUiTest {
        val (runner, offered) = offered()
        runner.offerTo(offered, "Add a tile")
        mainClock.advanceTimeBy(500)
        onNodeWithText("Add a tile").performTouchInput { swipeLeft(startX = centerX, endX = centerX - 150f, durationMillis = 400) }
        mainClock.advanceTimeBy(500)
        assertEquals(1, offered.dismissed)
        assertEquals(0, offered.acted)
    }

    @Test
    fun anOfferThatTimesOutReportsNothing() = runComposeUiTest {
        val (runner, offered) = offered()
        runner.offerTo(offered, "Add a tile", within = 4.seconds)
        mainClock.advanceTimeBy(500)
        onNodeWithText("Add a tile").assertExists()
        mainClock.advanceTimeBy(4_500)
        onNodeWithText("Add a tile").assertDoesNotExist()
        assertEquals(0, offered.dismissed)
        assertEquals(0, offered.acted)
    }

    @Test
    fun anOfferReplacedByAnotherNoticeReportsNothing() = runComposeUiTest {
        val (runner, offered) = offered()
        runner.offerTo(offered, "Add a tile")
        mainClock.advanceTimeBy(500)
        runner.offerTo(offered, "Pack applied")
        mainClock.advanceTimeBy(500)
        onNodeWithText("Add a tile").assertDoesNotExist()
        assertEquals(0, offered.dismissed)
    }

    private fun clearOfControls(content: @Composable BoxScope.() -> Unit) = runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT) {
        lateinit var runner: Runner
        lateinit var scope: CoroutineScope
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            runner = rememberRunner(scope)
            WithRunner(runner) {
                Box(Modifier.fillMaxSize()) {
                    content()
                    NoticeHost(runner.notices)
                }
            }
        }
        mainClock.advanceTimeBy(1_000)
        scope.launch { runner.notices.show(Notice("Photo deleted", "Undo", window = 8.seconds)) }
        mainClock.advanceTimeBy(1_000)
        val notice = onNodeWithTag(NOTICE_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val window = Rect(0f, 0f, PHONE_WIDTH.toFloat(), PHONE_HEIGHT.toFloat())
        assertTrue(window.intersect(notice.boundsInWindow) == notice.boundsInWindow, "notice ${notice.boundsInWindow} leaves the window")
        val controlsAndTexts = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) or SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        val covered = onAllNodes(controlsAndTexts, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { !it.isBackdrop(window) && !it.isInside(notice) && it.boundsInWindow.overlaps(notice.boundsInWindow) }
        assertTrue(covered.isEmpty(), "notice ${notice.boundsInWindow} covers ${covered.map { it.boundsInWindow }}")
    }

    private fun SemanticsNode.isBackdrop(window: Rect) = boundsInWindow.width >= window.width && boundsInWindow.height >= window.height

    private fun SemanticsNode.isInside(notice: SemanticsNode): Boolean = generateSequence(this) { it.parent }.any { it.id == notice.id }

    @Test
    fun noticeClearsTheActionButton() = clearOfControls {
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) { NoticeAnchor { Button(onClick = {}) { Text("Photo") } } }
    }

    @Test
    fun noticeClearsTheMediaMenuOverTheActionButton() = clearOfControls {
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) { NoticeAnchor { Button(onClick = {}) { Text("Photo") } } }
        MediaMenuShell(open = true, fabTop = { 96.dp }, onDismiss = {}) {
            Row(Modifier.padding(12.dp)) {
                listOf("Camera", "Gallery").forEach { Button(onClick = {}, Modifier.weight(1f)) { Text(it) } }
            }
        }
    }

    @Test
    fun noticeClearsTheSheetButtons() = clearOfControls {
        FresenceSheet(onDismiss = {}) {
            Text("Send a photo")
            Row { listOf("Camera", "Gallery").forEach { Button(onClick = {}, Modifier.weight(1f)) { Text(it) } } }
        }
    }

    @Test
    fun noticeClearsTheButtonsOfASheetWithNoRoomAbove() = clearOfControls {
        FresenceSheet(onDismiss = {}) {
            Text("Send a photo")
            Spacer(Modifier.height(TALL_SHEET_FILLER.dp))
            Button(onClick = {}, Modifier.fillMaxWidth()) { Text("Send") }
        }
    }

    @Test
    fun aCropErrorCoversNeitherThePreviewNorTheSaveButton() = clearOfControls {
        AvatarCropScreen(ImageBitmap(CROP_PREVIEW_WIDTH, CROP_PREVIEW_HEIGHT), 1f, onSave = {}, onCancel = {}, name = "Nika")
    }

    @Test
    fun aNoticeOnTheVideoFromGalleryScreenCoversNeitherItsTimerNorItsControls() = clearOfControls {
        val maker = object : ClipMaker {
            override suspend fun open(file: String): VideoFile? = null
            override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()
            override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = use("made.mp4")
        }
        ClipFromVideoScreen(directSend(), maker, VideoFile("content://media/picker/trip", 17.seconds, 1920, 1080), onPickAgain = {}, onDismiss = {})
    }

    @Test
    fun aNoticeShownBeforeADialogOpensStaysOnTheScreen() = runComposeUiTest {
        lateinit var runner: Runner
        lateinit var scope: CoroutineScope
        var dialog by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            runner = rememberRunner(scope)
            CompositionLocalProvider(LocalRunner provides runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    Box(Modifier.testTag("screen_host")) { NoticeHost(runner.notices) }
                    if (dialog) FresenceDialog(onDismissRequest = {}, confirmButton = { Text("Done") }, text = { Text("Name") })
                }
            }
        }
        mainClock.advanceTimeBy(500)
        show(runner.notices, scope, Notice("Copied"))
        dialog = true
        mainClock.advanceTimeBy(500)
        assertEquals(1, onAllNodesWithText("Copied").fetchSemanticsNodes().size)
        onAllNodes(hasText("Copied") and hasAnyAncestor(hasTestTag("screen_host"))).assertCountEquals(1)
    }

    @Test
    fun anOpenDialogShowsTheNoticeInsteadOfTheScreen() = runComposeUiTest {
        lateinit var runner: Runner
        lateinit var scope: CoroutineScope
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            runner = rememberRunner(scope)
            CompositionLocalProvider(LocalRunner provides runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    Box(Modifier.testTag("screen_host")) { NoticeHost(runner.notices) }
                    FresenceDialog(onDismissRequest = {}, confirmButton = { Text("Delete") }, text = { Text("Sure?") })
                }
            }
        }
        mainClock.advanceTimeBy(500)
        show(runner.notices, scope, Notice("Copied"))
        assertEquals(1, onAllNodesWithText("Copied").fetchSemanticsNodes().size)
        onAllNodes(hasText("Copied") and hasAnyAncestor(hasTestTag("screen_host"))).assertCountEquals(0)
    }

    private class Slotted(val runner: Runner, val scope: CoroutineScope) {
        var slot by mutableStateOf(true)
        var hold by mutableStateOf(false)
    }

    private fun ComposeUiTest.slotted(): Slotted {
        lateinit var rig: Slotted
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            rig = remember { Slotted(runner, scope) }
            CompositionLocalProvider(LocalRunner provides runner) {
                Box(Modifier.size(400.dp, 800.dp)) {
                    NoticeHost(runner.notices)
                    if (rig.slot) Box(Modifier.testTag("slot")) { NoticeSlot() }
                    if (rig.hold) HoldNotices()
                }
            }
        }
        mainClock.advanceTimeBy(500)
        return rig
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { mainClock.advanceTimeByFrame() }

    @Test
    fun aNoticeShownInASlotThatQuicklyLeavesAndReturnsStillLapsesAndTheNextOneShows() = runComposeUiTest {
        val rig = slotted()
        val notices = rig.runner.notices
        val first = show(notices, rig.scope, Notice("Deleted", "Undo"))
        onAllNodes(hasText("Deleted") and hasAnyAncestor(hasTestTag("slot"))).assertCountEquals(1)
        repeat(3) { cycle ->
            rig.hold = cycle != 1
            frames(3)
            rig.slot = false
            frames(2)
            rig.hold = false
            rig.slot = true
            frames(2)
        }
        mainClock.advanceTimeBy(7_000)
        assertEquals(NoticeResult.LAPSED, first.result)
        val raced = Shown()
        rig.scope.launch { raced.result = notices.show(Notice("Moved", "Undo")) }
        rig.slot = false
        frames(2)
        rig.slot = true
        mainClock.advanceTimeBy(7_000)
        assertEquals(NoticeResult.LAPSED, raced.result)
        val next = show(notices, rig.scope, Notice("Saved"))
        onAllNodes(hasText("Saved") and hasAnyAncestor(hasTestTag("slot"))).assertCountEquals(1)
        mainClock.advanceTimeBy(3_500)
        assertEquals(NoticeResult.LAPSED, next.result)
    }

    @Test
    fun anOpenSheetShowsTheNoticeInsteadOfTheScreen() = runComposeUiTest {
        val (notices, scope) = hosted(sheet = true)
        show(notices, scope, Notice("Copied"))
        assertEquals(1, onAllNodesWithText("Copied").fetchSemanticsNodes().size)
    }

    @Test
    fun aDraggedNoticeKeepsUpWithTheFingerAtEveryMove() = runComposeUiTest {
        val notices = Notices()
        lateinit var scope: CoroutineScope
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            Box(Modifier.size(400.dp, 400.dp)) {
                NoticeHost(notices)
                Box(Modifier.align(Alignment.BottomCenter).size(400.dp, 100.dp).testTag("area"))
            }
        }
        scope.launch { notices.show(Notice("Copied", window = 1.hours)) }
        mainClock.advanceTimeBy(600)
        val text = { onNodeWithText("Copied", useUnmergedTree = true).getBoundsInRoot().left.value }
        val rest = text()
        val tag = onNodeWithTag("area")
        tag.performTouchInput { down(0, Offset(200f, 60f)) }
        for (x in listOf(170f, 140f, 110f, 80f, 50f)) {
            tag.performTouchInput { moveTo(0, Offset(x, 60f), delayMillis = 16) }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            assertEquals(x - 200f, text() - rest, 0.5f, "the notice under a finger moved to ${x - 200f} px")
        }
        tag.performTouchInput { up(0) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertNull(notices.shown)
    }

    private enum class Rest { THROWN, STAYED }

    private class Sample(val at: Long, val away: Offset)

    private class Release(val what: String, val expect: Rest?, val noFlick: Boolean, val drag: Boolean)

    @Test
    fun twitchyTouchesLeaveTheNoticeShownInPlaceOrThrownAwayNeverBetween() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        runComposeUiTest(testTimeout = twitchyTimeout(touches * TWITCHY_SLOW_FACTOR)) { twitchyNotice(touches) }
    }

    private fun ComposeUiTest.twitchyNotice(touches: Int) {
        val notices = Notices()
        lateinit var scope: CoroutineScope
        var area by mutableStateOf(Rect.Zero)
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            val density = LocalDensity.current
            Box(Modifier.size(400.dp, 400.dp)) {
                NoticeHost(notices)
                Box(
                    Modifier.offset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }
                        .size(with(density) { area.width.toDp() }, with(density) { area.height.toDp() })
                        .testTag(TOUCH_AREA),
                )
            }
        }
        fun nodes() = onAllNodesWithTag(NOTICE_TAG).fetchSemanticsNodes(atLeastOneRootRequired = false)
        fun copies() = onAllNodesWithText("Copied", useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        fun corner(): Offset? = copies().firstOrNull()?.boundsInRoot?.topLeft
        val results = mutableListOf<NoticeResult>()
        fun present() {
            scope.launch { results += notices.show(Notice("Copied", window = 1.hours)) }
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        present()
        val pill = nodes().single().boundsInRoot
        val rest = corner()!!
        area = pill.inflate(TOUCH_MARGIN)
        mainClock.advanceTimeByFrame()
        val seed = twitchySeed(TWITCHY_SEED)
        val random = Random(seed)
        val played = mutableMapOf("tapped" to 0, "held" to 0, "thrown" to 0, "stayed" to 0, "caught" to 0, "flicked" to 0)
        fun played(what: String) {
            played[what] = played.getValue(what) + 1
        }
        val samples = mutableListOf<Sample>()
        var previous = ""
        var release: Release? = null
        var judged = 0
        repeat(touches) { touch ->
            if (notices.shown == null) {
                present()
                assertEquals(1, nodes().size, "touch $touch of seed $seed: the next notice shows alone (the touch before: $previous)")
            }
            val caught = (corner()!! - rest).getDistance() > 0.01f || release != null
            if (caught) played("caught")
            samples.clear()
            val downAt = mainClock.currentTime
            val gesture = twitch(onNodeWithTag(TOUCH_AREA), random, TWITCHY_REACH, cancels = true) {
                val now = corner()
                if (notices.shown != null && now != null) samples += Sample(mainClock.currentTime, now - rest)
            }
            val upAt = mainClock.currentTime
            val last = Offset(gesture.net.x, maxOf(0f, gesture.net.y))
            val dragged = gesture.farthest > TOUCH_SLOP + 1f
            val inSlop = gesture.farthest < TOUCH_SLOP - 1f
            val held = upAt - downAt
            val flick = samples.filter { upAt - it.at in 8..FLICK_WINDOW_MS }
                .maxOfOrNull { (last - it.away).getDistance() * 1000f / (upAt - it.at) } ?: 0f
            val onPill = pill.contains(area.topLeft + gesture.start)
            val expect = when {
                caught -> null
                !onPill -> if ("second finger down" in gesture.text) null else Rest.STAYED
                gesture.cancelled -> Rest.STAYED
                gesture.doubled -> if (inSlop) Rest.STAYED else null
                inSlop && held < TAP_MS -> Rest.THROWN
                inSlop && held > LONG_PRESS_MS -> Rest.STAYED
                dragged && (abs(last.x) > DISMISS_DISTANCE + 1f || last.y > DISMISS_DISTANCE + 1f) -> Rest.THROWN
                else -> null
            }
            val what = "touch $touch of seed $seed, ${gesture.text}, let go at $last " +
                "(flick $flick px/s, held $held ms, caught $caught; the touch before: $previous)"
            val short = abs(last.x) <= DISMISS_DISTANCE - 1f && last.y <= DISMISS_DISTANCE - 1f
            val own = onPill && !caught && dragged
            release = Release(what, expect, own && short && flick < DISMISS_VELOCITY / 2, dragged)
            if (own && short && flick > DISMISS_VELOCITY) played("flicked")
            var before: Offset? = null
            var twice: Offset? = null
            repeat(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES)) {
                mainClock.advanceTimeByFrame()
                val shown = copies()
                val now = shown.firstOrNull()?.boundsInRoot?.topLeft
                val rested = release
                if (notices.shown != null) {
                    assertEquals(1, shown.size, "$what shows two notices")
                    if (now == before && before == twice) {
                        val away = now!! - rest
                        assertTrue(away.getDistance() <= 1f, "$what rests $away px from its place with nothing pressed or running")
                        if (rested != null) {
                            assertTrue(rested.expect != Rest.THROWN, "${rested.what} stays in place, a touch like it is thrown away")
                            played(if (rested.drag) "stayed" else "held")
                            release = null
                        }
                    }
                } else if (rested != null) {
                    assertTrue(rested.expect != Rest.STAYED, "${rested.what} is thrown away, a touch like it stays")
                    assertTrue(!rested.noFlick, "${rested.what} is thrown away short of the distance and with no flick")
                    played(if (rested.drag) "thrown" else "tapped")
                    release = null
                }
                twice = before
                before = now
            }
            if (results.size > judged) {
                assertTrue(results.drop(judged).all { it == NoticeResult.DISMISSED }, "$what ends a notice as ${results.drop(judged)}")
                judged = results.size
            }
            previous = gesture.text
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        if (notices.shown != null) {
            assertTrue((corner()!! - rest).getDistance() <= 1f, "the last notice rests in its place")
        } else {
            onNodeWithTag(NOTICE_TAG).assertDoesNotExist()
        }
        if (seed == TWITCHY_SEED) assertTrue(played.values.all { it >= TWITCHY_MIN_PLAYED }, "every kind of touch is played: $played")
    }
}
