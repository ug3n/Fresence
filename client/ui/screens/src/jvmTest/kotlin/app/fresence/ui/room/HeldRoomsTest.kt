package app.fresence.ui.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.motion.tileMotion
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.FakeClipDecoder
import app.fresence.card.tile.LinearMeter
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.elements
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.MediaId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomPosts
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.now
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.protocol.Key as RoomKey

private val Now = Instant.parse("2026-10-06T12:00:00Z")
private const val SETTLE_MS = 3000L
private const val CARDS = 3
private val CARD_HEIGHT = 400.dp
private const val CARD_HEIGHT_PX = 400
private val Phone = Size(360f, 640f)
private const val CLOSE = "Close"
private const val SEEN_FRACTION = 0.1f
private const val NOT_YET_VISIBLE = 0.4f
private const val JUST_VISIBLE = 0.6f
private const val HOLD_MS = 500L
private const val LANDING_FRAMES = 200
private val CUT_CARD_HEIGHT = 700.dp
private const val PULL_FRAMES = 6
private const val PULL_STEP = 0.05f
private const val WOBBLES = 3
private const val SAVED = 7
private const val FOCUSED = "focused"
private val Vinyl = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 2, rows = 2), form = Form.FORM_VINYL)
private val Track = elements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song")) }

@OptIn(ExperimentalTestApi::class)
class HeldRoomsTest : MainClockTest() {
    private class Rooms(count: Int) {
        val rooms = (1..count).map { "room-$it" }
        var selected by mutableStateOf(rooms.first())
        val now = mutableStateOf(Now)
        lateinit var swipe: RoomSwipe
        lateinit var scope: CoroutineScope
        val builds = mutableMapOf<RoomKey, Int>()
        val measured = mutableMapOf<RoomKey, Int>()
        val alive = mutableSetOf<RoomKey>()
        val cards = mutableMapOf<RoomKey, MutableList<Int>>()
        val scrolls = mutableMapOf<RoomKey, ScrollState>()
        val ticks = mutableMapOf<RoomKey, Int>()
        val motion = mutableMapOf<RoomKey, Boolean>()
        val minutes = mutableMapOf<RoomKey, Instant>()
        val marked = mutableMapOf<String, String?>()
        val marks = FrameMarks { key, value -> marked[key] = value }
        val animated = mutableMapOf<RoomKey, String?>()
        val roomMarks = rooms.associateWith { id -> FrameMarks { key, value -> if (key == FrameCount.ANIMATED_TILES.key) animated[id] = value } }
        val seen = mutableMapOf<RoomKey, Boolean>()
        val saved = mutableMapOf<RoomKey, MutableIntState>()
        var top: (@Composable (RoomKey) -> Unit)? = null
        operator fun get(index: Int) = rooms[index]
        fun mounted(index: Int) = cards[this[index]]?.last()
    }

    private fun ComposeUiTest.show(state: Rooms, lookahead: Boolean = false, warm: Boolean = true, softEdgeLayers: ((Size) -> Unit)? = null) {
        setContent {
            state.swipe = rememberRoomSwipe()
            state.scope = rememberCoroutineScope()
            val selected = state.selected
            SideEffect { state.swipe.sync(state.rooms, selected) }
            TileTime(
                state.now,
                LocalTileMotion provides true,
                LocalRoomSwipe provides state.swipe,
                LocalFrameMarks provides state.marks,
                LocalAnimationLimit provides null,
            ) {
                Box(Modifier.size(360.dp, 640.dp)) {
                    val rooms = @Composable { RoomPager(state.rooms, { state.selected }, softEdgeLayers) { room, page -> Room(state, room, page) } }
                    if (lookahead) LookaheadScope { rooms() } else rooms()
                }
            }
        }
        if (warm) settle() else waitForIdle()
    }

    @Composable
    private fun Room(state: Rooms, id: RoomKey, page: PagerSlot) {
        remember { state.builds.merge(id, 1, Int::plus) }
        DisposableEffect(Unit) {
            state.alive += id
            onDispose { state.alive -= id }
        }
        val scroll = rememberScrollState()
        val mounted = page.mountedCards(CARDS, scroll).coerceAtMost(CARDS)
        val saved = rememberSaveable { mutableIntStateOf(0) }
        SideEffect {
            state.scrolls[id] = scroll
            state.saved[id] = saved
            state.cards.getOrPut(id) { mutableListOf() } += mounted
        }
        PulledScroll(page, scroll)
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            state.top?.let { top -> CompositionLocalProvider(LocalFrameMarks provides state.roomMarks.getValue(id)) { MaterialTheme { top(id) } } }
            repeat(mounted) {
                MarkFrames(FrameCount.TILES)
                Layout(Modifier.fillMaxWidth().height(CARD_HEIGHT)) { _, constraints ->
                    state.measured.merge(id, 1, Int::plus)
                    layout(constraints.maxWidth, constraints.minHeight) {}
                }
            }
        }
        Clock(state, id)
        Minute(state, id)
    }

    @Composable
    private fun Clock(state: Rooms, id: RoomKey) {
        LocalNow.current.value
        val motion = tileMotion()
        SideEffect {
            state.ticks.merge(id, 1, Int::plus)
            state.motion[id] = motion
        }
    }

    @Composable
    private fun Minute(state: Rooms, id: RoomKey) {
        val minute = now()
        SideEffect { state.minutes[id] = minute }
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    @Test
    fun theNeighboursOfAnIdleRoomGetBuiltWhileHiddenOneCardAFrame() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        assertEquals(setOf(state[0], state[1], state[2]), state.alive)
        for (neighbour in listOf(state[1], state[2])) {
            assertEquals((0..CARDS).toList(), state.cards.getValue(neighbour).distinct())
        }
    }

    @Test
    fun aNeighbourIsNotBuiltWhileTheShownRoomIsHeld() = runOnMainClock {
        val state = Rooms(3)
        show(state, warm = false)
        state.swipe.pressed(true)
        settle()
        assertEquals(0, state.mounted(1))
        state.swipe.pressed(false)
        settle()
        assertEquals(CARDS, state.mounted(1))
    }

    @Test
    fun aNeighbourIsNotBuiltWhileTheShownRoomScrolls() = runOnMainClock {
        val state = Rooms(3)
        show(state, warm = false)
        val scrolling = state.scope.launch { state.scrolls.getValue(state[0]).scroll { awaitCancellation() } }
        settle()
        assertEquals(setOf(state[0]), state.alive)
        scrolling.cancel()
        settle()
        assertEquals(CARDS, state.mounted(1))
    }

    @Test
    fun aHiddenRoomDoesNotTickOrMove() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        val hidden = state.ticks.getValue(state[1])
        val shown = state.ticks.getValue(state[0])
        state.now.value = Now + 1.seconds
        settle()
        assertEquals(hidden, state.ticks[state[1]])
        assertEquals(shown + 1, state.ticks[state[0]])
        assertEquals(false, state.motion[state[1]])
        assertEquals(true, state.motion[state[0]])
        state.selected = state[1]
        settle()
        assertEquals(true, state.motion[state[1]])
        assertEquals(false, state.motion[state[0]])
    }

    @Test
    fun aHiddenRoomFollowsTheMinute() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        state.now.value = Now + 1.minutes
        settle()
        assertEquals(Now + 1.minutes, state.minutes[state[1]])
    }

    @Test
    fun aHiddenRoomOpensAtTheTopAgain() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        state.scope.launch { state.scrolls.getValue(state[0]).scrollTo(CARD_HEIGHT_PX) }
        settle()
        assertEquals(CARD_HEIGHT_PX, state.scrolls.getValue(state[0]).value)
        state.selected = state[1]
        settle()
        state.selected = state[0]
        settle()
        assertEquals(0, state.scrolls.getValue(state[0]).value)
    }

    @Test
    fun frameCountsLeaveHiddenRoomsOut() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        assertEquals(CARDS.toString(), state.marked[FrameCount.TILES.key])
        state.selected = state[1]
        settle()
        assertEquals(CARDS.toString(), state.marked[FrameCount.TILES.key])
    }

    @Test
    fun onlyTheShownRoomAndItsNeighboursStay() = runOnMainClock {
        val state = Rooms(4)
        show(state)
        state.selected = state[2]
        settle()
        assertEquals(setOf(state[1], state[2], state[3]), state.alive)
    }

    private fun ComposeUiTest.land(state: Rooms, on: RoomKey) {
        mainClock.autoAdvance = false
        state.selected = on
        mainClock.advanceTimeByFrame()
        var frames = 0
        while (!(state.swipe.settled && state.swipe.visible == on)) {
            check(frames++ < LANDING_FRAMES) { "the pager did not land" }
            mainClock.advanceTimeByFrame()
        }
        repeat(2) { mainClock.advanceTimeByFrame() }
    }

    @Test
    fun aLandingNeitherBuildsNorDropsARoomUntilThePagerRests() = runOnMainClock {
        val state = Rooms(5)
        show(state)
        val before = state.alive.toSet()
        assertEquals(setOf(state[0], state[1], state[4]), before)
        land(state, state[1])
        assertEquals(before, state.alive)
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(setOf(state[0], state[1], state[2]), state.alive)
    }

    @Test
    fun aFingerRightAfterALandingGetsTheNextRoom() = runOnMainClock {
        val state = Rooms(5)
        show(state)
        land(state, state[1])
        state.swipe.pressed(true)
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertTrue(state[2] in state.alive, "the next room is not there under the finger")
        state.swipe.pressed(false)
    }

    @Test
    fun switchingToAWarmRoomDoesNotBuildItAgain() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        state.selected = state[1]
        settle()
        assertEquals(1, state.builds[state[1]])
        state.selected = state[0]
        settle()
        assertEquals(1, state.builds[state[0]])
    }

    @Test
    fun switchingToAWarmRoomUnderLookaheadMeasuresNothingAgain() = runOnMainClock {
        val state = Rooms(3)
        show(state, lookahead = true)
        val warm = state.measured.getValue(state[1])
        state.selected = state[1]
        settle()
        assertEquals(warm, state.measured[state[1]])
    }

    @Test
    fun movingThePagesAndSofteningTheSeamEdgeRedrawsNoRoomContent() = runOnMainClock {
        val state = Rooms(3)
        val draws = mutableListOf<RoomKey>()
        state.top = { id -> Box(Modifier.fillMaxWidth().height(CUT_CARD_HEIGHT).drawBehind { draws += id }) }
        show(state)
        mainClock.autoAdvance = false
        assertTrue(draws.isNotEmpty(), "the rooms drew their content before the pull")
        draws.clear()
        for (step in 1..PULL_FRAMES) {
            runOnIdle { state.swipe.position.follow(step * PULL_STEP) }
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        mainClock.advanceTimeBy(HOLD_MS)
        waitForIdle()
        assertEquals(listOf(), draws, "room content drawn again while only the pages moved and their seam edge softened")
    }

    @Test
    fun theSoftSeamEdgeAllocatesNoLayerLargerThanItsBand() = runOnMainClock {
        val state = Rooms(3)
        val recorded = mutableListOf<Size>()
        show(state, softEdgeLayers = { recorded += it })
        mainClock.autoAdvance = false
        for (step in 1..PULL_FRAMES) {
            runOnIdle { state.swipe.position.follow(step * PULL_STEP) }
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        mainClock.advanceTimeBy(HOLD_MS)
        waitForIdle()
        val band = with(density) { ceil(SOFT_EDGE.toPx()).toInt() }
        val width = with(density) { Phone.width.dp.roundToPx() }
        assertTrue(recorded.isNotEmpty(), "the moving pages softened their seam edge")
        assertTrue(recorded.all { it.height <= band && it.width <= width }, "soft edge layers larger than the $band px band: ${recorded.distinct()}")
    }

    @Test
    fun aNeighbourMovedOnScreenKeepsItsTilesStillUntilItIsTheVisibleRoom() = runOnMainClock {
        mainClock.autoAdvance = false
        val state = Rooms(3)
        state.top = { id ->
            Column(Modifier.onVisibilityChanged(minFractionVisible = SEEN_FRACTION) { state.seen[id] = it }) {
                LinearMeter({ 0.5f }, wavy = true, Modifier.width(100.dp))
                WidgetTile(shown(Vinyl, Track), null, null, dimmed = false, Modifier.size(120.dp), live = true)
            }
        }
        show(state)
        assertEquals("2", state.animated[state[0]], "the shown room moves its tiles")
        assertEquals("0", state.animated[state[1]], "a neighbour a page away keeps them still")

        hold(state, NOT_YET_VISIBLE)
        assertEquals("0", state.animated[state[1]], "a neighbour moved on screen keeps its tiles still")

        hold(state, JUST_VISIBLE)
        assertEquals("2", state.animated[state[1]], "the neighbour that became the visible room moves them")

        hold(state, NOT_YET_VISIBLE)
        assertEquals("0", state.animated[state[1]], "back under half way it stops again")
    }

    @Test
    fun aRoomKeepsItsSaveableStateAcrossASwitchPastTheWindowAndBack() = runOnMainClock {
        val state = Rooms(4)
        show(state)
        state.saved.getValue(state[0]).intValue = SAVED
        state.selected = state[2]
        settle()
        assertTrue(state[0] !in state.alive)
        state.selected = state[0]
        settle()
        assertEquals(SAVED, state.saved.getValue(state[0]).intValue)
    }

    @Test
    fun aSwitchCaughtMidWayKeepsTheScrollOfTheRoomItLeft() = runOnMainClock {
        val state = Rooms(3)
        show(state)
        state.scope.launch { state.scrolls.getValue(state[0]).scrollTo(CARD_HEIGHT_PX) }
        settle()
        hold(state, JUST_VISIBLE)
        hold(state, 0f)
        settle()
        assertEquals(CARD_HEIGHT_PX, state.scrolls.getValue(state[0]).value)
    }

    @Test
    fun aFocusedRoomKeepsFocusAcrossASwitchPastTheWindowAndBack() = focusThereAndBack(rooms = 4, away = 2)

    @Test
    fun aFocusedRoomKeepsFocusAcrossASwitchToANeighbourAndBack() = focusThereAndBack(rooms = 3, away = 1)

    private fun focusThereAndBack(rooms: Int, away: Int) = runOnMainClock {
        val state = Rooms(rooms)
        val focus = FocusRequester()
        state.top = { id -> if (id == state[0]) Box(Modifier.size(10.dp).testTag(FOCUSED).focusRequester(focus).focusable()) }
        show(state)
        runOnIdle { focus.requestFocus() }
        onNodeWithTag(FOCUSED).assertIsFocused()
        state.selected = state[away]
        settle()
        assertTrue(state[0] in state.alive, "the focused room stays composed")
        state.selected = state[0]
        settle()
        onNodeWithTag(FOCUSED).assertIsFocused()
    }

    private fun ComposeUiTest.hold(state: Rooms, position: Float) {
        runOnIdle { state.swipe.position.follow(position) }
        mainClock.advanceTimeBy(HOLD_MS)
        waitForIdle()
    }

    private class ClipRooms(posterLast: Boolean = false, inDetail: Boolean? = null) {
        val clock = DemoClock(Now)
        val base = sampleModel(Now)
        val first = base.rooms.first()
        val poster = first.members.first { member ->
            base.cards[first.id]?.get(member.account)?.elements?.values?.any { byId -> byId.values.any { it.clip != null } } == true
        }
        val original = base.cards.getValue(first.id).getValue(poster.account)
        val clip = original.elements.values.flatMap { it.values }.first { it.clip != null }.clip!!
        val layout = original.card.layout!!
        val tileInRow = inDetail?.not() ?: layout.row.any { it.photos != null }
        val tile = (layout.row + layout.detail).first { it.photos != null }.let {
            it.copy(place = it.place!!.copy(col = 0, row = 0, rows = if (tileInRow) GridKind.ROW.rows else it.place!!.rows))
        }
        val clipOnly = original.copy(
            card = original.card.copy(layout = Layout(row = listOf(tile).filter { tileInRow }, detail = listOf(tile).filter { !tileInRow })),
            elements = original.elements.mapValues { (_, byId) -> byId.filterValues { it.clip?.media_id == clip.media_id } },
        )
        val others = first.members.filter { it.account != poster.account }
        val rooms = listOf(
            first.copy(members = if (posterLast) others + poster else listOf(poster) + others),
            base.rooms[1],
        )
        val model = base.copy(
            rooms = rooms,
            cards = base.cards + (first.id to (base.cards.getValue(first.id) + (poster.account to clipOnly))),
        )
        val agent = SampleAgent(clock, model)
        lateinit var home: RoomsState
        var swipe: RoomSwipe? = null
        val selected get() = home.ui.current
        val decoder = FakeClipDecoder(playhead = 20.seconds, length = 60.seconds)
        val cards = CardAmbient(decoder)
        val back = TestBack()
        var backsPastTheRooms = 0
        val target = MediaTarget(first.id, poster.account, MediaId(clip.media_id))
    }

    private fun ComposeUiTest.showClip(state: ClipRooms) {
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(state.back)
                onDispose { dispatcher?.removeInput(state.back) }
            }
            BackHandler { state.backsPastTheRooms++ }
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                state.home = remember { closing(RoomsState(state.agent, state.clock, awaitedJoin = AwaitedJoin())) }
                val zone = LocalZone.current
                val status = remember { closing(StatusState(state.agent, state.clock, zone)) }
                val now = remember { mutableStateOf(Now) }
                TileTime(
                    now,
                    *LocalCardAmbient providesWithMedia state.cards,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                ) {
                    MediaScreenLayout(chromeStays = { true }) {
                        RoomsScreen(
                            state.home,
                            CountingPlatform(),
                            onSettings = {},
                            onRoomPage = {},
                            status = status,
                            onEditCard = {},
                            onUpdate = {},
                            postLayer = RoomPosts { state.swipe = LocalRoomSwipe.current },
                        )
                    }
                }
            }
        }
        waitForIdle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { clipFile(state) != null }
        runOnIdle { state.home.watch(state.target) {} }
        settle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { state.decoder.starts.isNotEmpty() }
    }

    private fun clipFile(state: ClipRooms) = state.home.media.file(state.target.media.bytes.hex())

    @Test
    fun aWatchedRowClipBelowTheFoldScrollsIntoViewAndOpens() = runSkikoOnMainClock(Phone) {
        assertWatchedClipBelowTheFoldOpensInView(ClipRooms(posterLast = true, inDetail = false))
    }

    @Test
    fun aWatchedDetailClipBelowTheFoldScrollsIntoViewAndOpens() = runSkikoOnMainClock(Phone) {
        assertWatchedClipBelowTheFoldOpensInView(ClipRooms(posterLast = true, inDetail = true))
    }

    private fun ComposeUiTest.assertWatchedClipBelowTheFoldOpensInView(state: ClipRooms) {
        showClip(state)
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val close = onNodeWithContentDescription(CLOSE).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(close.top >= root.top && close.bottom <= root.bottom, "close $close outside $root")
    }

    @Test
    fun scrollingTheSourceRoomKeepsTheClipInTheFullscreenViewer() = runSkikoOnMainClock(Phone) {
        val state = ClipRooms()
        showClip(state)
        val scroll = onAllNodes(hasScrollAction()).onFirst()
        val before = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        settle()
        assertTrue(scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > before)
        onNodeWithContentDescription(CLOSE).assertIsDisplayed()
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -10_000f) }
        settle()
        onNodeWithContentDescription(CLOSE).assertIsDisplayed()
        assertEquals(1, state.decoder.starts.size)
    }

    @Test
    fun switchingTheSourceRoomKeepsTheFullscreenClipPlayer() = runSkikoOnMainClock(Phone) {
        val state = ClipRooms()
        showClip(state)
        runOnIdle { state.home.select(state.rooms[1].id) }
        settle()
        assertEquals(state.rooms[1].id, state.selected)
        runOnIdle { state.home.select(state.rooms[0].id) }
        settle()
        assertEquals(state.rooms[0].id, state.selected)
        assertEquals(1, state.decoder.starts.size)
    }

    @Test
    fun aFingerWobblingAroundHalfWayNeitherStopsNorStartsTheClip() = runSkikoOnMainClock(Phone) {
        val state = ClipRooms()
        showClip(state)
        val swipe = checkNotNull(state.swipe)
        runOnIdle { swipe.pressed(true) }
        repeat(WOBBLES) {
            for (p in listOf(0.45f, 0.55f)) {
                runOnIdle { swipe.position.follow(p) }
                mainClock.advanceTimeBy(HOLD_MS)
                waitForIdle()
            }
        }
        runOnIdle { swipe.position.follow(0f) }
        runOnIdle { swipe.pressed(false) }
        settle()
        assertEquals(1, state.decoder.starts.size)
    }

    @Test
    fun backInAHiddenRoomPassesItsOpenedTile() = runSkikoOnMainClock(Phone) {
        val state = ClipRooms()
        showClip(state)
        runOnIdle { state.home.select(state.rooms[1].id) }
        settle()
        state.back.back()
        settle()
        assertEquals(0, state.backsPastTheRooms)
        runOnIdle { state.home.select(state.rooms[0].id) }
        settle()
        state.back.back()
        settle()
        assertEquals(1, state.backsPastTheRooms)
    }
}
