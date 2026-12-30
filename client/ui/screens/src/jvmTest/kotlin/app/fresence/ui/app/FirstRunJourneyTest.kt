package app.fresence.ui.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.ui.onboarding.firstCardLayouts
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.report.add
import app.fresence.ui.rooms.OwnName
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.captureToImage
import app.fresence.uikit.captureWindowLayers
import app.fresence.uikit.now
import app.fresence.uikit.oklabDistance
import fresence.content.v1.DeviceKind
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SAMPLE_STATUS = "Example friend"
private const val FOCUS_SETTLE_MS = 1500L
private const val FOCUS_LAYER_MIN_PX = 500
private const val MIN_TAB_STOPS = 7
private const val MAX_TAB_STOPS = 40
private const val MOTION_SAMPLES = 6
private const val CREATING = "Creating your account"
private const val FILL_INSET_PX = 30

private fun newcomer(clock: DemoClock = DemoClock(), config: Config = Config()) = OnboardingAgent(clock, config) { firstCardLayouts(emptyList(), it) }

@OptIn(ExperimentalTestApi::class)
class FirstRunJourneyTest : MainClockTest() {
    private val opened = Channel<IncomingLink>(Channel.UNLIMITED)

    @Test
    fun aColdStartOffersNoInviteBeforeItsRoomsAreRead() = homeOfOneRoom({ it.copy(rooms = emptyList(), roomsLoaded = false) }) { model, read ->
        waitForIdle()
        onNodeWithText("Invite a friend").assertDoesNotExist()
        mainClock.autoAdvance = false
        model.value = read
        val own = "Nika"
        repeat(60) {
            mainClock.advanceTimeByFrame()
            assertTrue(onAllNodesWithText(own).fetchSemanticsNodes().size <= 1, "the home without rooms draws its own card on the way out")
        }
        onNodeWithText("Invite a friend").assertDoesNotExist()
    }

    @Test
    fun theHeaderDoesNotPopOutWhenAColdStartReadsALoneRoom() =
        homeOfOneRoom({ it.copy(rooms = emptyList(), roomsLoaded = false) }, pixels = true) { model, read ->
            waitForIdle()
            val title = onNodeWithText("Fresence", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            fun titleDrawn(): Boolean {
                val pixels = onRoot().captureToImage().toPixelMap()
                val ground = pixels[1, pixels.height / 2].red
                return (title.top.toInt() until title.bottom.toInt()).any { y ->
                    (title.left.toInt() until title.right.toInt()).any { x -> abs(pixels[x, y].red - ground) >= FAINT }
                }
            }
            assertTrue(titleDrawn())
            mainClock.autoAdvance = false
            model.value = read.copy(rooms = read.rooms.map { room -> room.copy(members = room.members.filter { it.account == read.me?.account }) })
            repeat(3) { mainClock.advanceTimeByFrame() }
            assertTrue(titleDrawn(), "the header was cut instead of fading out")
        }

    @Test
    fun theOwnCardDoesNotRiseWhenTheRoomsOfAColdStartAreRead() =
        homeOfOneRoom({ it.copy(rooms = emptyList(), roomsLoaded = false) }, pixels = true, stepped = true) { model, read ->
            repeat(12) { mainClock.advanceTimeByFrame() }
            model.value = read
            val tops = List(90) {
                mainClock.advanceTimeByFrame()
                onRoot().captureToImage()
                onAllNodesWithText("Nika", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.top }.filter { it > 0f }
            }.flatten()
            assertEquals(1, tops.distinct().size, "the own card moved: ${tops.distinct()}")
        }

    @Test
    fun theTwoHomesDoNotShowThroughEachOtherWhenTheLastRoomIsLeft() = homeOfOneRoom({ it }, pixels = true) { model, read ->
        waitForIdle()
        fun faint(): Boolean {
            val pixels = onRoot().captureToImage().toPixelMap()
            val ground = pixels[1, pixels.height / 2].red
            return (BODY_TOP_PX..BODY_BOTTOM_PX step 8).all { y -> (16 until pixels.width - 16 step 8).all { x -> abs(pixels[x, y].red - ground) < FAINT } }
        }
        mainClock.autoAdvance = false
        model.value = read.copy(rooms = emptyList())
        val between = (0 until 30).any {
            mainClock.advanceTimeByFrame()
            faint()
        }
        assertTrue(between, "the leaving home was still drawn when the next one came in")
    }

    @Test
    fun theDockDoesNotSlideWhenTheLastRoomIsLeft() = homeOfOneRoom({ it }) { model, read ->
        waitForIdle()
        mainClock.autoAdvance = false
        model.value = read.copy(rooms = emptyList())
        val tops = mutableListOf<Float>()
        repeat(60) {
            mainClock.advanceTimeByFrame()
            inviteTop()?.let(tops::add)
        }
        assertEquals(1, tops.distinct().size, "the dock moved while it came in: ${tops.distinct()}")
    }

    @Test
    fun desktopFirstLaunchOpensHomeAndMakesTheAccount() = firstLaunch()

    @Test
    fun desktopInviteAtLaunchOpensTheJoinSheetOnceTheAccountExists() = firstLaunch(invited = true)

    @Test
    fun theOwnNameIsEditedInTheCard() = runBare {
        val agent = newcomer()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null && showsDescription("Change name") }
        val generated = agent.model.value.me?.content?.main_card?.name.orEmpty()

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("   ")
        onNodeWithTag("own_name_field").performImeAction()
        waitForIdle()
        assertEquals(generated, agent.model.value.me?.content?.main_card?.name)

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Nika")
        onNodeWithTag("own_name_field").performImeAction()
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me?.content?.main_card?.name == "Nika" }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Nika") }
        onNodeWithContentDescription("Change name").assertDoesNotExist()
    }

    @Test
    fun theOpenNameFieldKeepsTheTypedNameWhenTheAccountArrives() = runBare {
        val demo = newcomer()
        val made = CompletableDeferred<Unit>()
        val roomed = CompletableDeferred<Unit>()
        val agent = object : Agent by demo {
            override suspend fun createAccount(name: String) {
                made.await()
                demo.createAccount(name)
            }

            override suspend fun createRoom(name: String): RoomId {
                roomed.await()
                return demo.createRoom(name)
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsDescription("Change name") && showsText(SAMPLE_STATUS) }

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Nika")
        assertNull(demo.model.value.me)
        made.complete(Unit)
        mainClock.advanceTimeUntil(UI_WAIT_MS) { demo.model.value.me != null }
        waitForIdle()
        onNodeWithTag("own_name_field").assertTextEquals("Nika")
        roomed.complete(Unit)
        mainClock.advanceTimeUntil(UI_WAIT_MS) { demo.model.value.rooms.isNotEmpty() }
        waitForIdle()
        onNodeWithTag("own_name_field").assertTextEquals("Nika")
        assertFalse(showsText("Friends"))
        onNodeWithTag("own_name_field").performImeAction()
        mainClock.advanceTimeUntil(UI_WAIT_MS) { demo.model.value.me?.content?.main_card?.name == "Nika" && showsText("Friends") }
    }

    @Test
    fun theHeaderKeepsTheConfirmedNameWhileTheAccountIsMade() = runBare {
        val demo = newcomer()
        val made = CompletableDeferred<Unit>()
        val arrived = CompletableDeferred<Unit>()
        val agent = object : Agent by demo {
            override suspend fun createAccount(name: String) {
                made.await()
                demo.createAccount(name)
                arrived.await()
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        mainClock.advanceTimeUntil(UI_WAIT_MS) { showsDescription("Change name") && showsText(SAMPLE_STATUS) }
        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Zed Typed")
        onNodeWithTag("own_name_field").performImeAction()
        waitForIdle()

        mainClock.autoAdvance = false
        made.complete(Unit)
        repeat(120) { frame ->
            mainClock.advanceTimeByFrame()
            assertTrue(showsText("Zed Typed"), "frame $frame shows another name")
        }
        assertNotNull(demo.model.value.me)
    }

    @Test
    fun aTouchOutsideTheNameFieldSavesTheNameAndLeavesTheField() = runBare {
        val agent = newcomer()
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null && showsDescription("Change name") && showsText(SAMPLE_STATUS) }

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Nika")
        onNodeWithTag("own_name_field").performTouchInput { click(center) }
        onNodeWithTag("own_name_field").assertExists()
        onRoot().performTouchInput { click(Offset(width - 1f, height / 2f)) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me?.content?.main_card?.name == "Nika" }
        onNodeWithTag("own_name_field").assertDoesNotExist()
    }

    @Test
    fun escapeEndsTheRenameAndDropsWhatWasTyped() = runBare {
        var saved: String? = null
        setContent { OwnName("Quiet Otter", renamable = true) { saved = it } }

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Test")
        onNodeWithTag("own_name_field").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag("own_name_field").assertDoesNotExist()
        onNodeWithText("Quiet Otter").assertExists()
        assertNull(saved)
    }

    @Test
    fun aSavedNameDoesNotFlashTheOldOneBeforeTheCardCatchesUp() = runBare {
        var name by mutableStateOf("Quiet Otter")
        var saved: String? = null
        setContent { OwnName(name, renamable = true) { saved = it } }

        onNodeWithTag("own_name").performClick()
        onNodeWithTag("own_name_field").performTextReplacement("Test")
        onNodeWithTag("own_name_field").performImeAction()
        waitForIdle()
        assertEquals("Test", saved)
        onNodeWithText("Test").assertExists()
        onNodeWithText("Quiet Otter").assertDoesNotExist()
        onNodeWithContentDescription("Change name").assertDoesNotExist()

        name = "Test"
        waitForIdle()
        onNodeWithText("Test").assertExists()
    }

    @Test
    fun fiveTapsOnTheFirstSampleOpenTheDemo() = runBare {
        val agent = newcomer()
        var demos = 0
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false, onDemo = { demos++ })
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText(SAMPLE_STATUS) }
        repeat(4) { onAllNodesWithText(SAMPLE_STATUS)[0].performClick() }
        assertEquals(0, demos)
        onAllNodesWithText(SAMPLE_STATUS)[0].performClick()
        assertEquals(1, demos)
    }

    @Test
    fun theSixthTapOfTheDemoBurstPicksNothing() = runBare {
        val agent = newcomer()
        var picks = 0
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            DemoSwitch(null, { Box(Modifier.fillMaxSize().testTag("picker").clickable { picks++ }) }) { onDemo ->
                TestShell(state, BarePlatform(), actions, computer = false, onDemo = onDemo)
            }
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText(SAMPLE_STATUS) }
        mainClock.autoAdvance = false
        repeat(5) { onAllNodesWithText(SAMPLE_STATUS)[0].performClick() }

        repeat(3) {
            mainClock.advanceTimeBy(300)
            onNodeWithTag("picker").performClick()
        }
        assertEquals(0, picks)

        mainClock.advanceTimeBy(600)
        onNodeWithTag("picker").performClick()
        assertEquals(1, picks)
    }

    @Test
    fun aDesktopShowsACodeInsteadOfItsFreshAccount() = runBare {
        val clock = DemoClock()
        var agent by mutableStateOf(newcomer(clock))
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember(agent) {
                AppState(agent, "test", actions) { agent = newcomer(clock, agent.model.value.config) }
            }
            TestShell(state, BarePlatform(), actions, computer = true)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null && showsText("Sign in") }

        onNodeWithText("Sign in").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.config.linking && agent.model.value.session == SessionState.NoAccount }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Link this computer") }
        assertEquals(null, agent.model.value.me)

        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null }
        assertEquals(false, agent.model.value.config.linking)
    }

    @Test
    fun aCodeAskedAndClosedBeforeTheFirstRoomExistsStillEndsInARoomOfOnesOwn() = runBare {
        val clock = DemoClock()
        val roomAnswer = CompletableDeferred<Unit>()
        fun held(base: OnboardingAgent) = object : Agent by base {
            override suspend fun createRoom(name: String): RoomId {
                roomAnswer.await()
                return base.createRoom(name)
            }
        }
        var agent by mutableStateOf(held(newcomer(clock)))
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember(agent) {
                AppState(agent, "test", actions) { agent = held(newcomer(clock, agent.model.value.config)) }
            }
            TestShell(state, BarePlatform(), actions, computer = true)
        }
        untilFrame { agent.model.value.me != null && showsText("Sign in") }

        onNodeWithText("Sign in").performClick()
        untilFrame { showsText("Link this computer") }
        onNodeWithContentDescription("Back").performClick()
        roomAnswer.complete(Unit)

        untilFrame { agent.model.value.me != null && agent.model.value.rooms.isNotEmpty() }
    }

    @Test
    fun everyKeyboardStopOfTheDesktopFirstHomeDrawsFocusAndAClickLeavesNone() = runSkikoOnMainClock(size = Size(1100f, 2000f)) {
        val agent = newcomer()
        val desktop = object : BarePlatform() {
            override val hasHover = true
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, desktop, actions, computer = true, onDemo = {})
        }
        untilFrame { agent.model.value.me != null && showsText("Invite a friend") && showsDescription("Change name") }
        mainClock.autoAdvance = false

        fun root() = onAllNodes(isRoot()).onFirst()
        fun settled(): IntArray {
            mainClock.advanceTimeBy(FOCUS_SETTLE_MS)
            val map = root().captureToImage().toPixelMap()
            return IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
        }
        val rest = settled()
        val width = root().fetchSemanticsNode().size.width
        val moving = List(MOTION_SAMPLES) { settled() }.flatMap { shot -> rest.indices.filter { rest[it] != shot[it] } }
        val columns = if (moving.isEmpty()) {
            IntRange.EMPTY
        } else {
            moving.minOf { it % width }..moving.maxOf { it % width }
        }
        val rows = if (moving.isEmpty()) {
            IntRange.EMPTY
        } else {
            moving.minOf { it / width }..moving.maxOf { it / width }
        }
        fun IntArray.changedFrom(other: IntArray) = indices.count { this[it] != other[it] && (it % width !in columns || it / width !in rows) }

        fun click(text: String) {
            onAllNodesWithText(text).onFirst().performMouseInput { click() }
            mainClock.advanceTimeBy(FOCUS_SETTLE_MS)
            root().performMouseInput { moveTo(Offset(1f, 1f)) }
        }
        click(SAMPLE_STATUS)
        assertEquals(0, settled().changedFrom(rest), "a mouse click on the sample status left a layer")

        var first: Int? = null
        var stops = 0
        val silent = mutableListOf<String>()
        for (tab in 1..MAX_TAB_STOPS) {
            root().performKeyInput { pressKey(Key.Tab) }
            val shot = settled()
            val node = onAllNodes(isFocused()).fetchSemanticsNodes().singleOrNull()
            if (first != null && node?.id == first) break
            first = first ?: node?.id
            stops++
            val bounds = node?.boundsInRoot
            val drawn = if (bounds == null) {
                shot.changedFrom(rest)
            } else {
                rest.indices.count { shot[it] != rest[it] && Offset((it % width).toFloat(), (it / width).toFloat()) in bounds }
            }
            val control = node == null || SemanticsActions.OnClick in node.config
            val name = node?.config?.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            if (control && drawn < FOCUS_LAYER_MIN_PX) silent += "Tab $tab at $bounds $name"
        }

        assertTrue(first != null && stops in MIN_TAB_STOPS..<MAX_TAB_STOPS, "Tab did not go round the home: $stops stops")
        assertTrue(silent.isEmpty(), "focused stops that draw nothing, of $stops: $silent")
    }

    private fun firstLaunch(invited: Boolean = false) = runBare {
        val clock = DemoClock()
        val agent = newcomer(clock)
        val links = if (invited) {
            flowOf(IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")))
        } else {
            emptyFlow()
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = true, clock = clock, links = links)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") && showsText(SAMPLE_STATUS) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null }
        if (!invited) {
            waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Invite a friend") }
            onNodeWithText("I have an invite").assertExists()
            onNodeWithText("Sign in").assertExists()
        }
        assertTrue(agent.model.value.me?.content?.main_card?.name.orEmpty().isNotBlank())

        if (invited) {
            waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("invited you to Maya's room") }
            onNodeWithText("Join").performClick()
            waitUntil(timeoutMillis = UI_WAIT_MS) { !showsText("Not now") }
            assertTrue(agent.model.value.rooms.any { it.id == Sample.weekend })
        }

        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("Link a computer").assertExists()
        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") }
    }

    @Test
    fun anInviteOpenedBeforeTheAccountSaysItWaitsAndOpensWithTheAccount() {
        val invite = demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")
        waitingAccount { _, release ->
            untilFrame { showsText(SAMPLE_STATUS) }
            opened.trySend(IncomingLink.Invite(invite))
            untilFrame { showsText(INVITE_WAITS) }

            release.complete(Unit)
            untilFrame { showsText("invited you to Maya's room") }
            untilFrame { !showsText(INVITE_WAITS) }
        }
    }

    @Test
    fun theJoinSheetSlidesOffInsteadOfVanishingWhenTheJoinSucceeds() = joinSheetSlidesOffAfter("Join") { agent ->
        assertTrue(agent.model.value.rooms.any { it.id == Sample.weekend })
    }

    @Test
    fun theJoinSheetSlidesOffInsteadOfVanishingOnNotNow() = joinSheetSlidesOffAfter("Not now") { agent ->
        assertTrue(agent.model.value.rooms.none { it.id == Sample.weekend })
    }

    @Test
    fun aSecondInviteOpenedWhileTheFirstSheetLeavesIsShown() = waitingAccount { agent, release ->
        release.complete(Unit)
        untilFrame { agent.model.value.me != null && showsText("Invite a friend") }
        opened.trySend(IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")))
        untilFrame { showsText("invited you to Maya's room") }
        waitForIdle()

        mainClock.autoAdvance = false
        onNodeWithText("Not now").performClick()
        repeat(SHEET_SLIDE_MIN_FRAMES) { mainClock.advanceTimeByFrame() }
        assertTrue(showsText("invited you to Maya's room"), "the first sheet left before the second invite came")
        opened.trySend(IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 2, "Theo's room", "Theo")))
        repeat(SHEET_LEAVES_WITHIN_FRAMES) { mainClock.advanceTimeByFrame() }

        assertTrue(showsText("invited you to Theo's room"), "the second invite was dropped with the first sheet")
    }

    private fun joinSheetSlidesOffAfter(button: String, then: (Agent) -> Unit) = waitingAccount { agent, release ->
        release.complete(Unit)
        untilFrame { agent.model.value.me != null && showsText("Invite a friend") }
        opened.trySend(IncomingLink.Invite(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")))
        untilFrame { showsText("invited you to Maya's room") }
        waitForIdle()
        fun sheetTop() = onAllNodesWithText("Not now").fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y
        val rest = sheetTop()!!

        mainClock.autoAdvance = false
        onNodeWithText(button).performClick()
        val tops = mutableListOf<Float>()
        repeat(SHEET_LEAVES_WITHIN_FRAMES) {
            mainClock.advanceTimeByFrame()
            sheetTop()?.let(tops::add)
        }

        val sliding = tops.filter { it > rest + 1f }
        assertTrue(sliding.size >= SHEET_SLIDE_MIN_FRAMES, "the sheet left its place $rest in one frame: $tops")
        assertTrue(sliding.zipWithNext().all { (a, b) -> b >= a }, "the leaving sheet turned back: $sliding")
        assertTrue(sheetTop() == null, "the sheet stayed after $button")
        then(agent)
    }

    @Test
    fun aCutInviteOpenedBeforeTheAccountSaysSoAtOnce() {
        waitingAccount { agent, release ->
            untilFrame { showsText(SAMPLE_STATUS) }
            opened.trySend(IncomingLink.Invite("https://fresence.ug3n.com/join"))
            untilFrame { showsText(INVITE_CUT) }
            untilFrame { !showsText(INVITE_CUT) }

            release.complete(Unit)
            untilFrame { agent.model.value.me != null && showsText("Invite a friend") }
            onNodeWithText(INVITE_CUT).assertDoesNotExist()
        }
    }

    @Test
    fun theInviteDockIsInPlaceFromTheFirstFrameOnAFirstLaunch() = inviteDockNeverMoves(account = false)

    @Test
    fun theInviteDockIsInPlaceFromTheFirstFrameWhenTheAccountAlreadyExists() = inviteDockNeverMoves(account = true)

    private fun inviteDockNeverMoves(account: Boolean) = runBare {
        val agent = newcomer()
        if (account) {
            kotlinx.coroutines.runBlocking {
                agent.createAccount("Quiet Otter")
                agent.createRoom("Friends")
            }
        }
        mainClock.autoAdvance = false
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            Box(Modifier.size(PhoneWidth, PhoneHeight)) { TestShell(state, BarePlatform(), actions, computer = false) }
        }
        val tops = mutableListOf<Float>()
        repeat(120) {
            mainClock.advanceTimeByFrame()
            inviteTop()?.let(tops::add)
        }
        assertTrue(tops.isNotEmpty(), "the invite dock never showed")
        assertEquals(1, tops.distinct().size, "the invite dock moved: $tops")
    }

    @Test
    fun theCardsRunUnderTheInviteDockInsteadOfBeingCutAboveIt() {
        val gaps = mutableListOf<Float>()
        accountArrival {
            val dock = inviteTop() ?: return@accountArrival
            val list = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                .fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.bottom } ?: return@accountArrival
            gaps += dock - list
        }
        assertTrue(gaps.isNotEmpty(), "the invite dock never showed over the cards")
        assertTrue(gaps.all { it <= 0f }, "the cards end above the invite dock by ${gaps.max()} px")
    }

    @Test
    fun theOwnDeviceTileKeepsThisDeviceInsteadOfAComputerWhileTheAccountIsMade() {
        var preview: Boolean? = null
        accountArrival {
            assertTrue(!showsText("Computer"), "the own device tile showed a computer")
            if (preview == null) preview = showsText(THIS_DEVICE)
        }
        assertEquals(true, preview, "the preview card did not name this device")
    }

    @Test
    fun thePhotoButtonDoesNotFlashOverTheInviteDockWhenTheAccountAppears() = accountArrival {
        assertTrue(!showsDescription("Photos and clips"), "the photo button showed over the invite dock")
    }

    @Test
    fun signInAndTheInviteDockDoNotWaitForTheAccount() = waitingAccount { agent, _ ->
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Sign in") && showsText("I have an invite") }
        onNodeWithText(CREATING).assertIsNotEnabled()
        assertNull(agent.model.value.me)
    }

    @Test
    fun theSampleTilesDoNotBlinkWhenTheOwnRoomReplacesTheHomeWithoutRooms() {
        val images = mutableListOf<PixelMap>()
        val headers = mutableListOf<IntArray>()
        var tiles: Rect? = null
        accountArrival(pixels = true) {
            images += captureWindowLayers()
            headers += header()
            if (tiles == null) {
                val status = onAllNodesWithText(SAMPLE_STATUS).onFirst().fetchSemanticsNode().boundsInRoot
                tiles = Rect(0f, status.bottom, PHONE_WIDTH_PX.toFloat(), status.bottom + SAMPLE_TILES_PX)
            }
        }
        val swap = headers.indexOfFirst { !it.contentEquals(headers.first()) }
        assertTrue(swap > 0, "the title never changed")
        val trace = FrameTrace(1f, images.first().let { it.width to it.height }).also { it.images += images }
        trace.assertNoBlink("sample tiles", assertNotNull(tiles), window = swap - 1..<images.size)
    }

    @Test
    fun theInviteButtonStaysWhereItIsWhenTheOwnRoomReplacesTheHomeWithoutRooms() = inviteStaysPut(wide = false)

    @Test
    fun theInviteUnderTheOwnCardStaysWhereItIsWhenTheFirstRoomArrivesInAWideWindow() = inviteStaysPut(wide = true)

    private fun inviteStaysPut(wide: Boolean) {
        val places = mutableListOf<Rect>()
        val headers = mutableListOf<IntArray>()
        accountArrival(pixels = true, wide = wide) {
            headers += header()
            places += mainButton().boundsInRoot
        }
        val swap = headers.indexOfFirst { !it.contentEquals(headers.first()) }
        assertTrue(swap > 0, "the title never changed")
        val after = places.drop(swap - 1).distinct()
        assertEquals(1, after.size, "the invite button moved: $after")
    }

    @Test
    fun theInviteDockDoesNotDimWhenTheOwnRoomReplacesTheHomeWithoutRooms() {
        val docks = mutableListOf<Color>()
        accountArrival(pixels = true) { dockBesideInvite()?.let(docks::add) }
        val settled = docks.last()
        val farthest = docks.maxBy { oklabDistance(it, settled) }
        assertTrue(oklabDistance(farthest, settled) < 2f, "the dock went through $farthest on its way to $settled")
    }

    @Test
    fun theInviteButtonSaysTheAccountIsBeingMadeAndBecomesReadyWithoutASnap() {
        val fills = mutableListOf<Color>()
        val labels = mutableSetOf<String>()
        accountArrival(pixels = true) {
            val button = mainButton()
            labels += button.config[SemanticsProperties.Text].first().text
            fills += onRoot().captureToImage().toPixelMap()[button.boundsInRoot.left.toInt() + FILL_INSET_PX, button.boundsInRoot.center.y.toInt()]
        }
        val whole = oklabDistance(fills.first(), fills.last())
        val step = fills.zipWithNext(::oklabDistance).max()
        assertTrue(step < whole / 2, "the button fill jumped $step of $whole in one frame")
        assertEquals(setOf(CREATING, "Invite a friend"), labels)
    }

    @Test
    fun theOwnNameDoesNotShowTwiceWhenTheOwnRoomReplacesTheHomeWithoutRooms() {
        val tops = mutableSetOf<Float>()
        accountArrival { onAllNodesWithTag("own_name").fetchSemanticsNodes().mapTo(tops) { it.boundsInRoot.top } }
        assertEquals(1, tops.size, "the own name was drawn at $tops")
    }

    @Test
    fun theHeaderNeverShowsBothTitlesWhenTheOwnRoomReplacesTheHomeWithoutRooms() {
        val headers = mutableListOf<IntArray>()
        accountArrival(pixels = true) { headers += header() }
        val before = headers.first()
        val after = headers.last()
        headers.forEachIndexed { frame, now ->
            assertTrue(now.contentEquals(before) || now.contentEquals(after), "frame $frame draws a header that is neither title alone")
        }
    }

    @Test
    fun theWaitingTilesOfTheOwnCardDoNotPopInWhenTheFirstRoomReplacesTheHomeInAWideWindow() {
        val cards = mutableListOf<IntArray>()
        val headers = mutableListOf<IntArray>()
        accountArrival(pixels = true, wide = true, early = true) {
            headers += header()
            cards += onRoot().captureToImage().toPixelMap(OWN_CARD_LEFT_PX, OWN_TILES_TOP_PX, OWN_TILES_WIDTH_PX, OWN_TILES_HEIGHT_PX).buffer.copyOf()
        }
        val swap = headers.indexOfFirst { !it.contentEquals(headers.first()) }
        assertTrue(swap > 0, "the title never changed")
        val changed = cards[swap].indices.count { channelStep(cards[swap][it], cards[swap - 1][it]) > FADE_STEP } / cards[swap].size.toFloat()
        assertTrue(changed < POP_SHARE, "the swap redrew ${(changed * 100).toInt()}% of the own tiles in one frame")
    }

    @Test
    fun theOwnCardDoesNotJumpWhenTheFirstRoomArrivesBeforeTheCardHasLanded() {
        val tops = mutableListOf<Float>()
        var swappedAt: Float? = null
        accountArrival(early = true) {
            val top = onAllNodesWithTag("own_name").fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: return@accountArrival
            tops += top
            if (swappedAt == null && invite() != null) swappedAt = top
        }
        assertTrue(assertNotNull(swappedAt) > tops.last() + 1f, "the room arrived after the card had landed at ${tops.last()}")
        val jump = tops.zipWithNext { a, b -> abs(a - b) }.max()
        assertTrue(jump < CARD_STEP_PX, "the own card jumped $jump px in one frame")
    }

    @Test
    fun theCardOfAFriendWhoWaitedInARowOpensThereAndTheSamplesDoNotJump() = runBare {
        val clock = DemoClock()
        val base = newcomer(clock)
        val sample = sampleModel(clock.now())
        val stage = MutableStateFlow(0)
        fun AppModel.withFriend(at: Int): AppModel {
            val room = rooms.firstOrNull()?.takeIf { at > 0 } ?: return this
            val theo = sample.rooms.first { it.id == Sample.friends }.members.first { it.account == Sample.theo }
            val card = sample.cards.getValue(Sample.friends).getValue(Sample.theo)
            return copy(
                rooms = listOf(room.copy(members = room.members + theo)),
                people = people + (Sample.theo to sample.people.getValue(Sample.theo)),
                cards = if (at == 1) cards else cards + (room.id to (cards[room.id].orEmpty() + (Sample.theo to card))),
            )
        }
        val seen = MutableStateFlow(base.model.value)
        val agent = object : Agent by base {
            override val model = seen
        }
        setContent {
            LaunchedEffect(Unit) { combine(base.model, stage) { model, at -> model.withFriend(at) }.collect { seen.value = it } }
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            Box(Modifier.size(PhoneWidth, PhoneHeight)) { TestShell(state, PhotoPlatform(), actions, computer = false, clock = clock) }
        }
        untilFrame { showsText("Invite a friend") }
        stage.value = 1
        untilFrame { showsText("Opening their card") }
        waitForIdle()
        fun top(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().minOfOrNull { it.positionInRoot.y }
        val row = assertNotNull(top("Opening their card"))
        val before = assertNotNull(top(SAMPLE_STATUS))

        mainClock.autoAdvance = false
        stage.value = 2
        val tops = mutableListOf<Pair<Float?, Float?>>()
        repeat(150) {
            mainClock.advanceTimeByFrame()
            tops += top("Theo") to top(SAMPLE_STATUS)
        }

        val friend = tops.mapNotNull { it.first }
        assertTrue(friend.isNotEmpty() && friend.all { abs(it - row) < ROW_REACH_PX }, "the card left its row at $row: $friend")
        assertTrue(friend.zipWithNext().all { (a, b) -> abs(a - b) <= CARD_STEP_PX }, "the friend jumped: $friend")
        val samples = listOf(before) + tops.map { it.second }.takeWhile { it != null }.filterNotNull()
        assertTrue(samples.zipWithNext().all { (a, b) -> b - a > -SAMPLE_STEP_PX }, "the samples jumped up: $samples")
        assertNull(tops.last().second, "the samples stayed")
    }

    private fun channelStep(a: Int, b: Int) = listOf(0, 8, 16).maxOf { abs((a shr it and 0xff) - (b shr it and 0xff)) }

    private fun ComposeUiTest.header(): IntArray = onRoot().captureToImage().toPixelMap(0, 0, PHONE_WIDTH_PX, HEADER_PX).buffer.copyOf()

    private fun ComposeUiTest.invite(): Rect? =
        onAllNodesWithText("Invite a friend").fetchSemanticsNodes().map { it.boundsInRoot }.firstOrNull { it.width > 0f }

    private fun ComposeUiTest.mainButton(): SemanticsNode =
        onAllNodes(hasText(CREATING) or hasText("Invite a friend")).fetchSemanticsNodes().first { it.boundsInRoot.width > 0f }

    private fun ComposeUiTest.inviteTop(): Float? = invite()?.top

    private fun ComposeUiTest.dockBesideInvite(): Color? {
        val button = invite() ?: return null
        return onRoot().captureToImage().toPixelMap()[button.left.toInt() - DOCK_BESIDE_INVITE_PX, button.center.y.toInt()]
    }

    private fun homeOfOneRoom(
        start: (AppModel) -> AppModel,
        pixels: Boolean = false,
        stepped: Boolean = false,
        body: ComposeUiTest.(MutableStateFlow<AppModel>, AppModel) -> Unit,
    ) = (if (pixels) ::runPixels else ::runBare) {
        mainClock.autoAdvance = !stepped
        val base = SampleAgent(DemoClock())
        val read = base.model.value.copy(rooms = base.model.value.rooms.take(1))
        val shown = MutableStateFlow(start(read))
        val agent = object : Agent by base {
            override val model = shown
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            Box(Modifier.size(PhoneWidth, PhoneHeight)) { TestShell(state, PhotoPlatform(), actions, computer = false) }
        }
        body(shown, read)
    }

    private fun runBare(block: ComposeUiTest.() -> Unit) = runEagerOnMainClock { block() }

    private fun runPixels(block: ComposeUiTest.() -> Unit) = runEagerOnMainClock { block() }

    private fun accountArrival(pixels: Boolean = false, wide: Boolean = false, early: Boolean = false, eachFrame: ComposeUiTest.() -> Unit) =
        (if (pixels) ::runPixels else ::runBare) {
            val clock = DemoClock()
            val base = newcomer(clock)
            val release = CompletableDeferred<Unit>()
            val agent = object : Agent by base {
                override suspend fun createAccount(name: String) {
                    release.await()
                    base.createAccount(name)
                }
            }
            mainClock.autoAdvance = !early
            setContent {
                val actions = rememberCoroutineScope()
                val state = remember { AppState(agent, "test", actions) {} }
                Box(if (wide) Modifier.size(WindowWidth, WindowHeight) else Modifier.size(PhoneWidth, PhoneHeight)) {
                    TestShell(state, PhotoPlatform(), actions, computer = wide, clock = clock)
                }
            }
            if (early) untilOwnCardRises() else waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Settings") && showsText(SAMPLE_STATUS) }

            mainClock.autoAdvance = false
            eachFrame()
            release.complete(Unit)
            var settled = 0
            repeat(2_000) {
                if (settled > 60) return@repeat
                mainClock.advanceTimeByFrame()
                eachFrame()
                if (agent.model.value.me != null && showsText("Invite a friend")) settled++
            }
            assertTrue(settled > 60, "the account never appeared")
        }

    private fun ComposeUiTest.untilOwnCardRises() {
        fun top() = onAllNodesWithTag("own_name").fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
        var hidden: Float? = null
        untilFrame {
            val now = top()
            if (hidden == null) hidden = now
            now != null && now < hidden!! - 1f
        }
    }

    // A notice counts its window in frames, so an idle wait with a running clock runs past it.
    private fun ComposeUiTest.untilFrame(check: () -> Boolean) {
        mainClock.autoAdvance = false
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            check()
        }
        mainClock.autoAdvance = true
    }

    private fun waitingAccount(body: ComposeUiTest.(Agent, CompletableDeferred<Unit>) -> Unit) = runBare {
        val clock = DemoClock()
        val release = CompletableDeferred<Unit>()
        val base = newcomer(clock)
        val agent = object : Agent by base {
            override suspend fun createAccount(name: String) {
                release.await()
                base.createAccount(name)
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false, clock = clock, links = opened.receiveAsFlow())
        }
        body(agent, release)
    }
}

private const val FAINT = 48 / 255f
private const val BODY_TOP_PX = 80
private const val BODY_BOTTOM_PX = 560
private val PhoneWidth = 400.dp
private val PhoneHeight = 760.dp
private val WindowWidth = 1280.dp
private val WindowHeight = 900.dp
private const val OWN_CARD_LEFT_PX = 28
private const val OWN_TILES_TOP_PX = 124
private const val OWN_TILES_WIDTH_PX = 354
private const val OWN_TILES_HEIGHT_PX = 270
private const val POP_SHARE = 0.1f
private const val FADE_STEP = 10
private const val CARD_STEP_PX = 10f
private const val SAMPLE_STEP_PX = 24f
private const val SAMPLE_TILES_PX = 120f
private const val ROW_REACH_PX = 60f
private const val DOCK_BESIDE_INVITE_PX = 6
private const val SHEET_LEAVES_WITHIN_FRAMES = 120
private const val SHEET_SLIDE_MIN_FRAMES = 3
private const val PHONE_WIDTH_PX = 400
private const val HEADER_PX = 48

private const val INVITE_WAITS = "The invite will open once your account is ready"
private const val INVITE_CUT = "The link is cut off or not an invite"
private const val THIS_DEVICE = "This device"

private class PhotoPlatform : BarePlatform() {
    override val deviceName = THIS_DEVICE
    override val deviceKind = DeviceKind.DEVICE_KIND_PHONE

    override val photoSources: PhotoSources = object : PhotoSources {
        override val sources = listOf(PhotoSource.FILE)

        override suspend fun pick(source: PhotoSource): String? = null
    }
}
