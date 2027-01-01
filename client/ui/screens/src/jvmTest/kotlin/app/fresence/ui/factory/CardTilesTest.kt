package app.fresence.ui.factory

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.ClientError
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.tiles.NoTileJournal
import app.fresence.uikit.attempt
import fresence.content.v1.ElementRef
import fresence.content.v1.Scene
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private class Account : CustomTiles by SampleAgent(DemoClock()).customTiles {
    val written = mutableListOf<TileLook>()
    var refusal: ClientError? = null
    var slowly: suspend () -> Unit = {}

    val removed = mutableListOf<String>()
    val stopped = mutableListOf<String>()

    override suspend fun stopAsking(tile: String) {
        refusal?.let { throw it }
        stopped += tile
    }

    override suspend fun removeCustomTile(tile: String) {
        slowly()
        refusal?.let { throw it }
        removed += tile
    }

    override suspend fun tuneTile(look: TileLook) {
        refusal?.let { throw it }
        written += look
    }

    override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
        slowly()
        refusal?.let { throw it }
        return ElementRef(element = look.tile)
    }
}

private fun look(tile: String, vararg knobs: Pair<String, Double>) = TileLook(
    tile,
    version = null,
    size = TileSize(2, 2),
    state = null,
    setup = TileSetup(knobs.associate { (knob, value) -> knob to KnobValue.Amount(value) }),
)

@OptIn(ExperimentalCoroutinesApi::class)
class CardTilesTest {
    private val account = Account()
    private val logged = mutableListOf<String>()

    private val refusedTunes = mutableListOf<Throwable>()

    private val dropped = mutableListOf<String>()

    private val taken = mutableListOf<String>()

    private var open = "main"

    private fun TestScope.card() = CardTiles(account, CustomCards.None, NoTileJournal, DemoClock(), {
        open
    }, backgroundScope, { refusedTunes += it }, dropped::add, taken::add) { event, _, _ ->
        logged += event
    }

    @Test
    fun aWrittenTileIsReportedSoTheCardsTakeItAgain() = runTest {
        card().write(MadeTile("", look("cup"), emptyMap()))

        assertEquals(listOf("cup"), taken)
    }

    @Test
    fun aRemovedTileLeavesTheAccountAndTheCardAndIsNotWrittenBack() = runTest {
        val card = card()
        card.tune(look("cup", "fill" to 3.0))
        card.remove("cup")
        assertEquals("cup", card.removed)
        assertEquals(emptyList(), card.ahead)

        advanceTimeBy(5.seconds)

        assertEquals(listOf("cup"), account.removed)
        assertEquals(emptyList(), account.written)
        card.left("cup")
        assertNull(card.removed)
    }

    @Test
    fun aDragOfASliderIsOneWriteOfItsLastValue() = runTest {
        val card = card()
        repeat(20) { step ->
            card.tune(look("cup", "fill" to step.toDouble()))
            assertEquals(look("cup", "fill" to step.toDouble()), card.ahead.single().look)
            advanceTimeBy(30.milliseconds)
        }
        assertEquals(emptyList(), account.written)

        advanceTimeBy(5.seconds)

        assertEquals(listOf(look("cup", "fill" to 19.0)), account.written)
        val ahead = card.ahead.single()
        assertTrue(ahead.written)
        card.caughtUp(ahead)
        assertEquals(emptyList(), card.ahead)
    }

    @Test
    fun whatIsPendingIsWrittenWhenAnotherTileIsTunedOrThePanelCloses() = runTest {
        val card = card()
        card.tune(look("cup", "fill" to 1.0))
        card.tune(look("water", "fill" to 2.0))
        runCurrent()
        assertEquals(listOf(look("cup", "fill" to 1.0)), account.written)

        card.flush()
        card.flush()
        runCurrent()

        assertEquals(listOf(look("cup", "fill" to 1.0), look("water", "fill" to 2.0)), account.written)
    }

    @Test
    fun twoTilesDroppedWhileBothWritesWaitAreBothDrawnAfterBothAreWritten() = runTest {
        val card = card()
        val held = CompletableDeferred<Unit>()
        account.slowly = { held.await() }
        val scenes = listOf("cup", "water").associateWith { mapOf(TileSize(2, 2) to Scene(plate = it)) }
        scenes.forEach { (tile, scene) -> launch { card.write(MadeTile("", look(tile), scene)) } }
        runCurrent()
        assertEquals(emptyList(), card.ahead)

        held.complete(Unit)
        runCurrent()

        assertEquals(scenes, card.ahead.associate { it.look.tile to it.drawn })
        card.caughtUp(card.ahead.first())
        assertEquals(listOf("water"), card.ahead.map { it.look.tile })
    }

    @Test
    fun aTilePlacedAcrossACardSwitchLandsOnItsCardOnly() = runTest {
        val card = card()
        val held = CompletableDeferred<Unit>()
        account.slowly = { held.await() }
        launch { card.place(MadeTile("", look("cup"), emptyMap()), approvedLines = emptyList()) }
        runCurrent()
        open = "room"
        held.complete(Unit)
        runCurrent()
        assertNull(card.arrival)

        card.place(MadeTile("", look("water"), emptyMap()), approvedLines = emptyList())
        val here = assertNotNull(card.arrival)
        assertEquals("water", here.ref.element)
        card.arrived(here)
        assertNull(card.arrival)

        open = "main"
        assertEquals("cup", card.arrival?.ref?.element)
    }

    @Test
    fun aRefusedPlaceReachesTheCallerAndPutsNothingOnTheCard() = runTest {
        val card = card()
        val full = ClientError.Limit("tiles_full", retryAfter = null)
        account.refusal = full

        val placed = attempt { card.place(MadeTile("", look("cup"), emptyMap()), approvedLines = emptyList()) }

        assertEquals(full, placed.exceptionOrNull())
        assertNull(card.arrival)
        assertEquals(listOf("tile_place_failed"), logged)
    }

    @Test
    fun aRefusedRemoveReachesTheCaller() = runTest {
        val card = card()
        val refusal = ClientError.Failed("denied")
        account.refusal = refusal

        val removed = attempt { card.remove("cup") }

        assertEquals(refusal, removed.exceptionOrNull())
        assertEquals(listOf("tile_remove_failed"), logged)
    }

    @Test
    fun theCardKeepsATileUntilTheAccountLetsItGo() = runTest {
        val card = card()
        val held = CompletableDeferred<Unit>()
        account.slowly = { held.await() }
        card.tune(look("cup", "fill" to 3.0))

        launch { card.remove("cup") }
        runCurrent()

        assertNull(card.removed)
        assertEquals(emptyList(), dropped)
        assertEquals(listOf("cup"), card.ahead.map { it.look.tile })

        held.complete(Unit)
        runCurrent()
        assertEquals("cup", card.removed)
        assertEquals(listOf("cup"), dropped)
        assertEquals(emptyList(), card.ahead)
    }

    @Test
    fun aRefusedTuneIsHandedOverAndNoLongerDrawn() = runTest {
        val card = card()
        val refusal = ClientError.Limit("tiles_full", retryAfter = null)
        account.refusal = refusal
        card.tune(look("cup", "fill" to 3.0))
        card.flush()
        runCurrent()

        assertEquals(listOf<Throwable>(refusal), refusedTunes)
        assertEquals(emptyList(), card.ahead)
    }

    @Test
    fun aCardRequestTakenBackFromTheGalleryStopsWithNoQuestion() = runTest {
        val card = card()

        card.takeBack("c1")
        runCurrent()

        assertEquals(listOf("c1"), account.stopped)
        assertNull(card.removal)
        assertEquals(emptyList(), account.removed)
    }

    @Test
    fun aRefusedTakeBackOfACardIsLogged() = runTest {
        account.refusal = ClientError.Failed("denied")

        card().takeBack("c1")
        runCurrent()

        assertEquals(listOf("card_take_back_failed"), logged)
    }

    @Test
    fun onlyWhatTheAccountLetGoIsReportedAsRemovedByTheUser() = runTest {
        val card = card()
        account.refusal = ClientError.Failed("denied")
        card.takeBack("kept")
        assertFailsWith<ClientError.Failed> { card.remove("kept tile") }
        runCurrent()
        assertEquals(emptySet(), card.letGo.value)
        assertEquals(emptySet(), card.leaving.value)

        account.refusal = null
        card.takeBack("c1")
        card.remove("cup")
        runCurrent()

        assertEquals(setOf("c1", "cup"), card.letGo.value)

        card.forgotten(setOf("c1"))
        assertEquals(setOf("cup"), card.letGo.value)
    }

    @Test
    fun aTileIsLeavingOnlyUntilTheAccountAnswers() = runTest {
        val card = card()
        val answer = CompletableDeferred<Unit>()
        account.slowly = { answer.await() }
        val removing = async { card.remove("cup") }
        runCurrent()
        assertEquals(setOf("cup"), card.leaving.value)

        answer.complete(Unit)
        removing.await()

        assertEquals(emptySet(), card.leaving.value)
        assertEquals(setOf("cup"), card.letGo.value)
    }
}
