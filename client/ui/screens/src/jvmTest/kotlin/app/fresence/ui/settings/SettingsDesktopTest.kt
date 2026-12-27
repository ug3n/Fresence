package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.IntSize
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.demo.shell.SampleShell
import app.fresence.model.CatalogState
import app.fresence.model.IQAIR
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.CommandShell
import app.fresence.ui.platform.Platform
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.uikit.FRAME_SCREEN
import app.fresence.uikit.captureToImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val PLATFORM_ROW = "Start on login"

private const val WIDE_WINDOW = 1024
private const val NARROW_WINDOW = 700

private open class ComputerPlatform(private val reports: SentReports? = null, private val platformRow: Boolean = false) : BarePlatform() {
    var screen: String? = null
        private set

    override val sentReports get() = reports
    override val commandShell = CommandShell.SH
    override val shellHost: ShellHost? = SampleShell(ShellLink.Ready(null, folder = true), emptyList())

    override fun markFrameState(key: String, value: String?) {
        if (key == FRAME_SCREEN) screen = value
    }

    @Composable
    override fun DeviceSettings(title: String) {
        if (platformRow) Text(PLATFORM_ROW)
    }
}

@OptIn(ExperimentalTestApi::class)
class SettingsDesktopTest : MainClockTest() {
    private class Shown(val agent: SampleAgent, val platform: ComputerPlatform, private val height: Int) {
        var windowWidth by mutableIntStateOf(WIDE_WINDOW)
        val back = TestBack()
        val screen get() = platform.screen

        val window = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(windowWidth, height)
        }
    }

    private fun ComposeUiTest.show(
        agent: SampleAgent = SampleAgent(DemoClock()),
        platform: ComputerPlatform = ComputerPlatform(),
        width: Int = WIDE_WINDOW,
        height: Int = 768,
        settings: Boolean = true,
        editCards: Flow<Unit> = emptyFlow(),
    ): Shown {
        val shown = Shown(agent, platform, height).also { it.windowWidth = width }
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(shown.back)
                onDispose { dispatcher?.removeInput(shown.back) }
            }
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "0.9.0", actions) {} }
            CompositionLocalProvider(LocalWindowInfo provides shown.window) {
                TestShell(state, platform as Platform, actions, computer = true, editCards = editCards)
            }
        }
        waitForIdle()
        if (settings) {
            onNodeWithContentDescription("Settings").performClick()
            waitForIdle()
        }
        return shown
    }

    private fun ComposeUiTest.click(text: String) {
        onAllNodesWithText(text).onFirst().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.scrollAndClick(text: String) {
        onAllNodesWithText(text).onFirst().performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.resize(shown: Shown, width: Int) {
        shown.windowWidth = width
        waitForIdle()
    }

    private fun ComposeUiTest.systemBack(shown: Shown) {
        runOnIdle { shown.back.back() }
        waitForIdle()
    }

    private fun ComposeUiTest.backArrows(count: Int) = onAllNodesWithContentDescription("Back").assertCountEquals(count)

    @Test
    fun aSectionClickReplacesTheRightSideAndKeepsTheList() = runSkikoOnMainClock {
        val shown = show()
        assertFalse(showsText("Holiday look"))

        click("Advanced")

        assertEquals("settings", shown.screen)
        assertTrue(showsText("Holiday look"), "View and gestures sit in Advanced")
        SettingsSection.entries.forEach { assertTrue(showsText(stringOf(it)), "${it.name} stays in the list") }
    }

    @Test
    fun theServerRowUnderAboutAsksForTheSheetAndKeepsTheSection() = runSkikoOnMainClock {
        show()
        click("About Fresence")

        scrollAndClick("Server")

        assertTrue(showsText("Your own server"), "no server sheet")
        assertTrue(showsText("Security and encryption"), "About is gone from the pane")
    }

    @Test
    fun aNestedPageOpensInThePaneAndBackReturnsToItsSection() = runSkikoOnMainClock {
        val shown = show()
        click("Advanced")
        scrollAndClick("Hidden")
        assertTrue(showsText("Advanced"), "the section list stays")
        backArrows(2)

        onAllNodesWithContentDescription("Back")[1].performClick()
        waitForIdle()

        assertEquals("settings", shown.screen, "Back from a nested page must not close settings")
        backArrows(1)
        assertTrue(showsText("Holiday look"))
    }

    @Test
    fun theStartOnLoginRowIsNotMissingFromWideSettings() = runSkikoOnMainClock {
        show(platform = ComputerPlatform(platformRow = true))

        click("Advanced")

        assertTrue(showsText(PLATFORM_ROW), "the platform's device rows are not in wide Advanced")
    }

    @Test
    fun thePhoneAdvancedPageLeavesTheDeviceRowsToItsRoot() = runSkikoOnMainClock {
        val state = closing(SettingsState(SampleAgent(DemoClock()), "0.9.0"))
        setContent {
            MaterialTheme {
                WithRunner {
                    AdvancedPage(state, ComputerPlatform(platformRow = true), onBack = {}, onHide = {}, onView = {})
                }
            }
        }
        waitForIdle()

        assertTrue(showsText("Hidden"), "the page is not up")
        assertFalse(showsText(PLATFORM_ROW))
    }

    @Test
    fun theWideSectionListShowsTheUpdateDotAndTheReportNewsBadge() = runSkikoOnMainClock {
        val clock = DemoClock()
        val updatable = sampleModel(clock.now()).copy(catalog = CatalogState(updateOffer = "99.0.0"))
        show(SampleAgent(clock, updatable), ComputerPlatform(MemorySentReports(listOf(answeredReport(clock.now())))))

        assertTrue(hasDot("Advanced"), "no update dot on Advanced")
        assertTrue(hasDot("About Fresence"), "no report news badge on About")
        onAllNodesWithTag(NEWS_DOT_TAG, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun theWideSectionListHasNoDotWithNothingNew() = runSkikoOnMainClock {
        show()

        onAllNodesWithTag(NEWS_DOT_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    private fun ComposeUiTest.hasDot(row: String) =
        onAllNodes(hasTestTag(NEWS_DOT_TAG) and hasAnySibling(hasText(row)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun answeredReport(now: Instant) = SentReport(
        "K7QX",
        FeedbackKind.BUG,
        "Card stuck",
        now - 2.days,
        claimed = true,
        seenAt = now - 1.days,
        server = FeedbackReport(
            code = "K7QX",
            kind = "bug",
            title = "Card stuck",
            status = FeedbackReportStatus.DONE,
            createdAt = now - 2.days,
            updatedAt = now,
        ),
    )

    @Test
    fun theBackArrowOfTheListClosesSettings() = runSkikoOnMainClock {
        val shown = show()
        click("Advanced")

        onAllNodesWithContentDescription("Back").onFirst().performClick()
        waitForIdle()

        assertEquals("home", shown.screen)
    }

    @Test
    fun aRoomRowOpensItsPageInThePaneAndBackReturnsToTheRowWhereTheListWas() = runSkikoOnMainClock(size = Size(SHORT_WIDTH, SHORT_HEIGHT)) {
        val agent = SampleAgent(DemoClock())
        val last = agent.model.value.rooms.last { !it.joining }
        val shown = show(agent, width = SHORT_WIDTH.toInt(), height = SHORT_HEIGHT.toInt())
        click("Rooms")
        val row = onNodeWithText(last.name.value)
        row.performScrollTo()
        waitForIdle()
        val top = row.fetchSemanticsNode().boundsInRoot.top

        click(last.name.value)
        assertTrue(showsText("Advanced"), "the section list stays")
        onAllNodesWithContentDescription("Back")[1].performClick()
        waitForIdle()

        assertEquals("settings", shown.screen, "Back from a room must not close settings")
        assertEquals(top, row.fetchSemanticsNode().boundsInRoot.top, "the list lost its scroll position")
        row.assertIsFocused()
    }

    @Test
    fun anotherSectionAndBackShowsTheListOfRooms() = runSkikoOnMainClock {
        show()
        click("Rooms")
        click("Friends")

        click("Advanced")
        click("Rooms")

        backArrows(1)
        assertTrue(showsText("Weekend"), "the list is not up")
    }

    @Test
    fun leavingARoomFromItsPageReturnsToTheListWithoutIt() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val room = agent.model.value.rooms.first { it.id == Sample.friends }
        show(agent)
        click("Rooms")
        click(room.name.value)

        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Leave room"))
        click("Leave room")
        click("Leave")

        backArrows(1)
        assertFalse(showsText(room.name.value), "the left room is still listed")
        assertTrue(showsText("Weekend"), "the list is not up")
    }

    @Test
    fun aRoomGoneWhileItsPageIsOpenReturnsToTheList() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val room = agent.model.value.rooms.first { it.id == Sample.friends }
        val shown = show(agent)
        click("Rooms")
        click(room.name.value)

        runOnIdle { runBlocking { agent.leave(room.id) } }
        mainClock.advanceTimeUntil { !showsText(room.name.value) }
        waitForIdle()

        backArrows(1)
        assertEquals("settings", shown.screen)
        assertTrue(showsText("Weekend"), "the list is not up")
    }

    @Test
    fun backAfterNarrowingAndWideningFromViewDoesNotLandOnTheList() = runSkikoOnMainClock {
        val shown = show(width = NARROW_WINDOW)
        scrollAndClick("Advanced")
        scrollAndClick("View and gestures")
        assertEquals("view", shown.screen)

        resize(shown, WIDE_WINDOW)
        assertTrue(showsText("Holiday look"), "View is not beside the list")
        resize(shown, NARROW_WINDOW)
        assertEquals("view", shown.screen)
        systemBack(shown)

        assertEquals("advanced", shown.screen)
    }

    @Test
    fun theDesktopWidgetsAreASectionBesideTheListAndARowInANarrowWindow() = runSkikoOnMainClock {
        val shown = show()
        click("Desktop widgets")
        assertTrue(showsText("Your desktop shell"), "the page is not beside the list")
        assertTrue(showsText("Advanced"), "the list is gone")

        resize(shown, NARROW_WINDOW)
        assertEquals("connect_shell", shown.screen)
        systemBack(shown)

        assertEquals("settings", shown.screen)
        scrollAndClick("Desktop widgets")
        assertEquals("connect_shell", shown.screen)
    }

    @Test
    fun aComputerWithNoShellToConnectHasNoDesktopWidgets() = runSkikoOnMainClock {
        val noShell = object : ComputerPlatform() {
            override val shellHost: ShellHost? = null
        }
        val shown = show(platform = noShell)
        assertFalse(showsText("Desktop widgets"))
        resize(shown, NARROW_WINDOW)
        assertFalse(showsText("Desktop widgets"))
    }

    @Test
    fun narrowingFreshSettingsDoesNotOpenAPageNobodyChose() = runSkikoOnMainClock {
        val shown = show()
        assertEquals("settings", shown.screen)

        resize(shown, NARROW_WINDOW)

        assertEquals("settings", shown.screen)
        backArrows(1)
        systemBack(shown)
        assertEquals("home", shown.screen)
    }

    @Test
    fun aHalfTypedNameIsNotLostWhenTheWindowChangesWidth() = runSkikoOnMainClock {
        val shown = show()
        click("Name")
        onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("Half typed")
        waitForIdle()

        resize(shown, NARROW_WINDOW)
        assertEquals("profile", shown.screen)
        onNode(hasSetTextAction()).assertIsFocused().assertTextContains("Half typed")
        resize(shown, WIDE_WINDOW)

        assertEquals("settings", shown.screen)
        onNode(hasSetTextAction()).assertIsFocused().assertTextContains("Half typed")
    }

    @Test
    fun aRenameThatKeptItsFocusThroughAWidthChangeIsNotLeftUnsavedByDone() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val shown = show(agent, settings = false)
        onNodeWithTag("room_title").performClick()
        waitForIdle()
        click("Members")
        onNodeWithContentDescription("Room name").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("Half typed")
        waitForIdle()

        resize(shown, NARROW_WINDOW)
        onNode(hasSetTextAction()).assertIsFocused()
        onNodeWithContentDescription("Done").performClick()
        waitForIdle()

        onAllNodes(hasSetTextAction()).assertCountEquals(0)
        assertTrue(agent.model.value.rooms.any { it.name.value == "Half typed" }, "the typed name was not saved")
    }

    @Test
    fun aPageOpenedAfterAWidthChangeDoesNotLeaveTheRenameOpenUnderIt() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val editCards = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val shown = show(agent, settings = false, editCards = editCards)
        onNodeWithTag("room_title").performClick()
        waitForIdle()
        click("Members")
        onNodeWithContentDescription("Room name").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("Half typed")
        resize(shown, NARROW_WINDOW)
        onNode(hasSetTextAction()).assertIsFocused()

        runOnIdle { editCards.tryEmit(Unit) }
        waitForIdle()

        assertTrue(shown.screen != "home", "no page came up over the panel")
        onAllNodes(hasSetTextAction() and isFocused()).assertCountEquals(0)
        assertTrue(agent.model.value.rooms.any { it.name.value == "Half typed" }, "the typed name was not saved")
    }

    @Test
    fun addingAKeyInWideSettingsDoesNotRaiseABottomSheet() = runSkikoOnMainClock {
        show(withoutKeys())
        click("Advanced")
        scrollAndClick("Integrations")
        click("Connect")

        val field = onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(WINDOW_HEIGHT - field.bottom > SHEET_REACH_PX, "the key field hugs the bottom edge: ${field.bottom}")
    }

    @Test
    fun aKeyBeingTypedIsNotLostWhenTheWindowNarrows() = runSkikoOnMainClock {
        val shown = show(withoutKeys())
        click("Advanced")
        scrollAndClick("Integrations")
        click("Connect")
        onNode(hasSetTextAction()).performTextReplacement("halfakey")
        waitForIdle()

        resize(shown, NARROW_WINDOW)

        assertEquals("integrations", shown.screen)
        onNode(hasSetTextAction()).assertTextContains("halfakey")
    }

    @Test
    fun aRoomOpenedInWideSettingsIsNotLostByNarrowingAndGoingBack() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        val room = agent.model.value.rooms.first { it.id == Sample.friends }
        val shown = show(agent)
        click("Rooms")
        click(room.name.value)

        resize(shown, NARROW_WINDOW)
        assertEquals("room_page", shown.screen)
        systemBack(shown)
        assertEquals("rooms", shown.screen)
        systemBack(shown)

        assertEquals("settings", shown.screen)
    }

    @Test
    fun aDeepLinkOverWideSettingsDoesNotKeepThePaneUnderIt() = runSkikoOnMainClock {
        val editCards = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val shown = show(editCards = editCards)
        click("Advanced")

        runOnIdle { editCards.tryEmit(Unit) }
        waitForIdle()
        assertEquals("editor", shown.screen)
        systemBack(shown)

        assertEquals("home", shown.screen)
    }

    @Test
    fun devicesOpenedFromSecurityDoesNotLoseItsBackArrowWhenTheWindowWidens() = runSkikoOnMainClock {
        val shown = show(width = NARROW_WINDOW)
        scrollAndClick("About Fresence")
        scrollAndClick("Security and encryption")
        scrollAndClick("An unlocked device is you")
        assertEquals("devices", shown.screen)

        resize(shown, WIDE_WINDOW)

        backArrows(2)
    }

    @Test
    fun theAdvancedScrollIsNotLostWhenTheWindowChangesWidth() = runSkikoOnMainClock(size = Size(SHORT_WIDTH, SHORT_HEIGHT)) {
        val shown = show(height = SHORT_HEIGHT.toInt())
        click("Advanced")
        onNode(hasScrollAction() and hasScrollToNodeAction().not()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, SCROLL_PX) }
        waitForIdle()
        val before = scrolled()
        assertTrue(before > 0f, "the page did not scroll")

        resize(shown, NARROW_WINDOW)
        assertEquals("advanced", shown.screen)
        assertEquals(before, scrolled(), "narrowing moved the page")
        resize(shown, WIDE_WINDOW)

        assertEquals(before, scrolled(), "widening moved the page")
    }

    private fun ComposeUiTest.scrolled() =
        onNode(hasScrollAction() and hasScrollToNodeAction().not()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test
    fun wideSettingsSitInTheMiddleOfTheWindowNotTheTopLeftCorner() = runSkikoOnMainClock(size = Size(WIDE_WIDTH, WIDE_HEIGHT)) {
        show(width = WIDE_WIDTH.toInt(), height = WIDE_HEIGHT.toInt())
        val list = onAllNodesWithText("Rooms").onFirst().fetchSemanticsNode().boundsInRoot
        val content = onRoot(useUnmergedTree = true).fetchSemanticsNode().let { root ->
            generateSequence(listOf(root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }
                .flatten()
                .map { it.boundsInRoot }
                .filter { it.left >= list.right && it.width < WIDE_WIDTH / 2 }
        }.toList()
        val leftGap = list.left - LIST_INSET_PX
        val rightGap = WIDE_WIDTH - content.maxOf { it.right }
        assertTrue(abs(leftGap - rightGap) <= GAP_SLACK_PX, "list starts $leftGap from the left, content ends $rightGap from the right")
        assertTrue(leftGap > WIDE_WIDTH / 4, "the group is not in the left corner: gap $leftGap")

        val pixels = onRoot().captureToImage().toPixelMap()
        val y = WIDE_HEIGHT.toInt() - BOTTOM_PROBE_PX
        val window = pixels[WIDE_WIDTH.toInt() - 1, y]
        assertEquals(window, pixels[list.left.toInt(), y], "the list sits on the window colour")
        assertEquals(window, pixels[0, y], "no band at the window edge")
    }

    private fun withoutKeys() = SampleAgent(DemoClock()).also { runBlocking { it.removeIntegrationKey(IQAIR) } }

    private fun stringOf(section: SettingsSection) = when (section) {
        SettingsSection.Profile -> "Profile"
        SettingsSection.Rooms -> "Rooms"
        SettingsSection.Devices -> "Devices"
        SettingsSection.Media -> "Photos and clips"
        SettingsSection.Shell -> "Desktop widgets"
        SettingsSection.Advanced -> "Advanced"
        SettingsSection.About -> "About Fresence"
    }

    private companion object {
        const val WIDE_WIDTH = 1920f
        const val WIDE_HEIGHT = 1080f
        const val GAP_SLACK_PX = 4f
        const val LIST_INSET_PX = 12f
        const val BOTTOM_PROBE_PX = 40
        const val SHORT_WIDTH = 1000f
        const val SHORT_HEIGHT = 360f
        const val SCROLL_PX = 120f
        const val WINDOW_HEIGHT = 768
        const val SHEET_REACH_PX = 150f
    }
}
