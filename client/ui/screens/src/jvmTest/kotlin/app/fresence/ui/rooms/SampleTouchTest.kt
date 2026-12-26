package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.height
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.postId
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.StickerId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private val READS = setOf("getModel", "getIntegrations", "getUpdater", "cardsOnScreen", "mediaOnScreen", "flightCallsign", "knownAirport", "previewInvite")
private const val HOLD_STEP_MS = 25L
private const val HOLD_STEPS = 40
private const val HOLD_DEPTH_DP = 30
private const val FILE_WAIT_MS = 20_000L

private class Watched(inner: Agent) {
    val calls = mutableListOf<String>()

    val agent: Agent = Proxy.newProxyInstance(Agent::class.java.classLoader, arrayOf(Agent::class.java)) { _, method, args ->
        calls += method.name
        try {
            method.invoke(inner, *(args ?: emptyArray()))
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    } as Agent

    fun writesSince(mark: Int): List<String> = calls.drop(mark).filter { it !in READS }
}

private class Arriving(clock: DemoClock, private val full: AppModel) : Agent by SampleAgent(clock, full) {
    override val model = MutableStateFlow(only(setOf(Sample.me)))

    fun arrive(friend: AccountId) = model.update { only(setOf(Sample.me, friend)).copy(config = it.config) }

    override suspend fun editConfig(edit: (Config) -> Config) = model.update { it.copy(config = edit(it.config)) }

    private fun only(keep: Set<AccountId>): AppModel = full.copy(
        rooms = full.rooms.map { room -> room.copy(members = room.members.filter { it.account in keep }) },
        cards = full.cards.mapValues { (_, cards) -> cards.filterKeys { it in keep } },
    )
}

@OptIn(ExperimentalTestApi::class)
class SampleTouchTest : MainClockTest() {
    private val clock = DemoClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun firstHome(): AppModel = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false, launch_shown = true))
        .copy(rooms = emptyList(), cards = emptyMap(), people = emptyMap())

    private fun ComposeUiTest.home(state: RoomsState, agent: Agent) {
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                val zone = LocalZone.current
                val status = remember { closing(StatusState(agent, clock, zone)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                ) {
                    MediaScreenLayout {
                        RoomsScreen(state, BarePlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {})
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.holdOn(name: String) {
        val bounds = onAllNodesWithText(name).onFirst().fetchSemanticsNode().boundsInRoot
        val width = onRoot().fetchSemanticsNode().size.width
        val at = Offset(width * HOLD_ACROSS, bounds.top + HOLD_DEPTH_DP * density.density)
        onRoot().performTouchInput { down(at) }
        repeat(HOLD_STEPS) { step ->
            mainClock.advanceTimeBy(HOLD_STEP_MS)
            onRoot().performTouchInput { moveTo(at + Offset(if (step % 2 == 0) 1f else -1f, 0f)) }
        }
    }

    @Test
    fun aHoldOnASampleOffersStickersAndNoActionThatNeedsARoom() = runSkikoOnMainClock(size = PHONE) {
        val watched = Watched(SampleAgent(clock, firstHome()))
        val state = closing(RoomsState(watched.agent, clock, awaitedJoin = AwaitedJoin()))
        home(state, watched.agent)
        val mark = watched.calls.size

        holdOn("Theo")
        onAllNodesWithText("Sticker").assertCountEquals(1)
        onAllNodesWithText("Hide").assertCountEquals(0)
        onAllNodesWithText("Edit card").assertCountEquals(0)
        onAllNodesWithText("Leave").assertCountEquals(0)
        onAllNodesWithText("Report").assertCountEquals(0)
        onNodeWithText("Sticker").performClick()
        waitForIdle()

        val draft = assertNotNull(state.draft)
        assertEquals(SamplesRoom, draft.room)
        assertEquals(Sample.theo, draft.owner)
        assertEquals(emptyList(), watched.writesSince(mark))
    }

    @Test
    fun openingASamplePhotoOpensTheMediaViewerAndTouchesNoWritePath() = runSkikoOnMainClock(size = PHONE) {
        val watched = Watched(SampleAgent(clock, firstHome()))
        val state = closing(RoomsState(watched.agent, clock, awaitedJoin = AwaitedJoin()))
        home(state, watched.agent)
        val mark = watched.calls.size
        val posts = state.sampleHome.cards.filterIsInstance<PersonUi>().first { it.account == Sample.ilya }.card.posts
        assertTrue(posts.isNotEmpty(), "Ilya has no photo post")
        waitUntil(timeoutMillis = FILE_WAIT_MS) { posts.all { state.media.file(it.postId) != null } }
        onAllNodesWithContentDescription("Close").assertCountEquals(0)

        onNodeWithText("New photo").performClick()
        waitUntil(timeoutMillis = FILE_WAIT_MS) { onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty() }

        assertEquals(emptyList(), watched.writesSince(mark))
        assertTrue(watched.calls.drop(mark).none { it == "openMedia" })
    }

    @Test
    fun aStickerPutOnASampleStaysOnThisDeviceAndIsGoneWithTheSamples() = runTestOnMain {
        val full = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false))
        val agent = Arriving(clock, full)
        val watched = Watched(agent)
        val state = closing(RoomsState(watched.agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        val theo = checkNotNull(state.sampleHome.card(Sample.theo))
        val before = theo.stickers.size
        val mark = watched.calls.size

        assertTrue(state.stick(SamplesRoom, Sample.theo, theo.stickers.first().sticker))
        val stuck = checkNotNull(state.sampleHome.card(Sample.theo))
        assertEquals(before + 1, stuck.stickers.size)
        assertTrue(stuck.canTear)
        assertEquals(emptyList(), watched.writesSince(mark))

        agent.arrive(Sample.nora)
        runCurrent()
        state.handoffShown()

        assertEquals(before, checkNotNull(state.sampleHome.card(Sample.theo)).stickers.size)
        assertEquals(listOf("editConfig"), watched.writesSince(mark))
        val next = closing(RoomsState(watched.agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(next.sampleHome.cards.isEmpty())
    }

    @Test
    fun aSampleWhosePillPostMovesIntoItsDetailDoesNotShrinkByThePillBeforeItGrows() = runSkikoOnMainClock(size = PHONE) {
        val watched = Watched(SampleAgent(clock, firstHome()))
        val state = closing(RoomsState(watched.agent, clock, awaitedJoin = AwaitedJoin()))
        home(state, watched.agent)
        val posts = state.sampleHome.cards.filterIsInstance<PersonUi>().first { it.account == Sample.ilya }.card.posts
        waitUntil(timeoutMillis = FILE_WAIT_MS) { posts.all { state.media.file(it.postId) != null } }
        val card = onAllNodesWithText("Ilya").onFirst()
        val closed = card.getUnclippedBoundsInRoot().height
        mainClock.autoAdvance = false
        card.performSemanticsAction(SemanticsActions.OnClick)
        val heights = List(OPEN_FRAMES) {
            mainClock.advanceTimeByFrame()
            card.getUnclippedBoundsInRoot().height
        }
        mainClock.autoAdvance = true
        assertTrue(heights.all { it >= closed }, "the closed card was $closed tall and the open went through $heights")
    }

    @Test
    fun theNotesOnASampleMakeRoomWhileANewOneIsStillFlyingNotAfterItLands() = runSkikoOnMainClock(size = PHONE) {
        val agent = SampleAgent(clock, firstHome())
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        home(state, agent)
        val theo = checkNotNull(state.sampleHome.card(Sample.theo))
        runBlocking { repeat(2) { state.stick(SamplesRoom, Sample.theo, theo.stickers.first().sticker) } }
        waitForIdle()
        val notes = { onAllNodesWithContentDescription("gg", substring = true).fetchSemanticsNodes().map { it.boundsInRoot.left } }
        val resting = notes()

        state.openDraft(StickerDraft(SamplesRoom, Sample.theo, "Theo", stack = theo.stickers.size + 1).apply { flying = true })
        waitForIdle()

        assertNotEquals(resting, notes(), "the row waits for the landing to make room")
    }

    @Test
    fun aTornSampleStickerLeavesTheStackAsItWas() = runTestOnMain {
        val state = closing(RoomsState(Watched(SampleAgent(clock, firstHome())).agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        val theo = checkNotNull(state.sampleHome.card(Sample.theo))
        state.stick(SamplesRoom, Sample.theo, theo.stickers.first().sticker)
        val stuck = checkNotNull(state.sampleHome.card(Sample.theo))

        assertTrue(state.tear(SamplesRoom, stuck, StickerId(stuck.stickers.last().sticker.id)))

        assertEquals(theo.stickers.map { it.sticker.id }, checkNotNull(state.sampleHome.card(Sample.theo)).stickers.map { it.sticker.id })
        assertFalse(checkNotNull(state.sampleHome.card(Sample.theo)).canTear)
    }

    @Test
    fun aPileClosedAfterItsNotesChangedOrderLandsEachWhereTheCardKeepsIt() = closingAReorderedPile(taps = listOf(0, 1), restMs = PILE_REST_MS)

    @Test
    fun aPileClosedRightAfterATapLandsEachNoteWhereTheCardKeepsIt() = closingAReorderedPile(taps = listOf(0), restMs = 0)

    private fun closingAReorderedPile(taps: List<Int>, restMs: Long) = runSkikoOnMainClock(size = PHONE) {
        val agent = SampleAgent(clock, sampleModel(clock.now()))
        home(closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())), agent)
        val before = rowPlaces()
        mainClock.autoAdvance = false
        onNodeWithContentDescription(THEO_NOTES.last(), substring = true).performTouchInput { click() }
        mainClock.advanceTimeBy(PILE_REST_MS)
        taps.forEach { note ->
            onNodeWithTag("pile-note-$note").performTouchInput { click() }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeBy(restMs)
        }
        onRoot().performTouchInput { click(SCRIM_POINT) }
        var landed = assertNotNull(pilePlaces())
        var frames = 0
        while (true) {
            mainClock.advanceTimeByFrame()
            landed = pilePlaces() ?: break
            assertTrue(++frames < CLOSE_FRAMES, "the pile never closed")
        }

        assertNotEquals(before, landed, "the taps did not change the order")
        repeat(CARD_FRAMES) { frame ->
            rowPlaces().forEachIndexed { note, place ->
                val off = (place - landed[note]).getDistance()
                assertTrue(off <= 1f, "${THEO_NOTES[note]} is $off px from where it landed, $frame frames after the pile")
            }
            mainClock.advanceTimeByFrame()
        }
    }

    private fun ComposeUiTest.rowPlaces(): List<Offset> =
        THEO_NOTES.map { onNodeWithContentDescription(it, substring = true).fetchSemanticsNode().boundsInRoot.center }

    private fun ComposeUiTest.pilePlaces(): List<Offset>? {
        fun placeOf(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.center
        val top = placeOf("pile-top") ?: return null
        return THEO_NOTES.indices.map { placeOf("pile-note-$it") ?: top }
    }

    @Test
    fun theSamplesNeverReactBackWhateverIsPutOnThem() = runTestOnMain {
        val state = closing(RoomsState(Watched(SampleAgent(clock, firstHome())).agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        val theo = checkNotNull(state.sampleHome.card(Sample.theo))
        state.stick(SamplesRoom, Sample.theo, theo.stickers.first().sticker)
        val stacks = state.sampleHome.cards.filterIsInstance<PersonUi>().associate { it.account to it.stickers.size }

        repeat(2 * SampleTimeline.LAP.inWholeSeconds.toInt()) {
            clock.advance(1.seconds)
            advanceTimeBy(1.seconds)
            runCurrent()
        }

        assertEquals(stacks, state.sampleHome.cards.filterIsInstance<PersonUi>().associate { it.account to it.stickers.size })
    }
}

private val PHONE = androidx.compose.ui.geometry.Size(411f, 2400f)
private const val HOLD_ACROSS = 0.77f
private const val OPEN_FRAMES = 20
private const val PILE_REST_MS = 2_000L
private const val CLOSE_FRAMES = 300
private const val CARD_FRAMES = 40
private val SCRIM_POINT = Offset(8f, 60f)
private val THEO_NOTES = listOf("gg", "rematch?", "sleep!")
