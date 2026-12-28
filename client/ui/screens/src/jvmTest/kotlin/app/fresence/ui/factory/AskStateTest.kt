package app.fresence.ui.factory

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileVersion
import app.fresence.model.scene.TileWishView
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.Layout
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private fun at(second: Long) = Instant.fromEpochSeconds(second)

private val waiting = TileWishView.Waiting("a clock", at(50))

private fun card(id: String, made: Long, wish: TileWishView? = null, laidOut: Boolean = true) =
    CustomCard(id, id, if (laidOut) Layout() else null, CardMakeup.MIX, at(made), wish)

private fun tile(id: String, made: Long?, wish: TileWishView? = null, open: Boolean = false) =
    CustomTile(id, id, null, listOfNotNull(made?.let { TileVersion(1, "", at(it)) }), wish, null, open)

private class Case(
    val name: String,
    val middle: String,
    val tiles: List<CustomTile> = emptyList(),
    val cards: List<CustomCard> = emptyList(),
    val run: TileRun? = null,
    val answered: Set<String> = emptySet(),
)

private fun AskMiddle.told() = when (this) {
    AskMiddle.Own -> "own"
    is AskMiddle.InWork -> "work ${request.id}" + if (request.drawing != null) " drawing" else ""
    is AskMiddle.Finished -> "done ${result.id}"
    is AskMiddle.Opened -> "opened ${result.id}"
}

private class Refusing(private val of: CustomTiles) : CustomTiles by of {
    var refusal: ClientError? = null
    val asked = mutableListOf<String>()

    override suspend fun ask(request: String, text: String, over: Layout?, keepAs: String, makeup: CardMakeup) {
        refusal?.let { throw it }
        asked += text
    }
}

class AskStateTest : MainClockTest() {
    @Test
    fun middleOfTheEditor() {
        val drawing = TileRun.Drawing("t", "agent", at(60))
        listOf(
            Case("nothing asked", "own"),
            Case("waits", "work t", tiles = listOf(tile("t", null, waiting, open = true))),
            Case("cut run waits", "work c", cards = listOf(card("c", 50, waiting, laidOut = false))),
            Case("in work", "work t drawing", tiles = listOf(tile("t", null, TileWishView.Working("x"))), run = drawing),
            Case("run beats a result", "work t drawing", listOf(tile("t", null, waiting)), listOf(card("c", 90)), drawing),
            Case("finished tile", "done t", tiles = listOf(tile("t", 70))),
            Case("correction of a finished tile waits", "work t", tiles = listOf(tile("t", 70, waiting))),
            Case("correction of a finished tile is drawn", "work t drawing", listOf(tile("t", 70, TileWishView.Working("x"))), run = drawing),
            Case("correction of a finished tile has failed", "work t", tiles = listOf(tile("t", 70, TileWishView.Failed("x")))),
            Case("finished while closed", "done c", cards = listOf(card("c", 70))),
            Case("result beats a stale request", "done c", listOf(tile("t", null, waiting)), listOf(card("c", 70))),
            Case("two results", "done b", listOf(tile("a", 70)), listOf(card("b", 80))),
            Case("answered", "done a", listOf(tile("a", 70)), listOf(card("b", 80)), answered = setOf("b@80000")),
            Case("changed again after an answer", "done b", cards = listOf(card("b", 90)), answered = setOf("b@80000")),
            Case("result removed", "own", answered = setOf("b@80000")),
            Case("older than this device looks", "own", cards = listOf(card("c", 5))),
        ).forEach { case ->
            val middle = askMiddle(case.tiles, case.cards, case.run, case.answered, at(10))
            assertEquals(case.middle, middle.told(), case.name)
        }
    }

    @Test
    fun aRequestChangesTheTileChosenOnTheCardUnlessAMadeCardIsOnShow() {
        val chosen = tile("mine", 70)
        val madeCard = AskMiddle.Finished(AskResult.Card(card("c", 80), at(80)))
        val madeTile = AskMiddle.Finished(AskResult.Tile(tile("t", 80)))
        assertEquals(null, askSubject(AskMiddle.Own, null)?.id)
        assertEquals("mine", askSubject(AskMiddle.Own, chosen)?.id)
        assertEquals("c", askSubject(madeCard, chosen)?.id)
        assertEquals("mine", askSubject(madeTile, chosen)?.id)
        assertEquals(null, askSubject(madeTile, null)?.id)
        assertEquals(null, askSubject(AskMiddle.Own, tile("undrawn", null))?.id)
        val ofAUsedCard = tile("used", null).copy(setup = TileSetup())
        assertEquals("used", askSubject(AskMiddle.Own, ofAUsedCard)?.id)
    }

    @Test
    fun typedTextAndAnswersOutliveARestart() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        fun open() = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
        val first = open()
        first.type("", "a clock")
        first.type("0a", "for the room")
        first.answer(AskResult.Card(card("gone", 1), at(1)))
        first.answer(AskResult.Card(card("also", 2), at(2)))
        runCurrent()

        val second = open()
        runCurrent()
        assertEquals("a clock", second.draft(""))
        assertEquals("for the room", second.draft("0a"))
        assertEquals(listOf("also@2000"), agent.model.value.config.answered_asks)
    }

    @Test
    fun sendingClearsAndARefusedSendGivesTheTextBack() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val tiles = Refusing(agent.customTiles)
        val state = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
        state.type("", "a clock")
        runCurrent()

        tiles.refusal = ClientError.Offline
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals("a clock", state.draft(""))
        assertEquals("a clock", agent.model.value.config.ask_drafts[""])

        tiles.refusal = null
        state.send("", null, "Mine", CardMakeup.MIX)
        state.send("", null, "Mine", CardMakeup.MIX)
        runCurrent()
        assertEquals("", state.draft(""))
        assertEquals(null, agent.model.value.config.ask_drafts[""])
        assertEquals(listOf("a clock"), tiles.asked)
    }
}
