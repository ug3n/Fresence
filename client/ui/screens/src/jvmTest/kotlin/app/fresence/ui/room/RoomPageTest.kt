package app.fresence.ui.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.use
import androidx.navigation3.runtime.NavBackStack
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.HomeRoute
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.PageStack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithAndroidSaving
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.MemberAction
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import app.fresence.ui.rooms.RoomPageView
import app.fresence.ui.warmStrings
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceCaches
import org.jetbrains.compose.resources.ResourceReader
import org.jetbrains.compose.resources.clearBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoomPageTest : MainClockTest() {
    private fun ComposeUiTest.roomPage(content: @Composable (@Composable () -> Unit) -> Unit = { it() }): RoomPageState {
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val room = model.rooms.first { it.id == Sample.friends }
        val agent = SampleAgent(clock, model.copy(rooms = listOf(room)))
        val state = closing(RoomPageState(agent, room.id, clock))
        setContent {
            content {
                WithRunner {
                    TileTime(clock.now()) {
                        RoomPageScreen(state, BarePlatform(), onBack = {})
                    }
                }
            }
        }
        return state
    }

    @Test
    fun everyMemberIsOfferedToInviteAndRename() = runOnMainClock {
        roomPage()
        onNodeWithText("Invite").assertExists()
        onNodeWithContentDescription("Room name").assertExists()
    }

    @Test
    fun tappingAMemberRowOpensTheMemberSheetWithRemove() = runOnMainClock {
        roomPage()
        onNodeWithText("Theo").performClick()
        onNodeWithText("Remove from room").assertExists()
    }

    @Test
    fun anAdminCanChangeAMembersRoleFromTheMemberSheet() = runOnMainClock {
        val state = roomPage()
        fun admin() = MemberAction.RemoveAdmin in checkNotNull(state.ui.page).members.first { it.name == "Theo" }.actions
        listOf("Make admin" to true, "Remove admin" to false).forEach { (row, becomes) ->
            onNodeWithText("Theo").performClick()
            onNodeWithText(row).performClick()
            waitForIdle()
            assertTrue(admin() != becomes, "$row changed the role before the confirmation")
            onAllNodesWithText(row).onLast().performClick()
            waitForIdle()
            assertEquals(becomes, admin())
        }
    }

    @Test
    fun aPickedDurationClosesTheIncognitoSheetByItsLeaveWithItsRowsUnchanged() = runOnMainClock {
        val state = roomPage()
        onNodeWithText("Incognito").performClick()
        onNodeWithContentDescription("1 hour").assertExists()

        mainClock.autoAdvance = false
        onNodeWithContentDescription("1 hour").performClick()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertTrue(state.ui.incognitoOpen, "the sheet is still leaving")
        onNodeWithText("Incognito in Friends").assertExists()
        onNodeWithText("Show up").assertDoesNotExist()

        mainClock.autoAdvance = true
        waitForIdle()
        assertTrue(!state.ui.incognitoOpen && state.ui.page!!.hidden != null)
        onNodeWithText("Incognito in Friends").assertDoesNotExist()
    }

    @Test
    fun theIncognitoSheetOfAHiddenRoomOffersShowUpAboveTheDurationCells() = runOnMainClock {
        val state = roomPage()
        onNodeWithText("Incognito").performClick()
        onNodeWithContentDescription("No end").performClick()
        waitForIdle()
        assertTrue(state.ui.page!!.hidden != null && state.ui.page!!.hidden!!.until == null, "No end hides the room with no end")

        onNodeWithText("Incognito").performClick()
        val show = onNodeWithText("Show up").getUnclippedBoundsInRoot()
        val cell = onNodeWithContentDescription("15 minutes").getUnclippedBoundsInRoot()
        assertTrue(show.bottom <= cell.top, "Show up sits above the cells")
        onNodeWithText("Show up").performClick()
        waitForIdle()
        assertTrue(state.ui.page!!.hidden == null)
    }

    @Test
    fun theMembersListDoesNotCrashOnAndroidWithItsItemKeys() = runOnMainClock {
        roomPage { page -> WithAndroidSaving(page) }
        onNodeWithText("Theo").assertExists()
    }

    @Test
    fun everyoneWhoJoinsWhileThePageIsOpenGetsARow() = runSkikoOnMainClock(size = TALL_WINDOW) {
        val clock = DemoClock()
        val sample = sampleModel(clock.now())
        val room = sample.rooms.first { it.id == Sample.friends }
        val live = MutableStateFlow(sample.copy(rooms = listOf(room.copy(members = room.members.take(1)))))
        val agent = object : Agent by SampleAgent(clock, live.value) {
            override val model = live
        }
        val state = closing(RoomPageState(agent, room.id, clock))
        setContent { WithRunner { TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) } } }
        waitForIdle()

        live.value = sample.copy(rooms = listOf(room))
        waitUntil("more than one person joined") { checkNotNull(state.ui.page).members.size > 2 }
        waitForIdle()

        val names = checkNotNull(state.ui.page).members.mapNotNull { it.name }
        names.forEach { onNodeWithText(it).assertExists() }
    }

    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun theFirstFrameComposesTheBarAndTitleOnlyAndTheRestFollowsInTheNextFrames() = runSkikoOnMainClock(size = TALL_WINDOW) {
        mainClock.autoAdvance = false
        val runs = PageRuns()
        Composer.setTracer(runs)
        val page = try {
            checkNotNull(roomPage().ui.page).also { mainClock.advanceTimeByFrame() }
        } finally {
            Composer.setTracer(null)
        }
        val head = runs.names.groupingBy { it }.eachCount()
        assertTrue(head.keys.containsAll(listOf("FresenceTopBar", "Title")), "the first frame does not compose the head: $head")
        assertTrue(head.keys.all { it in HEAD }, "the first frame composes more than the head ${HEAD.keys}: $head")
        head.forEach { (name, count) ->
            assertTrue(count <= HEAD.getValue(name), "the first frame composes $name $count times, the head has ${HEAD[name]}: $head")
        }
        onNodeWithText(page.name).assertExists()
        onNodeWithContentDescription("Back").assertExists()
        onNodeWithText("Invite").assertDoesNotExist()
        page.members.mapNotNull { it.name }.forEach { onNodeWithText(it).assertDoesNotExist() }

        repeat(SPREAD_FRAMES_AT_MOST) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Invite").assertExists()
        page.members.mapNotNull { it.name }.forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Invites").assertExists()
    }

    private class SlowFrame(val drawn: Float, val content: Float, val texts: Set<String>)

    private fun SemanticsNode.texts(): Sequence<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }.asSequence() +
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().asSequence() +
        children.asSequence().flatMap { it.texts() }

    private fun pushOnSlowFrames(): Pair<RoomPageView, List<SlowFrame>> {
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val room = model.rooms.first { it.id == Sample.friends }
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val state = RoomPageState(SampleAgent(clock, model.copy(rooms = listOf(room))), room.id, clock)
        return try {
            pushedOnSlowFrames(state, clock)
        } finally {
            state.close()
        }
    }

    private fun pushedOnSlowFrames(state: RoomPageState, clock: DemoClock): Pair<RoomPageView, List<SlowFrame>> {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val scene = ImageComposeScene(PHONE_WIDTH, PHONE_HEIGHT) {
            WithRunner {
                TileTime(clock.now()) {
                    PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                        if (route is HomeRoute.RoomPage) RoomPageScreen(state, BarePlatform(), onBack = {})
                    }
                }
            }
        }
        val pushed = scene.use {
            var nanos = 0L
            fun frame() {
                Snapshot.sendApplyNotifications()
                scene.render(nanos).close()
                nanos += SLOW_FRAME_NANOS
            }
            repeat(SETTLE_FRAMES) { frame() }
            pages.open(HomeRoute.RoomPage("friends"))
            checkNotNull(state.ui.page) to List(PUSH_FRAMES) {
                frame()
                val drawn = pages.drawn(HomeRoute.RoomPage("friends"))
                val content = pages.reveal(HomeRoute.RoomPage("friends"), 1f - abs(drawn)) ?: 0f
                SlowFrame(drawn, content, scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.texts() }.toSet())
            }
        }
        return pushed
    }

    @Test
    fun onFramesOf40MsThePushRestsWithTheWholePageFadedIn() {
        val (page, frames) = pushOnSlowFrames()
        val trace = frames.map { "%.3f/%.2f/%d".format(it.drawn, it.content, it.texts.size) }
        val rest = frames.indexOfFirst { it.drawn == 0f }
        assertTrue(rest > 0, "the push never rests: $trace")
        assertTrue(frames.take(rest).any { it.content in FADING..1f - FADING }, "the content is not seen fading in while the page moves: $trace")
        frames.drop(rest).forEachIndexed { at, frame ->
            assertEquals(1f, frame.content, "resting frame $at shows the page's fill over its content: $trace")
            assertTrue(page.name in frame.texts && "Back" in frame.texts, "resting frame $at has no head: $trace")
        }
        val parts = page.members.mapNotNull { it.name } + listOf("Invite", "Invites")
        assertEquals(emptyList(), parts.filterNot { it in frames[rest].texts }, "parts still missing when the push rests: $trace")
    }

    @OptIn(InternalResourceApi::class, ExperimentalResourceApi::class)
    private fun readsOfTheFirstFrames(warm: Boolean): List<String> {
        val reads = mutableListOf<String>()
        ResourceCaches.clearBlocking()
        if (warm) runBlocking { warmStrings() }
        runSkikoOnMainClock(size = TALL_WINDOW) {
            mainClock.autoAdvance = false
            roomPage { page ->
                val base = LocalResourceReader.current
                val reader = remember(base) {
                    object : ResourceReader by base {
                        override suspend fun readPart(path: String, offset: Long, size: Long): ByteArray {
                            reads += "$path@$offset"
                            return base.readPart(path, offset, size)
                        }
                    }
                }
                CompositionLocalProvider(LocalResourceReader provides reader, content = page)
            }
            repeat(SPREAD_FRAMES) { mainClock.advanceTimeByFrame() }
            onNodeWithText("Invites").assertExists()
        }
        return reads
    }

    @Test
    fun aColdRoomPageReadsItsStringsInItsFirstFrames() {
        assertTrue(readsOfTheFirstFrames(warm = false).isNotEmpty())
    }

    @Test
    fun onceWarmedTheRoomPageReadsNoStringInItsFirstFrames() {
        assertEquals(emptyList(), readsOfTheFirstFrames(warm = true))
    }

    private companion object {
        val TALL_WINDOW = Size(1024f, 1400f)
        const val SPREAD_FRAMES = 12
        const val SPREAD_FRAMES_AT_MOST = 5
        const val PHONE_WIDTH = 390
        const val PHONE_HEIGHT = 1000
        const val SLOW_FRAME_NANOS = 40_000_000L
        const val SETTLE_FRAMES = 5
        const val PUSH_FRAMES = 16
        const val FADING = 0.05f
        val HEAD = mapOf(
            "RoomPageScreen" to 1,
            "RoomPageContent" to 1,
            "FresenceTopBar" to 1,
            "Title" to 1,
            "shown" to 1,
            "RowAction" to 1,
            "Tooltip" to 2,
            // Two icons, each through the overload that takes a colour.
            "Symbol" to 4,
            "rememberSymbolGlyphs" to 2,
            "IconButton" to 2,
            "orRemember" to 2,
            "forHover" to 2,
            "layered" to 2,
            "stateLayerAlpha" to 2,
            "rememberSpread" to 1,
            "rememberSpreadState" to 1,
        )
    }
}

@OptIn(InternalComposeTracingApi::class)
private class PageRuns : CompositionTracer {
    private val stack = ArrayDeque<String>()
    val names = mutableListOf<String>()

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        stack.addLast(info)
        val name = info.takeIf { it.startsWith("app.fresence.") }?.substringBefore(" (")?.substringAfterLast('.')
        if (name != null && name != "<anonymous>" && stack.any { PAGE_FILE in it }) names += name
    }

    private companion object {
        const val PAGE_FILE = "(RoomPage.kt:"
    }

    override fun traceEventEnd() {
        stack.removeLastOrNull()
    }
}
