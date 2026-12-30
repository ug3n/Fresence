package app.fresence.ui.factory

import androidx.compose.runtime.saveable.SaverScope
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.scene.TileAgentView
import app.fresence.model.scene.TileIdea
import app.fresence.model.scene.TileKnob
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.ui.app.HomeOpened
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-01-15T12:00:00Z")
private val SIZE = TileSize(2, 2)
private const val TILE = "steps"
private const val LINE = "date +%s"

internal class Host : TileAgentHost {
    override val state = MutableStateFlow<TileAgentState>(TileAgentState.Off)

    override suspend fun connect() {
        state.value = TileAgentState.Serving("url", "token")
    }

    override suspend fun disconnect() {
        state.value = TileAgentState.Off
    }

    override val run = MutableStateFlow<TileRun?>(null)

    var found = emptyList<TileAgentProgram>()
    val started = mutableListOf<Pair<String, String>>()
    var ready = CompletableDeferred(Unit)
    var stops = 0

    override suspend fun agents() = found

    override suspend fun start(tile: String, agent: String): Boolean {
        ready.await()
        if (state.value is TileAgentState.PortTaken) return false
        started += tile to agent
        found = found.map { it.copy(picked = it.id == agent) }
        run.value = TileRun.Drawing(tile, found.first { it.id == agent }.name, NOW)
        return true
    }

    override suspend fun stop() {
        stops++
        run.value = null
    }

    override fun said() = "Not logged in"
}

private val OPENCODE = TileAgentProgram("opencode", "OpenCode", starts = true, picked = false)
private val CLAUDE = TileAgentProgram("claude", "Claude Code", starts = false, picked = false)

internal class Tiles(override val tileAgentHost: TileAgentHost? = Host()) : CustomTiles {
    override val view = MutableStateFlow(CustomTilesView())
    val drawn = MutableStateFlow(TilePreview())
    val asked = mutableListOf<String>()
    var stops = 0
    val stopped = mutableListOf<String>()
    var pasted: TilePasted = TilePasted.Problem("no program")

    fun link(here: TileAgentStatus?, client: String = "claude-code") = view.update {
        it.copy(agent = TileAgentView(client, DeviceId("desk".encodeUtf8()), here))
    }

    fun hold(vararg notes: String, wish: TileWishView? = null) = view.update {
        val versions = notes.mapIndexed { index, note -> TileVersion(index + 1, note, NOW) }
        it.copy(tiles = listOf(CustomTile(TILE, "Steps", null, versions, wish, null)))
    }

    override fun newCustomTile() = TILE

    override suspend fun exampleTiles() = listOf(Scene())

    var wishRefusal: ClientError? = null

    var gate: CompletableDeferred<Unit>? = null

    override suspend fun askForTile(tile: String, text: String, madeAt: Instant?) {
        gate?.await()
        wishRefusal?.let { throw it }
        asked += text
    }

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup, madeAt: Instant?, remakes: String?) =
        askForTile(request, text)

    override suspend fun stopAsking(tile: String) {
        stops++
        stopped += tile
    }

    override fun tilePreview(looks: Flow<TileLook>): Flow<TilePreview> = combine(looks, drawn) { _, preview -> preview }

    override fun tilePreviews(looks: Flow<TileLook>) = emptyFlow<Map<TileSize, TilePreview>>()

    var checks: suspend () -> Unit = {}

    override suspend fun pasteTile(tile: String, answer: String) = checks().let { pasted }

    val tasked = mutableListOf<String>()

    override suspend fun tileTask(tile: String, text: String) = "task: $text".also { tasked += text }

    override suspend fun tileRef(look: TileLook): ElementRef = error("the page calls back")

    override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef = error("the page calls back")

    override suspend fun tuneTile(look: TileLook) = Unit

    override suspend fun approveTileLine(tile: String, line: String) = Unit

    override suspend fun removeCustomTile(tile: String) = Unit

    override suspend fun actOnTile(tile: String, act: String, value: KnobValue?, room: RoomId?): TileUndo? = null

    override suspend fun touchTile(of: FriendTile, act: String, value: KnobValue?): TileTouched? = null

    override suspend fun keepTileOpen(of: FriendTile): Nothing = awaitCancellation()

    override fun undoTile(undo: TileUndo) = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
class FactoryStateTest : MainClockTest() {
    private fun TestScope.factory(tiles: Tiles, draft: FactoryDraft? = null, tile: String = TILE) = closing(
        FactoryState(
            tiles,
            tile,
            SIZE,
            object : Clock {
                override fun now() = NOW
            },
            draft,
        ),
    ).also { runCurrent() }

    @Test
    fun theAnswerStepIsNotLostWithTheProcessOrThePage() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val before = factory(tiles)
        before.text = "steps"
        before.handOut {}
        runCurrent()
        val opened = HomeOpened()
        opened.keep(before.draft())
        val restored = restored(opened)
        assertEquals(TILE, restored.newTile(tiles))

        val after = factory(tiles, draft = restored.draftOn(TILE))
        assertEquals(FactoryPage.Handoff(listOf(Scene()), handed = true), after.page.value)
        assertEquals("steps", after.text)

        tiles.tasked.clear()
        tiles.pasted = TilePasted.Added(1)
        tiles.hold("Pasted")
        after.paste("tile({})")
        stage(after)
        assertEquals(listOf("steps"), tiles.tasked)
        restored.keep(after.draft())
        assertNull(restored.draftOn(TILE))
    }

    @Test
    fun anUntouchedPageDoesNotOverwriteTheAnswerStillAwaited() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val waiting = factory(tiles)
        waiting.text = "steps"
        waiting.handOut {}
        runCurrent()
        val opened = HomeOpened()
        opened.keep(waiting.draft())

        val untouched = factory(tiles, tile = "untouched")
        opened.keep(untouched.draft())
        assertEquals(TILE, opened.newTile(tiles))

        untouched.text = "moon"
        untouched.handOut {}
        runCurrent()
        opened.keep(untouched.draft())
        assertEquals("untouched", opened.newTile(tiles))
    }

    @Test
    fun theIdeaIsNotErasedOnTheWayToAnAgentOnAComputer() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        val opened = HomeOpened()
        fun keep() = opened.keep(state.draft())
        state.text = "steps"
        keep()

        state.connect()
        runCurrent()
        assertIs<FactoryPage.Connecting>(state.page.value)
        keep()
        assertEquals("steps", opened.draftOn(TILE)?.text)

        tiles.link(TileAgentStatus.LISTENING)
        runCurrent()
        assertIs<FactoryPage.FirstRequest>(state.page.value)
        keep()
        assertEquals("steps", opened.draftOn(TILE)?.text)

        state.ask()
        runCurrent()
        tiles.hold("Drawn")
        runCurrent()
        keep()
        assertNull(opened.draftOn(TILE))
    }

    @Test
    fun aRemovedTileDoesNotComeBackAsAnUnsentDraft() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        tiles.hold("one")
        val state = factory(tiles)
        val opened = HomeOpened()
        fun keep() = opened.keep(state.draft())
        state.text = "make it red"
        keep()

        state.markRemoved()
        tiles.view.update { it.copy(tiles = emptyList()) }
        runCurrent()
        keep()

        assertNull(opened.draftOn(TILE))
    }

    @Test
    fun aRefusedAnswerDoesNotTurnBackIntoThePlainAnswerStepAfterTheProcessDies() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val before = factory(tiles)
        before.text = "steps"
        before.handOut {}
        before.paste("tile({ cups: 0 })")
        runCurrent()
        val opened = HomeOpened()
        opened.keep(before.draft())

        val after = factory(tiles, draft = restored(opened).draftOn(TILE))
        assertEquals(before.page.value, after.page.value)
        val sent = mutableListOf<String>()
        after.sendProblem(sent::add)
        for (part in listOf("task: steps", "tile({ cups: 0 })", "no program")) assertTrue(part in sent.single(), sent.single())

        after.paste("tile({" + "x".repeat(1_000_000))
        runCurrent()
        opened.keep(after.draft())
        val saved = checkNotNull(with(HomeOpened.Saver) { SaverScope { true }.save(opened) })
        assertTrue(saved.toString().length < 100_000, "a saved instance state has about half a megabyte for the whole app")
    }

    private fun HomeOpened.newTile(tiles: Tiles) = factoryTile(FactoryVisit(null, SIZE), tiles.view.value, emptyList())

    private fun Tiles.show(vararg tiles: CustomTile) = view.update { it.copy(tiles = tiles.toList()) }

    private fun asked(tile: String, wish: String, vararg versions: TileVersion) =
        CustomTile(tile, "", null, versions.toList(), TileWishView.Waiting(wish, NOW), null)

    private suspend fun TestScope.refused(tiles: Tiles, tile: String, words: String, opened: HomeOpened) {
        tiles.wishRefusal = ClientError.Limit("tiles_full", null)
        val state = factory(tiles, tile = tile)
        state.text = words
        assertFailsWith<ClientError.Limit> { state.ask()?.await() }
        runCurrent()
        opened.keep(state.draft())
        tiles.wishRefusal = null
    }

    @Test
    fun wordsRefusedForANewTileAreThereOnTheNextTapOnNewTile() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        refused(tiles, "a", "a river", opened)

        val restored = restored(opened)
        assertEquals("a", restored.newTile(tiles))
        assertEquals("a river", factory(tiles, draft = restored.draftOn("a"), tile = "a").text)
    }

    @Test
    fun takingBackAnotherTileKeepsTheRefusedWords() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        tiles.show(asked("b", "a clock"))
        refused(tiles, "a", "a river", opened)

        val other = factory(tiles, tile = "b")
        other.stop()
        runCurrent()
        opened.keep(other.draft())
        assertEquals("a", opened.newTile(tiles))
        tiles.show()

        val restored = restored(opened)
        assertEquals("a", restored.newTile(tiles), "the words nobody has asked for yet come first")
        assertEquals("a river", factory(tiles, draft = restored.draftOn("a"), tile = "a").text)
        assertEquals("a clock", factory(tiles, draft = restored.draftOn("b"), tile = "b").text)
        restored.keep(FactoryDraft("a", ""))
        assertEquals("b", restored.newTile(tiles))
    }

    private fun TestScope.leftWhileSending(tiles: Tiles, opened: HomeOpened, words: String = "a river") {
        tiles.gate = CompletableDeferred()
        val state = factory(tiles, tile = "a")
        state.text = words
        state.ask()
        runCurrent()
        opened.keep(state.draft())
        state.close()
    }

    @Test
    fun aRefusalAfterThePageWasLeftKeepsTheWords() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftWhileSending(tiles, opened)
        tiles.show(asked("a", "a river"))
        assertNull(opened.newTile(tiles), "the queued request stands on its own page")
        val waiting = factory(tiles, draft = opened.draftOn("a"), tile = "a")
        assertEquals("", waiting.text)
        opened.keep(waiting.draft())
        waiting.close()

        tiles.show()

        assertEquals("a", opened.newTile(tiles))
        assertEquals("a river", factory(tiles, draft = opened.draftOn("a"), tile = "a").text)
    }

    @Test
    fun aRefusalOnTheNextVisitReturnsTheWordsToTheField() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftWhileSending(tiles, opened)
        tiles.show(asked("a", "a river"))
        val state = factory(tiles, draft = opened.draftOn("a"), tile = "a")
        assertEquals("", state.text)

        tiles.show()
        runCurrent()

        assertEquals("a river", state.text)
    }

    @Test
    fun theAccountLoadingAfterThePageDoesNotShowTheRequestTwice() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftWhileSending(tiles, opened)
        val state = factory(tiles, draft = restored(opened).draftOn("a"), tile = "a")

        tiles.show(asked("a", "a river"))
        runCurrent()

        assertEquals("", state.text)
    }

    @Test
    fun wordsOfAWishThatWasDrawnDoNotComeBack() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftWhileSending(tiles, opened)
        val drawn = asked("a", "a river", TileVersion(1, "", NOW)).copy(wish = null)
        tiles.show(drawn)
        assertNull(opened.newTile(tiles))
        assertEquals("", factory(tiles, draft = opened.draftOn("a"), tile = "a").text)

        opened.dropDrawn(tiles.view.value, emptyList())
        tiles.show()

        assertNull(opened.newTile(tiles))
    }

    @Test
    fun wordsDrawnWhileThePageIsOpenAreNotKept() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        val state = leftAfterQueueing(tiles, opened)

        tiles.show(asked("a", "a river", TileVersion(1, "", NOW)).copy(wish = TileWishView.Improving("a river")))
        runCurrent()
        opened.keep(state.draft())

        assertEquals(emptyMap(), opened.drafts)
        tiles.show()
        runCurrent()
        assertEquals("", state.text)
    }

    @Test
    fun wordsOfARequestRemovedWithTheCrossDoNotComeBack() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftAfterQueueing(tiles, opened).close()

        tiles.show()
        opened.forget(setOf("a"))

        assertNull(opened.newTile(tiles))
    }

    private fun TestScope.leftAfterQueueing(tiles: Tiles, opened: HomeOpened, vararg versions: TileVersion): FactoryState {
        val state = factory(tiles, tile = "a")
        state.text = "a river"
        state.ask()
        tiles.show(asked("a", "a river", *versions))
        runCurrent()
        opened.keep(state.draft())
        return state
    }

    @Test
    fun wordsOfARequestSentOfflineReturnWhenTheServerRefusesItLater() = runTestOnMain {
        val tiles = Tiles()
        val left = HomeOpened()
        leftAfterQueueing(tiles, left).close()
        val opened = restored(left)
        assertNull(opened.newTile(tiles), "the queued request stands on its own page")

        tiles.show()

        assertEquals("a", opened.newTile(tiles))
        assertEquals("a river", factory(tiles, draft = opened.draftOn("a"), tile = "a").text)
    }

    @Test
    fun wordsOfARequestSentOfflineReturnToTheOpenPageWhenTheServerRefusesItLater() = runTestOnMain {
        val tiles = Tiles()
        val state = leftAfterQueueing(tiles, HomeOpened())
        assertEquals("", state.text)

        tiles.show()
        runCurrent()

        assertEquals("a river", state.text)
    }

    @Test
    fun aCorrectionOnItsWayIsNotLostWhileTheAccountIsStillLoading() = runTestOnMain {
        val tiles = Tiles()
        val left = HomeOpened()
        val made = TileVersion(1, "", NOW)
        tiles.show(asked("a", "", made).copy(wish = null))
        leftAfterQueueing(tiles, left, made).close()
        val opened = restored(left)

        opened.dropDrawn(CustomTilesView(), emptyList())
        tiles.show(asked("a", "", made).copy(wish = null))

        assertEquals("a river", factory(tiles, draft = opened.draftOn("a"), tile = "a").text)
    }

    @Test
    fun aDrawingOfAnEarlierRequestDoesNotDropTheOneOnItsWay() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftAfterQueueing(tiles, opened).close()
        val earlier = TileVersion(1, "", NOW)
        tiles.show(asked("a", "a river", earlier))
        opened.dropDrawn(tiles.view.value, emptyList())

        tiles.show(asked("a", "", earlier).copy(wish = null))
        opened.dropDrawn(tiles.view.value, emptyList())

        assertEquals("a river", factory(tiles, draft = opened.draftOn("a"), tile = "a").text)
    }

    @Test
    fun wordsOfATileDrawnOnAnotherDeviceDoNotComeBackWhenItsVersionArrivesBeforeItsWish() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        val state = leftAfterQueueing(tiles, opened)
        val version = TileVersion(1, "", NOW)
        val waiting = asked("a", "a river")

        val steps = listOf(
            waiting.copy(wish = TileWishView.Working("a river")),
            waiting.copy(wish = TileWishView.Working("a river"), versions = listOf(version)),
            waiting.copy(wish = TileWishView.Improving("a river"), versions = listOf(version)),
            waiting.copy(wish = null, versions = listOf(version)),
        )
        for (step in steps) {
            tiles.show(step)
            runCurrent()
            opened.dropDrawn(tiles.view.value, emptyList())
        }

        assertEquals("", state.text)
        assertEquals(emptyMap(), opened.drafts)
    }

    private fun TestScope.failedOtherRequest(tiles: Tiles): FactoryState {
        val state = leftAfterQueueing(tiles, HomeOpened())
        tiles.show()
        runCurrent()
        state.text = ""
        tiles.show(asked("a", "a clock").copy(wish = TileWishView.Failed("a clock")))
        runCurrent()
        return state
    }

    @Test
    fun tryAgainSendsTheRequestThatFailedAndNotAnEarlierRefusedOne() = runTestOnMain {
        val tiles = Tiles()
        val state = failedOtherRequest(tiles)

        state.retry()
        runCurrent()

        assertEquals(listOf("a river", "a clock"), tiles.asked)
    }

    @Test
    fun takeBackReturnsTheRequestThatStandsAndNotAnEarlierRefusedOne() = runTestOnMain {
        val tiles = Tiles()
        val state = failedOtherRequest(tiles)

        state.stop()

        assertEquals("a clock", state.text)
    }

    @Test
    fun aLongFailedRequestAskedAgainKeepsItsWholeText() = runTestOnMain {
        val tiles = Tiles()
        val words = "a river ".repeat(200).trim()
        val cut = words.take(WISH_CHARS)
        val state = factory(tiles, tile = "a")
        state.text = words
        state.ask()
        tiles.show(asked("a", cut).copy(wish = TileWishView.Failed(cut)))
        runCurrent()
        assertEquals("", state.text)

        state.retry()
        runCurrent()
        tiles.show()
        runCurrent()

        assertEquals(words, state.text)
    }

    @Test
    fun aLongRequestRefusedAfterLeavingKeepsItsWholeText() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        val words = "a river ".repeat(200).trim()
        leftWhileSending(tiles, opened, words)

        assertEquals(words, factory(tiles, draft = opened.draftOn("a"), tile = "a").text)
    }

    @Test
    fun severalRefusedAnswersDoNotSwellTheSavedState() = runTestOnMain {
        val opened = HomeOpened()
        for (tile in 1..20) {
            val refusal = Refusal.Answer.of("no program", "tile({" + "x".repeat(20_000)).kept()
            opened.keep(FactoryDraft("t$tile", "steps", handed = true, refusal = refusal))
        }

        val saved = checkNotNull(with(HomeOpened.Saver) { SaverScope { true }.save(opened) })
        assertTrue(saved.toString().length < 100_000)
        assertEquals(20, restored(opened).drafts.size)
    }

    private fun restored(opened: HomeOpened): HomeOpened {
        val saved = checkNotNull(with(HomeOpened.Saver) { SaverScope { true }.save(opened) })
        return checkNotNull(HomeOpened.Saver.restore(saved))
    }

    @Test
    fun theCopiedTaskPastedBackSaysItIsNotTheAnswer() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        state.text = "steps"
        var copied = ""
        state.handOut { copied = it }
        runCurrent()
        tiles.pasted = TilePasted.Problem("no program", quotesTask = true)

        state.paste(copied.replace(" ", "\r\n"))
        runCurrent()

        assertEquals(FactoryPage.Handoff(listOf(Scene()), handed = true, refusal = Refusal.Task()), state.page.value)
        assertEquals("steps", state.text)

        val opened = HomeOpened()
        opened.keep(state.draft())
        val after = factory(tiles, draft = restored(opened).draftOn(TILE))
        assertEquals(state.page.value, after.page.value)
    }

    @Test
    fun anAnswerThatQuotesTheTaskIsTakenWhenItsProgramIs() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        state.text = "steps"
        var copied = ""
        state.handOut { copied = it }
        runCurrent()
        tiles.pasted = TilePasted.Added(1)

        state.paste("$copied\ntile({})")
        runCurrent()

        assertEquals("", state.text)
    }

    @Test
    fun whatTheCheckFoundInAPastedTileIsOfferedWithTheVersionItWasFoundIn() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("Before")
        val state = factory(tiles)
        state.openChat()
        tiles.pasted = TilePasted.Added(2, "a text past the edge")
        tiles.hold("Before", "Pasted")

        state.paste("tile({})")
        assertEquals("a text past the edge", stage(state).problem)

        state.turnTo(1)
        runCurrent()
        assertNull(stage(state).problem)
        state.turnTo(2)
        runCurrent()
        assertEquals("a text past the edge", stage(state).problem)

        tiles.pasted = TilePasted.Added(3)
        tiles.hold("Before", "Pasted", "Again")
        state.paste("tile({})")
        assertNull(stage(state).problem)
    }

    @Test
    fun anAnswerThatFailsWhenPastedFromTheStageOpensTheRefusedAnswerStep() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("Pasted")
        val state = factory(tiles)
        tiles.pasted = TilePasted.Problem("no program")

        state.paste("tile({})")
        runCurrent()

        assertEquals(FactoryPage.Chat("no program"), state.page.value)
    }

    @Test
    fun unrelatedClipboardTextPastedByMistakeIsNeitherSavedNorSentBack() = runTestOnMain {
        val state = factory(Tiles(tileAgentHost = null))
        state.text = "steps"
        state.handOut {}
        state.paste("my card number is 4111")
        runCurrent()

        val draft = state.draft()
        assertFalse("4111" in draft.toString(), draft.toString())
        val sent = mutableListOf<String>()
        state.sendProblem(sent::add)
        assertFalse("4111" in sent.single(), sent.single())
        assertTrue("no program" in sent.single(), sent.single())
    }

    @Test
    fun pastingBackWhatIsWrongDoesNotLoseTheRefusedAnswer() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        state.text = "steps"
        state.handOut {}
        state.paste("tile({ cups: 0 })")
        runCurrent()
        var copied = ""
        state.sendProblem { copied = it }
        tiles.pasted = TilePasted.Problem("no program", quotesTask = true)

        state.paste(copied)
        runCurrent()

        val opened = HomeOpened()
        opened.keep(state.draft())
        val after = factory(tiles, draft = restored(opened).draftOn(TILE))
        assertEquals(state.page.value, after.page.value)
        val sent = mutableListOf<String>()
        after.sendProblem(sent::add)
        assertEquals(listOf(copied), sent)
    }

    @Test
    fun aHugeIdeaDoesNotSwellTheSavedState() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        state.text = "x".repeat(1_000_000)
        assertEquals(2000, state.text.length)

        val opened = HomeOpened()
        opened.keep(state.draft())
        assertEquals(2000, restored(opened).draftOn(TILE)?.text?.length)
    }

    @Test
    fun aRefusedAnswerSentToANewChatCarriesTheWholeTask() = runTestOnMain {
        val state = factory(Tiles(tileAgentHost = null))
        state.text = "steps"
        state.handOut {}
        state.paste("tile({ cups: 0 })")
        runCurrent()

        val sent = mutableListOf<String>()
        state.sendProblem(sent::add)
        val message = sent.single()
        for (part in listOf("task: steps", "tile({ cups: 0 })", "no program")) assertTrue(part in message, message)
    }

    @Test
    fun theTilePageSaysWhenSendLeavesForAnAiApp() = runTestOnMain {
        for (linked in listOf(false, true)) {
            val tiles = Tiles(tileAgentHost = null)
            tiles.hold("one")
            if (linked) tiles.link(TileAgentStatus.LISTENING)
            assertEquals(!linked, stage(factory(tiles)).handsOut)
        }
    }

    private fun TestScope.stage(state: FactoryState): FactoryPage.Stage {
        runCurrent()
        return assertIs<FactoryPage.Stage>(state.page.value)
    }

    private fun TestScope.firstWish(state: FactoryState): FirstWish? {
        runCurrent()
        return assertIs<FactoryPage.FirstRequest>(state.page.value).wish
    }

    @Test
    fun connectingAgainReplacesTheOldConnectionAndStartsTheAgent() {
        val lines = programOf("claude-code").setup(AgentTask("http://127.0.0.1:1/mcp", "secret", "wait for wishes")).lines()
        assertEquals("claude mcp remove --scope user fresence", lines[0])
        assertEquals("claude mcp add --transport http --scope user fresence http://127.0.0.1:1/mcp --header \"Authorization: Bearer secret\"", lines[1])
        assertEquals("claude --model sonnet --effort high \"wait for wishes\"", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun everyAgentGetsTheAddressAndTheTokenAndOnlyTheUnknownOneNoCommand() {
        val task = AgentTask("http://127.0.0.1:1/mcp", "secret", "wait for wishes")
        for (program in AGENTS) {
            val setup = program.setup(task)
            assertTrue(task.url in setup && "Bearer secret" in setup, setup)
            assertEquals(program.name != null, setup.endsWith("\"wait for wishes\""), setup)
        }
    }

    @Test
    fun theConnectionPageOpensWithTheAgentThatWasConnectedAndKeepsTheOneChosen() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.AWAY, client = "codex-mcp-client")
        val state = factory(tiles)
        fun program() = assertIs<FactoryPage.Connecting>(state.page.value).program.name

        state.connect()
        runCurrent()
        assertEquals("Codex", program())

        state.choose(programOf("opencode"))
        runCurrent()
        assertEquals("OpenCode", program())
        assertNull(programOf("some-other-agent").name)
    }

    @Test
    fun theColoursAreTheTileInEachToneOnceTheKnobsRest() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("A tap adds one")
        tiles.drawn.value = TilePreview(scene = Scene(), toned = true)
        val state = factory(tiles)
        assertEquals(emptyMap(), stage(state).tones)

        advanceTimeBy(1.seconds)
        assertEquals<Set<TileTone>>(TileTone.Named.entries.toSet(), stage(state).tones.keys)
    }

    @Test
    fun aPageWithNoAgentStartsWithTheRequestAndConnectsAnAgentByHand() = runTestOnMain {
        val tiles = Tiles()
        val state = factory(tiles)
        assertEquals(FactoryPage.FirstRequest(away = false, drawers = Drawers()), state.page.value)

        state.openChoice()
        state.startByHand(null)
        runCurrent()
        assertNull(assertIs<FactoryPage.Connecting>(state.page.value).program.name)
        state.startByHand(CLAUDE)
        runCurrent()
        assertEquals(FactoryPage.Connecting(TileAgentState.Serving("url", "token"), listOf(Scene())), state.page.value)

        tiles.link(TileAgentStatus.LISTENING)
        runCurrent()
        assertEquals(FactoryPage.FirstRequest(away = false), state.page.value)
    }

    @Test
    fun theIdeasOfTheAgentStayOnThePageWhileOneIsSent() = runTestOnMain {
        val tiles = Tiles()
        val ideas = listOf(TileIdea("Water", "a glass of water"))
        tiles.view.update { it.copy(ideas = ideas) }
        tiles.link(TileAgentStatus.LISTENING)
        val state = factory(tiles)
        assertEquals(FactoryPage.FirstRequest(away = false, ideas = ideas), state.page.value)

        tiles.hold(wish = TileWishView.Waiting("a glass of water", NOW))
        runCurrent()

        assertEquals(ideas, assertIs<FactoryPage.FirstRequest>(state.page.value).ideas)
    }

    @Test
    fun theConnectionOpensAgainAfterAnAgentWasThereAndClosesWhenItIsBack() = runTestOnMain {
        val serving = TileAgentState.Serving("url", "token")
        val tiles = Tiles()
        tiles.link(TileAgentStatus.AWAY)
        val state = factory(tiles)
        state.connect()
        runCurrent()
        assertEquals(FactoryPage.Connecting(serving, listOf(Scene())), state.page.value)

        tiles.link(TileAgentStatus.LISTENING)
        runCurrent()
        assertEquals(FactoryPage.FirstRequest(away = false), state.page.value)

        state.connect()
        runCurrent()
        assertEquals(FactoryPage.Connecting(serving, listOf(Scene()), connected = true), state.page.value)

        tiles.link(TileAgentStatus.WORKING)
        runCurrent()
        assertIs<FactoryPage.Connecting>(state.page.value)
    }

    @Test
    fun aDeviceThatCannotServeSaysSoAndCancelGoesBack() = runTestOnMain {
        val state = factory(Tiles(tileAgentHost = null))
        state.connect()
        runCurrent()
        assertEquals(FactoryPage.Connecting(null, listOf(Scene())), state.page.value)

        state.cancelConnecting()
        runCurrent()
        assertEquals(FactoryPage.Handoff(listOf(Scene())), state.page.value)
    }

    @Test
    fun anIdeaGoesOutToAnAiAppAndThePastedAnswerOpensTheTile() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        val sent = mutableListOf<String>()
        assertEquals(FactoryPage.Handoff(listOf(Scene())), state.page.value)
        assertTrue(state.page.value.handsOut)

        state.text = " steps "
        state.handOut(sent::add)
        runCurrent()
        assertEquals(listOf("task: steps"), sent)
        assertEquals(FactoryPage.Handoff(listOf(Scene()), handed = true), state.page.value)

        tiles.pasted = TilePasted.Added(1)
        tiles.hold("Pasted")
        state.paste("tile({})")
        assertEquals(FactoryLine.Note("Pasted"), stage(state).line)
        assertEquals("", state.text)
        assertEquals(emptyList(), tiles.asked)
    }

    @Test
    fun aBlankIdeaSendsNothing() = runTestOnMain {
        val state = factory(Tiles(tileAgentHost = null))
        state.text = "  \n "
        state.handOut { error("sent $it") }
        runCurrent()
        assertEquals(FactoryPage.Handoff(listOf(Scene())), state.page.value)
    }

    @Test
    fun theSystemBackStepsFromARefusedAnswerToTheIdeaAndOnlyThenLeaves() = runTestOnMain {
        val state = factory(Tiles(tileAgentHost = null))
        assertNull(state.backWithin(state.page.value))

        state.text = "steps"
        state.handOut {}
        state.paste("junk")
        runCurrent()
        assertEquals(FactoryPage.Handoff(listOf(Scene()), handed = true, refusal = Refusal.Answer.of("no program", "junk")), state.page.value)

        assertNotNull(state.backWithin(state.page.value)).invoke()
        runCurrent()
        assertEquals(FactoryPage.Handoff(listOf(Scene())), state.page.value)
        assertEquals("steps", state.text)
        assertNull(state.backWithin(state.page.value))
    }

    @Test
    fun aChangeAskedWithNoAgentGoesOutAndBackReturnsToTheTile() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        tiles.hold("one")
        val state = factory(tiles)
        state.text = "bigger"
        assertTrue(state.page.value.handsOut)

        val sent = mutableListOf<String>()
        state.handOut(sent::add)
        runCurrent()
        assertEquals(listOf("task: bigger"), sent)
        assertTrue(assertIs<FactoryPage.Handoff>(state.page.value).handed)

        assertNotNull(state.backWithin(state.page.value)).invoke()
        assertEquals("one", assertIs<FactoryLine.Note>(stage(state).line).text)
        assertEquals("bigger", state.text)
    }

    @Test
    fun anAgentIsAskedDirectlyFromAComputerAndFromAPhoneLinkedToOne() = runTestOnMain {
        for (host in listOf(Host(), null)) {
            val tiles = Tiles(host)
            tiles.link(TileAgentStatus.LISTENING)
            val state = factory(tiles)
            assertFalse(state.page.value.handsOut)

            state.text = "steps"
            state.ask()
            runCurrent()
            assertEquals(listOf("steps"), tiles.asked)
        }
    }

    @Test
    fun anAgentThatTurnsUpWhileTheAnswerIsAwaitedDoesNotTakeSendAgain() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        val state = factory(tiles)
        state.text = "steps"
        state.handOut {}
        tiles.link(TileAgentStatus.LISTENING)
        runCurrent()

        assertIs<FactoryPage.Handoff>(state.page.value)
        assertTrue(state.page.value.handsOut)
    }

    @Test
    fun theChatPathKeepsTheProblemAndLeavesForTheStageWithAVersion() = runTestOnMain {
        val tiles = Tiles()
        val state = factory(tiles)
        state.openChat()
        state.text = " steps "
        assertEquals("task: steps", state.task())
        state.paste("nothing")
        runCurrent()
        assertEquals(FactoryPage.Chat("no program", listOf(Scene())), state.page.value)

        tiles.pasted = TilePasted.Added(1)
        tiles.hold("Pasted")
        state.paste("tile({})")
        assertEquals(FactoryLine.Note("Pasted"), stage(state).line)
    }

    @Test
    fun aPastedAnswerShowsThatItIsCheckedOverTheOldProblem() = runTestOnMain {
        val tiles = Tiles()
        val state = factory(tiles)
        state.openChat()
        state.paste("nothing")
        runCurrent()
        tiles.checks = { delay(2.seconds) }
        state.paste("tile({})")
        runCurrent()
        assertEquals(FactoryPage.Chat("no program", listOf(Scene()), checking = true), state.page.value)

        advanceTimeBy(3.seconds)
        assertEquals(FactoryPage.Chat("no program", listOf(Scene())), state.page.value)
    }

    @Test
    fun aChangeTakenBackReturnsToTheField() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("one", wish = TileWishView.Waiting("a red cup", NOW))
        val state = factory(tiles)
        runCurrent()
        state.stop()
        assertEquals("a red cup", state.text)
    }

    @Test
    fun theSystemBackLeavesTheChatAndNotAToolOfTheTile() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one")
        val state = factory(tiles)
        state.open(FactoryTool.DETAILS)
        runCurrent()
        assertNull(state.backWithin(state.page.value))

        state.openChat()
        runCurrent()
        assertNotNull(state.backWithin(state.page.value))
    }

    @Test
    fun theVersionsBesideTheShownOneAreDrawn() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one", "two", "three")
        tiles.drawn.value = TilePreview(scene = Scene())
        val state = factory(tiles)
        assertEquals(setOf(2, 3), stage(state).scenes.keys)

        state.turnTo(2)
        assertEquals(setOf(1, 2, 3), stage(state).scenes.keys)
    }

    @Test
    fun aVersionKeepsItsLastSceneWhileANewOneIsComputed() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one", "two", "three")
        tiles.drawn.value = TilePreview(scene = Scene())
        val state = factory(tiles)
        assertEquals(setOf(2, 3), stage(state).scenes.keys)

        tiles.drawn.value = TilePreview()
        state.turnTo(1)
        assertEquals(setOf(2, 3), stage(state).scenes.keys)

        tiles.drawn.value = TilePreview(scene = Scene())
        assertEquals(setOf(1, 2, 3), stage(state).scenes.keys)
    }

    @Test
    fun aNewVersionTurnsThePageOnlyFromTheNewestOne() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("one", "two")
        val state = factory(tiles)
        assertEquals(2, stage(state).shown)

        tiles.hold("one", "two", "three")
        assertEquals(3, stage(state).shown)

        state.turnTo(1)
        tiles.hold("one", "two", "three", "four")
        assertEquals(1, stage(state).shown)

        state.turnTo(4)
        tiles.hold("one", "two", "three", "four", "five")
        assertEquals(5, stage(state).shown)
    }

    @Test
    fun theStatusLineAndTheButtonFollowTheWish() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        tiles.link(TileAgentStatus.WORKING)
        tiles.hold("one", wish = TileWishView.Working("a cup"))
        val state = factory(tiles)
        assertEquals(FactoryLine.Working, stage(state).line)
        assertEquals(FactoryButton.STOP, stage(state).button)

        state.stop()
        runCurrent()
        assertEquals(1, tiles.stops)

        tiles.hold("one", wish = TileWishView.Failed("a cup"))
        assertEquals(FactoryLine.Failed, stage(state).line)
        assertEquals(FactoryButton.PLACE, stage(state).button)
        state.retry()
        runCurrent()
        assertEquals(listOf("a cup"), tiles.asked)

        tiles.link(TileAgentStatus.AWAY)
        tiles.hold("one", wish = TileWishView.Waiting("a cup", NOW))
        assertEquals(FactoryLine.Away, stage(state).line)
        tiles.hold("one")
        assertIs<FactoryLine.Note>(stage(state).line)
    }

    @Test
    fun anAgentStillAtItsVersionShowsAsAtWorkAndLeavesThePageOpen() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.WORKING)
        tiles.hold("one", wish = TileWishView.Working("a cup"))
        val state = factory(tiles)
        assertTrue(stage(state).atWork)
        assertTrue(stage(state).working)

        tiles.hold("one", "two", wish = TileWishView.Improving("a cup"))
        assertIs<FactoryLine.Improving>(stage(state).line)
        assertTrue(stage(state).atWork)
        assertFalse(stage(state).working)
        assertEquals(FactoryButton.PLACE, stage(state).button)

        tiles.hold("one", "two")
        assertFalse(stage(state).atWork)
    }

    @Test
    fun aWishAnUnseenAgentDoesNotTakeInFifteenSecondsSaysItIsAway() = runTestOnMain {
        val tiles = Tiles(tileAgentHost = null)
        tiles.link(here = null)
        tiles.hold("one", wish = TileWishView.Waiting("a cup", NOW))
        val state = factory(tiles)
        advanceTimeBy(14_000)
        assertEquals(FactoryLine.Waiting, stage(state).line)

        advanceTimeBy(1_001)
        assertEquals(FactoryLine.Away, stage(state).line)
    }

    @Test
    fun theFirstRequestIsOnThePageFromTheTapToTheFirstVersion() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        val state = factory(tiles)
        state.text = " a cup "
        state.ask()
        runCurrent()
        assertEquals(FirstWish("a cup", FactoryLine.Waiting), firstWish(state))
        assertEquals("", state.text)

        tiles.hold(wish = TileWishView.Working("a cup"))
        assertEquals(FirstWish("a cup", FactoryLine.Working), firstWish(state))

        tiles.hold("one")
        assertEquals(1, stage(state).shown)
    }

    private fun computer(vararg found: TileAgentProgram) = Host().also { it.found = found.toList() }

    @Test
    fun theStageOffersToStopOnlyAnAgentThatDraws() = runTestOnMain {
        val host = computer(OPENCODE)
        val tiles = Tiles(host)
        tiles.hold("one", wish = TileWishView.Waiting("smaller fish", NOW))
        val state = factory(tiles)
        assertEquals(FactoryLine.Unclaimed, stage(state).line)
        assertEquals(FactoryButton.TAKE_BACK, stage(state).button)

        state.drawWith(OPENCODE)
        assertEquals(FactoryButton.STOP, stage(state).button)
    }

    private fun TestScope.drawers(state: FactoryState): Drawers {
        runCurrent()
        return assertNotNull(state.page.value.drawers)
    }

    @Test
    fun noAgentStartsUntilATapNamesIt() = runTestOnMain {
        val host = computer(OPENCODE, CLAUDE)
        val tiles = Tiles(host)
        val state = factory(tiles)
        state.text = "a cup"
        state.ask()
        assertTrue(drawers(state).choosing)
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        advanceTimeBy(60_000)
        assertEquals(FirstWish("a cup", FactoryLine.Unclaimed), firstWish(state))
        assertEquals(emptyList(), host.started)

        state.drawWith(OPENCODE)
        assertFalse(drawers(state).choosing)
        assertEquals(listOf(TILE to "opencode"), host.started)
        assertEquals(FirstWish("a cup", FactoryLine.Drawing("OpenCode")), firstWish(state))
        assertEquals("opencode", drawers(state).picked?.id)
    }

    @Test
    fun sendingWithAnAgentPickedBeforeOnlyKeepsTheRequest() = runTestOnMain {
        val host = computer(OPENCODE.copy(picked = true))
        val tiles = Tiles(host)
        val state = factory(tiles)
        state.text = "a cup"
        state.ask()
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        assertEquals(FirstWish("a cup", FactoryLine.Unclaimed), firstWish(state))
        assertFalse(drawers(state).choosing)
        assertEquals(emptyList(), host.started)
    }

    @Test
    fun oneTapSendsTheRequestAndStartsThePickedAgentOnce() = runTestOnMain {
        val host = computer(OPENCODE.copy(picked = true)).also { it.ready = CompletableDeferred() }
        val tiles = Tiles(host)
        val state = factory(tiles)
        state.text = "a cup"
        state.drawWith(OPENCODE)
        assertNull(state.drawWith(OPENCODE))
        assertEquals(FirstWish("a cup", FactoryLine.Drawing("OpenCode")), firstWish(state))
        assertEquals(emptyList(), host.started)

        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        host.ready.complete(Unit)
        runCurrent()
        assertEquals(listOf("a cup"), tiles.asked)
        assertEquals(listOf(TILE to "opencode"), host.started)
    }

    @Test
    fun anAgentStoppedWhileItStartsDoesNotDraw() = runTestOnMain {
        val host = computer(OPENCODE).also { it.ready = CompletableDeferred() }
        val tiles = Tiles(host)
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        val state = factory(tiles)
        state.drawWith(OPENCODE)
        runCurrent()
        state.halt()
        host.ready.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), host.started)
        assertEquals(1, host.stops)
        assertEquals(FirstWish("a cup", FactoryLine.Unclaimed), firstWish(state))
        assertEquals(0, tiles.stops)
    }

    @Test
    fun aStoredDrawingSaysThatItIsLookedOverOnlyWhileItIs() = runTestOnMain {
        val host = computer(OPENCODE)
        val tiles = Tiles(host)
        tiles.hold("one", wish = TileWishView.Improving("a cup"))
        val drawing = TileRun.Drawing(TILE, "OpenCode", NOW)
        host.run.value = drawing.copy(looking = true)
        val state = factory(tiles)
        assertTrue(assertIs<FactoryLine.Improving>(stage(state).line).looking)

        host.run.value = drawing
        assertFalse(assertIs<FactoryLine.Improving>(stage(state).line).looking)
    }

    @Test
    fun anAgentWithNoCallForAMinuteOffersWhatItSaid() = runTestOnMain {
        val host = computer(OPENCODE)
        val tiles = Tiles(host)
        tiles.hold(wish = TileWishView.Working("a cup"))
        host.run.value = TileRun.Drawing(TILE, "OpenCode", NOW)
        val state = factory(tiles)
        advanceTimeBy(59_000)
        assertEquals(FactoryLine.Drawing("OpenCode"), firstWish(state)?.line)
        advanceTimeBy(1_001)
        assertEquals(FactoryLine.Drawing("OpenCode", silent = true), firstWish(state)?.line)

        state.openSaid()
        assertEquals("Not logged in", drawers(state).said)
        state.closeSaid()
        assertNull(drawers(state).said)
    }

    @Test
    fun aRunThatGaveUpKeepsTheRequestAndSaysWhoseItWas() = runTestOnMain {
        val host = computer(OPENCODE.copy(picked = true))
        val tiles = Tiles(host)
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        host.run.value = TileRun.Failed(TILE, "OpenCode", outOfTime = true)
        val state = factory(tiles)
        assertEquals(FirstWish("a cup", FactoryLine.GaveUp("OpenCode", outOfTime = true)), firstWish(state))

        host.run.value = TileRun.Failed(TILE, "OpenCode", outOfTime = false, signedOut = true)
        assertEquals(FactoryLine.GaveUp("OpenCode", outOfTime = false, signedOut = true), firstWish(state)?.line)

        host.run.value = TileRun.Failed("other", "OpenCode", outOfTime = true)
        assertEquals(FactoryLine.Unclaimed, firstWish(state)?.line)
        host.run.value = TileRun.Drawing("other", "OpenCode", NOW)
        assertEquals(FactoryLine.Busy("OpenCode", ""), firstWish(state)?.line)
    }

    @Test
    fun drawingByAChatReturnsTheRequestToTheField() = runTestOnMain {
        val tiles = Tiles(computer(OPENCODE))
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        val state = factory(tiles)
        state.openChoice()
        state.drawByChat()
        runCurrent()
        assertIs<FactoryPage.Chat>(state.page.value)
        assertEquals("a cup", state.text)
        assertEquals(1, tiles.stops)
    }

    @Test
    fun aTakenPortIsShownWhenAnAgentCannotStart() = runTestOnMain {
        val host = computer(OPENCODE)
        host.state.value = TileAgentState.PortTaken(3845)
        val tiles = Tiles(host)
        tiles.hold(wish = TileWishView.Waiting("a cup", NOW))
        val state = factory(tiles)
        state.drawWith(OPENCODE)
        runCurrent()
        assertEquals(TileAgentState.PortTaken(3845), assertIs<FactoryPage.Connecting>(state.page.value).host)
    }

    @Test
    fun aListeningAgentOfTheUserTakesTheRequestWithNoChoice() = runTestOnMain {
        val tiles = Tiles(computer(OPENCODE))
        tiles.link(TileAgentStatus.LISTENING)
        val state = factory(tiles)
        assertNull(state.page.value.drawers)
        state.text = "a cup"
        state.ask()
        assertEquals(FirstWish("a cup", FactoryLine.Waiting), firstWish(state))
    }

    @Test
    fun aFirstRequestTakenBackReturnsToTheField() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        val state = factory(tiles)
        state.text = "a cup"
        state.ask()
        runCurrent()
        state.stop()
        runCurrent()
        assertNull(firstWish(state))
        assertEquals("a cup", state.text)
    }

    @Test
    fun askingForAThirteenthTileDoesNotCrashTheFactory() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.wishRefusal = ClientError.Limit("tile_wishes_full", null)
        val state = factory(tiles)
        state.text = "a cup"
        val asked = state.ask()
        runCurrent()
        assertNull(firstWish(state))
        assertEquals("a cup", state.text)
        assertFailsWith<ClientError.Limit> { asked?.await() }
    }

    @Test
    fun aRefusedChangeStaysInTheField() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("one")
        tiles.wishRefusal = ClientError.Limit("tile_wishes_full", null)
        val state = factory(tiles)
        state.text = "a cup"
        val asked = state.ask()
        runCurrent()
        assertEquals("a cup", state.text)
        assertFailsWith<ClientError.Limit> { asked?.await() }
    }

    @Test
    fun aRequestTakenBackWhileItIsStillSentStaysInTheFieldOnce() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.gate = CompletableDeferred()
        val state = factory(tiles, tile = "a")
        state.text = "a river"
        state.ask()
        runCurrent()
        state.stop()
        tiles.gate?.complete(Unit)
        tiles.show(asked("a", "a river"))
        runCurrent()
        tiles.show()
        runCurrent()

        assertEquals("a river", state.text)
        assertEquals("a river", state.draft().text)
        assertFalse(state.draft().onTheWay)
    }

    @Test
    fun aNewTileDoesNotReopenARequestWhoseRemovalIsOnItsWay() = runTestOnMain {
        val tiles = Tiles()
        val opened = HomeOpened()
        leftAfterQueueing(tiles, opened).close()

        tiles.show()

        assertNull(opened.factoryTile(FactoryVisit(null, SIZE), tiles.view.value, emptyList(), leaving = setOf("a")))
        assertEquals("a", opened.newTile(tiles), "a removal the account refused leaves the words")
    }

    @Test
    fun aSecondTapClosesTheOpenTool() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one")
        val state = factory(tiles)
        assertNull(stage(state).tool)

        state.open(FactoryTool.SIZE)
        assertEquals(FactoryTool.SIZE, stage(state).tool)
        state.open(FactoryTool.SIZE)
        assertNull(stage(state).tool)
    }

    @Test
    fun turnedKnobsOutliveANewVersionAndToolsFollowTheProgram() = runTestOnMain {
        val tiles = Tiles()
        tiles.link(TileAgentStatus.LISTENING)
        tiles.hold("one")
        tiles.drawn.value = TilePreview(knobs = listOf(TileKnob.Switch("laces", "Laces", false)))
        val state = factory(tiles)
        assertEquals(listOf(FactoryTool.DETAILS, FactoryTool.SIZE), stage(state).tools)

        state.turn("laces", KnobValue.Flag(true))
        tiles.hold("one", "two")
        assertEquals(listOf(TileKnob.Switch("laces", "Laces", true)), stage(state).knobs)

        tiles.drawn.value = TilePreview(toned = true, states = listOf("Goal"))
        assertEquals(listOf(FactoryTool.TONE, FactoryTool.SIZE, FactoryTool.STATES), stage(state).tools)
    }

    @Test
    fun aShellLineIsAskedAboutBeforeTheTileIsPlaced() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one")
        tiles.drawn.value = TilePreview(unapproved = listOf(LINE))
        val state = factory(tiles)
        val placed = mutableListOf<Pair<Int?, List<String>>>()
        fun place() = state.place { tile, lines -> placed += tile.look.version to lines }

        place()
        assertEquals(LINE, stage(state).approving)
        state.dismissApproval()
        assertEquals(null, stage(state).approving)
        assertEquals(emptyList(), placed)

        place()
        stage(state)
        place()
        assertEquals(listOf<Pair<Int?, List<String>>>(1 to listOf(LINE)), placed)
    }

    @Test
    fun twoShellLinesAreReadOneByOneAndACancelForgetsBoth() = runTestOnMain {
        val tiles = Tiles()
        tiles.hold("one")
        tiles.drawn.value = TilePreview(unapproved = listOf(LINE, "sensors"))
        val state = factory(tiles)
        val placed = mutableListOf<List<String>>()
        fun shownAfterPlace(): String? {
            state.place { _, lines -> placed += lines }
            return stage(state).approving
        }

        assertEquals(LINE, shownAfterPlace())
        assertEquals("sensors", shownAfterPlace())
        state.dismissApproval()

        assertEquals(LINE, shownAfterPlace())
        assertEquals("sensors", shownAfterPlace())
        assertEquals(emptyList(), placed)
        assertEquals(null, shownAfterPlace())
        assertEquals(listOf(listOf(LINE, "sensors")), placed)
    }
}
