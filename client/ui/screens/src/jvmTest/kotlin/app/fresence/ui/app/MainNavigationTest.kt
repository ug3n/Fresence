package app.fresence.ui.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomId
import app.fresence.ui.PageLoading
import app.fresence.ui.feedback.marked
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rememberSpread
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FRAME_SCREEN
import app.fresence.uikit.FrameCount
import app.fresence.uikit.captureToImage
import app.fresence.uikit.position
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MainNavigationTest : MainClockTest() {
    private fun runBare(effectContext: CoroutineContext = EmptyCoroutineContext, block: ComposeUiTest.() -> Unit) = runOnMainClock(effectContext) { block() }

    private class DevicesShell(deviceCount: Int, val computer: Boolean) {
        private val clock = DemoClock()
        private val sample = sampleModel(clock.now())
        private val me = checkNotNull(sample.me)
        private val agent = SampleAgent(clock, sample.copy(me = me.copy(devices = me.devices.take(deviceCount))))
        lateinit var state: AppState

        fun openDevices(test: ComposeUiTest) = with(test) {
            setContent {
                val actions = rememberCoroutineScope()
                state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
                TestShell(state, BarePlatform(), actions, computer = computer, clock = clock)
            }
            onNodeWithContentDescription("Settings").performClick()
            waitForIdle()
            onAllNodesWithText("Devices").onFirst().performClick()
            waitForIdle()
            assertTrue(showsText("Link a device"), "the devices page is open")
        }
    }

    private fun ComposeUiTest.joinAnotherFromDevices(computer: Boolean) {
        val shell = DevicesShell(deviceCount = 1, computer)
        shell.openDevices(this)

        onNodeWithText("I already use Fresence").performScrollTo().performClick()
        waitForIdle()

        assertTrue(shell.state.linkShown || shell.state.leaveAsked.isNotEmpty(), "linking did not start")
        onNodeWithText("Link a device").assertDoesNotExist()
    }

    @Test
    fun theOnlyDeviceOfAnAccountCanJoinAnotherFromItsDevicesPage() = runBare { joinAnotherFromDevices(computer = false) }

    @Test
    fun theOnlyComputerOfAnAccountCanJoinAnotherFromItsDevicesSection() = runBare { joinAnotherFromDevices(computer = true) }

    @Test
    fun anAccountWithTwoDevicesOffersNoOtherAccountToJoin() = runBare {
        DevicesShell(deviceCount = 2, computer = false).openDevices(this)

        onNodeWithText("I already use Fresence").assertDoesNotExist()
    }

    @Test
    fun reportsOpenedFromAboutReturnToAbout() = runBare {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val platform = object : BarePlatform() {
            override val sentReports = MemorySentReports()
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, platform, actions, computer = false, clock = clock)
        }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("My reports") }
        onNodeWithText("My reports").performScrollTo().performClick()
        waitForIdle()
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        onNodeWithText("Security and encryption").assertExists()
    }

    @Test
    fun aRouteChangeNamesTheNewScreenAndMarksThePushWhileItRuns() = runBare {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val marked = mutableMapOf<String, String?>()
        val platform = object : BarePlatform() {
            override fun markFrameState(key: String, value: String?) {
                marked[key] = value
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, platform, actions, computer = false, clock = clock)
        }
        waitForIdle()
        assertEquals("home", marked[FRAME_SCREEN])
        assertNull(marked[FRAME_ACTION])

        mainClock.autoAdvance = false
        onNodeWithContentDescription("Settings").performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals("settings", marked[FRAME_SCREEN])
        assertEquals("route_push", marked[FRAME_ACTION])

        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals("settings", marked[FRAME_SCREEN])
        assertNull(marked[FRAME_ACTION])

        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
        assertEquals("about", marked[FRAME_SCREEN])
    }

    @Test
    fun homeStaysComposedUnderAPushedPageAndOutOfItsSemantics() = runBare {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val marked = mutableMapOf<String, String?>()
        val platform = object : BarePlatform() {
            override fun markFrameState(key: String, value: String?) {
                marked[key] = value
            }
        }
        setContent {
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, platform, actions, computer = false, clock = clock)
        }
        waitForIdle()
        val tilesAtHome = marked[FrameCount.TILES.key]
        assertNotEquals("0", tilesAtHome)

        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        assertEquals(tilesAtHome, marked[FrameCount.TILES.key])
        onNodeWithContentDescription("Settings").assertDoesNotExist()

        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(tilesAtHome, marked[FrameCount.TILES.key])
        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun backDuringAPushGoesToThePageUnderTheIncomingOne() = runBare {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val back = TestBack()
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false, clock = clock)
        }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo()
        mainClock.autoAdvance = false
        onNodeWithText("About Fresence").performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(showsText("About Fresence") && showsText("Security and encryption"))

        back.back()
        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(showsText("About Fresence"))
        assertFalse(showsText("Security and encryption"))
    }

    @Test
    fun anEditorOpenedFromSecurityReturnsAlongThePathItCameBy() = runBare {
        val shell = StackShell().also { it.show(this) }
        openSecurity()
        onNodeWithText("Friends see what you publish").performScrollTo().performClick()
        waitForIdle()
        assertEquals("editor", shell.screen)
        for (screen in listOf("security", "about", "settings", "home")) {
            shell.back.back()
            waitForIdle()
            assertEquals(screen, shell.screen)
        }
        assertFalse(shell.back.taken)
    }

    @Test
    fun thePackPickerIsAPageAndBackReturnsToTheEditor() = runBare {
        val shell = StackShell().also { it.show(this) }
        openSecurity()
        onNodeWithText("Friends see what you publish").performScrollTo().performClick()
        waitForIdle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Choose a pack") }
        onNodeWithText("Choose a pack").performClick()
        waitForIdle()
        assertEquals("packs", shell.screen)
        onNodeWithText("Sets").assertExists()
        shell.back.back()
        waitForIdle()
        assertEquals("editor", shell.screen)
        onNodeWithText("Sets").assertDoesNotExist()
        shell.back.back()
        waitForIdle()
        assertEquals("security", shell.screen)
    }

    @Test
    fun devicesOpenedFromSecurityReturnToSecurity() = runBare {
        val shell = StackShell().also { it.show(this) }
        openSecurity()
        onNodeWithText("An unlocked device is you").performScrollTo().performClick()
        waitForIdle()
        assertEquals("devices", shell.screen)
        shell.back.back()
        waitForIdle()
        assertEquals("security", shell.screen)
    }

    @Test
    fun reportsFromANotificationSitOnTheirUsualPath() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings, HomeRoute.Lifetimes))
        pages.reset(ReportsPath)
        val shown = generateSequence { pages.top.also { pages.pop() } }.take(4).toList()
        assertEquals(listOf(HomeRoute.Reports, HomeRoute.About, HomeRoute.Settings, HomeRoute.Home), shown)
    }

    @Test
    fun aRoomFromANotificationShowsHomeAndBackLeavesTheApp() = runBare {
        val shell = StackShell().also { it.show(this) }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("Photos and clips").performScrollTo().performClick()
        waitForIdle()
        assertEquals("lifetimes", shell.screen)

        shell.roomOpens.tryEmit(shell.agent.model.value.rooms.last().id)
        waitForIdle()
        assertEquals("home", shell.screen)
        assertFalse(shell.back.taken)
    }

    @Test
    fun theStackSurvivesRecreation() = runBare {
        val shell = StackShell()
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var shown by mutableStateOf(true)
        setContent {
            if (shown) CompositionLocalProvider(LocalSaveableStateRegistry provides registry) { shell.Content() }
        }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()

        runOnIdle {
            registry = SaveableStateRegistry(registry.performSave()) { true }
            shown = false
        }
        waitForIdle()
        shown = true
        waitForIdle()
        assertEquals("about", shell.screen)
        shell.back.back()
        waitForIdle()
        assertEquals("settings", shell.screen)
    }

    @Test
    fun homeAtRestLeavesBackToTheSystem() = runBare {
        val shell = StackShell().also { it.show(this) }
        waitForIdle()
        assertFalse(shell.back.taken)
    }

    @Test
    fun aLayerOpenOnTheTopPageTakesBackBeforeThePage() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Editor()))
        var selected by mutableStateOf(true)
        val back = host(pages) { route -> if (route == HomeRoute.Editor()) BackHandler(selected) { selected = false } }
        back.back()
        waitForIdle()
        assertFalse(selected)
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor()), pages.entries)
        back.back()
        waitForIdle()
        assertEquals(listOf(HomeRoute.Home), pages.entries)
    }

    @Test
    fun aLayerLeftOpenOnACoveredPageDoesNotTakeBack() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Editor()))
        var selected by mutableStateOf(true)
        val back = host(pages) { route -> if (route == HomeRoute.Editor()) BackHandler(selected) { selected = false } }
        runOnIdle { pages.open(HomeRoute.Integrations) }
        waitForIdle()
        back.back()
        waitForIdle()
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor()), pages.entries)
        assertTrue(selected)
    }

    private fun ComposeUiTest.openRoomFromSettings(room: String) {
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onAllNodesWithText("Rooms").onFirst().performClick()
        waitForIdle()
        onNodeWithText(room).performScrollTo().performClick()
        waitForIdle()
    }

    @Test
    fun aRoomInWideSettingsOpensThereAndTheHomeKeepsItsRoom() = runBare {
        val shell = StackShell(computer = true).also { it.show(this) }
        waitForIdle()
        onNodeWithTag("room_title").assertTextContains("Friends", substring = true)

        openRoomFromSettings("Weekend")
        assertEquals("settings", shell.screen)
        onAllNodesWithContentDescription("Back").assertCountEquals(2)
        onAllNodesWithContentDescription("Back")[1].performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Back").assertCountEquals(1)
        onAllNodesWithContentDescription("Back")[0].performClick()
        waitForIdle()

        assertEquals("home", shell.screen)
        onNodeWithTag("room_title").assertTextContains("Friends", substring = true)
    }

    @Test
    fun aRoomInPhoneSettingsOpensAsAPageAndBackReturnsToTheRooms() = runBare {
        val shell = StackShell().also { it.show(this) }
        openRoomFromSettings("Weekend")
        assertEquals("room_page", shell.screen)

        shell.back.back()
        waitForIdle()
        assertEquals("rooms", shell.screen)
    }

    @Test
    fun aRoomInNarrowSettingsOnAComputerOpensAsAPageAndBackReturnsToTheRooms() = runSkikoOnMainClock(size = Size(NARROW_WIDTH, NARROW_HEIGHT)) {
        val shell = StackShell(computer = true).also { it.show(this) }
        openRoomFromSettings("Weekend")
        assertEquals("room_page", shell.screen)

        shell.back.back()
        waitForIdle()
        assertEquals("rooms", shell.screen)
    }

    @Test
    fun aCoveredPageIsOutOfSemanticsAndRefusesFocus() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val field = FocusRequester()
        var focused = false
        host(pages) { route ->
            if (route == HomeRoute.Settings) {
                Text("Settings page")
                Box(Modifier.size(10.dp).focusRequester(field).onFocusChanged { focused = it.isFocused }.focusable())
            }
        }
        assertTrue(showsText("Settings page"))
        runOnIdle { pages.open(HomeRoute.About) }
        waitForIdle()
        assertFalse(showsText("Settings page"))
        runOnIdle { field.requestFocus() }
        waitForIdle()
        assertFalse(focused)
    }

    @Test
    fun twoBacksFromSecurityFindSettingsWhereItWasScrolled() = runBare {
        val shell = StackShell().also { it.show(this) }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo()
        waitForIdle()
        val scrolled = onNodeWithText("About Fresence").fetchSemanticsNode().boundsInRoot.top
        onNodeWithText("About Fresence").performClick()
        waitForIdle()
        onNodeWithText("Security and encryption").performScrollTo().performClick()
        waitForIdle()
        repeat(2) {
            shell.back.back()
            waitForIdle()
        }
        assertEquals("settings", shell.screen)
        assertEquals(scrolled, onNodeWithText("About Fresence").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun aSecondBackDuringALeavePopsTheNextPage() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About))
        val back = host(pages) {}
        mainClock.autoAdvance = false
        back.back()
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About), pages.layers.toList())
        back.back()
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(listOf(HomeRoute.Home), pages.entries)
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList())
    }

    @Test
    fun aPoppedPageOpensAgainWithoutItsSavedState() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var taps: MutableIntState? = null
        host(pages) { route -> if (route == HomeRoute.Settings) taps = rememberSaveable { mutableIntStateOf(0) } }
        runOnIdle { taps!!.intValue = 3 }
        runOnIdle { pages.pop() }
        waitForIdle()
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList())
        runOnIdle { pages.open(HomeRoute.Settings) }
        waitForIdle()
        assertEquals(0, taps!!.intValue)
    }

    @Test
    fun aPushDuringALeaveMovesThePageUnderWithoutAJumpAndKeepsItsTilesGateThroughTheMoves() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var homeTiles: State<Boolean>? = null
        host(pages) { route -> if (route == HomeRoute.Home) homeTiles = LocalTilesShown.current }
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        mainClock.autoAdvance = false
        pages.pop()
        repeat(6) { mainClock.advanceTimeByFrame() }
        pages.open(HomeRoute.Editor())
        var last = pageLeft("route_Home")
        repeat(60) { frame ->
            mainClock.advanceTimeByFrame()
            val left = pageLeft("route_Home")
            assertTrue(abs(left - last) < width * 0.1f, "Home jumped from $last to $left px in frame $frame")
            assertFalse(homeTiles!!.value, "Home tiles run in frame $frame: the gate it had under Settings changed during the moves")
            last = left
        }
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor()), pages.layers.toList())
    }

    @Test
    fun aLeavingPageOpenedAgainComesBackOnTop() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        host(pages) {}
        mainClock.autoAdvance = false
        pages.pop()
        repeat(3) { mainClock.advanceTimeByFrame() }
        pages.open(HomeRoute.Editor())
        repeat(3) { mainClock.advanceTimeByFrame() }
        pages.open(HomeRoute.Settings)
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(pages.entries, pages.layers.toList())
    }

    @Test
    fun aPageOpenedAgainAsItsLeaveEndsKeepsItsState() {
        for (late in 0..2) {
            runBare {
                val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
                var taps: MutableIntState? = null
                var registry by mutableStateOf(SaveableStateRegistry(null) { true })
                var shown by mutableStateOf(true)
                setContent {
                    if (shown) {
                        CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                            TileTime(DemoClock().now()) {
                                PageHost(pages, tween(160, easing = LinearEasing)) { route ->
                                    if (route == HomeRoute.Settings) taps = rememberSaveable { mutableIntStateOf(0) }
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                mainClock.autoAdvance = false
                pages.pop()
                while (HomeRoute.Settings in pages.layers && pages.position(HomeRoute.Settings).value < 0.85f) mainClock.advanceTimeByFrame()
                repeat(late) { mainClock.advanceTimeByFrame() }
                pages.open(HomeRoute.Settings)
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(pages.entries, pages.layers.toList(), "opened again $late frames late")
                assertEquals(0f, pageLeft("route_Settings"), "opened again $late frames late")
                runOnIdle { taps!!.intValue = 3 }
                runOnIdle {
                    registry = SaveableStateRegistry(registry.performSave()) { true }
                    shown = false
                }
                waitForIdle()
                shown = true
                waitForIdle()
                assertEquals(3, taps!!.intValue, "opened again $late frames late")
            }
        }
    }

    @Test
    fun aCoveredPageLosesFocus() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val field = FocusRequester()
        var focused = false
        host(pages) { route ->
            if (route == HomeRoute.Settings) Box(Modifier.size(10.dp).focusRequester(field).onFocusChanged { focused = it.isFocused }.focusable())
        }
        runOnIdle { field.requestFocus() }
        waitForIdle()
        assertTrue(focused)
        runOnIdle { pages.open(HomeRoute.About) }
        waitForIdle()
        assertFalse(focused)
    }

    @Test
    fun aRoomPageOnAPhoneIsAStackRouteTheSwipePreviews() = runBare {
        val shell = StackShell().also { it.show(this) }
        openRoomPage()
        assertEquals("room_page", shell.screen)
        assertTrue(shell.back.taken)
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        mainClock.autoAdvance = false
        shell.back.dispatch(BackFixture.Event(BackFixture.Phase.STARTED, 0f, NavigationEvent.EDGE_LEFT, 0f, 0L))
        mainClock.advanceTimeByFrame()
        shell.back.dispatch(BackFixture.Event(BackFixture.Phase.PROGRESSED, HELD_PROGRESS, NavigationEvent.EDGE_LEFT, 0f, 16L))
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        assertEquals(HELD_PROGRESS * width, pageLeft("route_RoomPage"), 1f)
        assertTrue(pageLeft("route_Home") > -width * PARALLAX_AT_REST, "Home did not move in behind the room page")
        shell.back.dispatch(BackFixture.Event(BackFixture.Phase.COMPLETED, 0f, NavigationEvent.EDGE_LEFT, 0f, 32L))
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals("home", shell.screen)
        assertTrue(onAllNodesWithTag("route_RoomPage", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertFalse(shell.back.taken)
    }

    @Test
    fun aRoomPageOnAComputerIsThePanelAndTheStackStaysAtHome() = runBare {
        val shell = StackShell(computer = true).also { it.show(this) }
        openRoomPage()
        assertEquals("home", shell.screen)
        assertTrue(onAllNodesWithTag("route_RoomPage", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(showsDescription("Back"), "the panel is not shown")
        assertFalse(shell.back.taken)
    }

    @Test
    fun atScaleZeroAPushAndABackShowEachPageAtOnce() = runBare(effectContext = NoMotion) {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val back = host(pages) {}
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        repeat(MOUNT_AND_SHOW_FRAMES) { mainClock.advanceTimeByFrame() }
        assertFalse(pages.moving)
        assertEquals(0f, pageLeft("route_Settings"))
        back.back()
        repeat(MOUNT_AND_SHOW_FRAMES) { mainClock.advanceTimeByFrame() }
        assertFalse(pages.moving)
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList())
        assertEquals(0f, pageLeft("route_Home"))
    }

    @Test
    fun aResetSlidesOutOnlyTheTopPage() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About, HomeRoute.Security))
        host(pages) {}
        mainClock.autoAdvance = false
        pages.reset(listOf(HomeRoute.Home))
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Security), pages.layers.toList())
    }

    @Test
    fun aPushShowsNoFrameOfThePageWithoutItsParts() = runOnMainClock {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        host(pages) { route ->
            when (route) {
                HomeRoute.Home -> Box(Modifier.fillMaxSize().background(Color.White))
                HomeRoute.Settings -> Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val parts = rememberSpread(LATE_PARTS)
                    PageLoading(parts < LATE_PARTS)
                    if (parts == LATE_PARTS) Box(Modifier.fillMaxSize().background(Color.Red))
                }
                else -> Unit
            }
        }
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        val dark = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            darkPixels()
        }
        assertTrue(dark.all { it == 0 }, "the page shows its surface without its parts, dark pixels per frame: $dark")
    }

    private fun ComposeUiTest.darkPixels(): Int {
        val pixels = onRoot().captureToImage().toPixelMap()
        var count = 0
        for (x in 0 until pixels.width) {
            for (y in 0 until pixels.height) {
                val c = pixels[x, y]
                if (maxOf(c.red, c.green, c.blue) < DARK) count++
            }
        }
        return count
    }

    private companion object {
        const val MOUNT_AND_SHOW_FRAMES = 2
        const val HELD_PROGRESS = 0.5f
        const val SETTLE_FRAMES = 30
        const val NARROW_WIDTH = 700f
        const val NARROW_HEIGHT = 900f
        const val LATE_PARTS = 6
        const val DARK = 0.35f
        const val PARALLAX_AT_REST = 0.3f
    }

    private fun ComposeUiTest.openRoomPage() {
        onNodeWithTag("room_title").performClick()
        waitForIdle()
        onNodeWithText("Members").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pageLeft(tag: String): Float {
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val bounds = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return if (bounds.left > 0f) bounds.left else bounds.right - root.width
    }

    private fun ComposeUiTest.host(pages: PageStack<HomeRoute>, page: @Composable (HomeRoute) -> Unit): TestBack {
        val back = TestBack()
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            TileTime(DemoClock().now()) { PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD), page = page) }
        }
        waitForIdle()
        return back
    }

    private fun ComposeUiTest.openSecurity() {
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Security and encryption").performScrollTo().performClick()
        waitForIdle()
    }

    private class StackShell(val clock: DemoClock = DemoClock(), val computer: Boolean = false) {
        val agent = SampleAgent(clock)
        val back = TestBack()
        val roomOpens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
        private val marked = mutableMapOf<String, String?>()
        val screen get() = marked[FRAME_SCREEN]
        private val platform = object : BarePlatform() {
            override fun markFrameState(key: String, value: String?) {
                marked[key] = value
            }
        }

        fun show(test: ComposeUiTest) = test.setContent { Content() }

        @Composable
        fun Content() {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            val actions = rememberCoroutineScope()
            val state = androidx.compose.runtime.remember { AppState(agent, "test", actions) {} }
            TestShell(state, platform, actions, computer = computer, clock = clock, roomOpens = roomOpens)
        }
    }
}
