package app.fresence.client.tiles

import app.fresence.client.testEnv
import app.fresence.model.AccountContent
import app.fresence.model.StoredTile
import fresence.content.v1.SavedCard
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaInstant

private const val COUNTER = "tile({ state: { cups: 0 }, on: { cup: { run: s => ({ cups: s.cups + 1 }) } }, render: () => [] });"

private class Cups(private val scope: TestScope) {
    val env = scope.testEnv()
    val account = MutableStateFlow<AccountContent?>(AccountContent(tiles = mapOf("coffee" to TileProgram(code = COUNTER))))
    val atHand = MutableStateFlow(true)
    val saved = mutableListOf<Pair<Duration, Double>>()
    val memory = TileMemory(env, account, atHand, env.clock::now, ::save, StandardTestDispatcher(scope.testScheduler))

    init {
        scope.backgroundScope.launch { memory.run() }
    }

    private fun save(tile: String, state: TileState) {
        saved += env.clock.monotonic() to state.cups()
        account.update { it?.copy(tile_states = it.tile_states + (tile to state)) }
    }

    suspend fun tap(): TileTurn {
        scope.advanceTimeBy(100.milliseconds)
        return assertIs<TileResult.Ok<TileTurn>>(memory.act("coffee", "cup")).value
    }

    suspend fun held(): Double? = memory.states.first()["coffee"]?.cups()
}

private fun TileState.cups() = keys?.get("cups") as Double

class TileMemoryTest {
    @Test
    fun theEngineStartsAheadOnlyInAnOpenAppWithATileOfOnesOwn() = runTest {
        val cups = Cups(this)
        val withTile = cups.account.value
        cups.account.value = AccountContent()
        cups.atHand.value = false
        val warming = launch { cups.memory.warm() }
        runCurrent()
        assertTrue(warming.isActive, "no tile")
        cups.account.value = withTile
        runCurrent()
        assertTrue(warming.isActive, "the app is not open")
        cups.atHand.value = true
        runCurrent()
        assertTrue(warming.isCompleted)
    }

    @Test
    fun aTapJustBeforeTheCardIsChangedForAnotherIsSavedForTheSetThatHoldsTheTile() = runTest {
        val cups = Cups(this)
        cups.tap()
        cups.account.value = AccountContent(saved_cards = mapOf("c1" to SavedCard(tiles = mapOf("coffee" to TileProgram(code = COUNTER)))))
        cups.memory.flush()

        assertEquals(1, cups.saved.size)
    }

    @Test
    fun aTapOnATileOfTheNewApiIsCountedAndSaved() = runTest {
        val cups = Cups(this)
        val coffee = assertIs<StoredTile.New>(TileProgram(code = COUNTER).packed()).tile
        cups.account.value = AccountContent(custom_tiles = mapOf("coffee" to coffee))

        cups.tap()
        cups.tap()
        cups.memory.flush()

        assertEquals(2.0, cups.held())
        assertEquals(2.0, cups.account.value!!.tile_states["coffee"]?.cups())
    }

    @Test
    fun aSeriesOfTapsIsOneWriteOnceItPauses() = runTest {
        val cups = Cups(this)
        repeat(5) { cups.tap() }
        assertEquals(5.0 to 0, cups.held() to cups.saved.size)
        advanceTimeBy(3.seconds)

        assertEquals(listOf(2.5.seconds to 5.0), cups.saved)
    }

    @Test
    fun tapsFasterThanTheProgramAreAllCounted() = runTest {
        val cups = Cups(this)
        List(8) { launch { cups.memory.act("coffee", "cup") } }.joinAll()

        assertEquals(8.0, cups.held())
    }

    @Test
    fun theNextSeriesWaitsAMinuteUnlessTheUserLeaves() = runTest {
        val cups = Cups(this)
        cups.tap()
        advanceTimeBy(5.seconds)
        cups.tap()
        advanceTimeBy(30.seconds)
        assertEquals(1, cups.saved.size)
        cups.atHand.value = false
        advanceTimeBy(1.seconds)
        assertEquals(2, cups.saved.size)

        cups.atHand.value = true
        cups.tap()
        advanceTimeBy(58.seconds)
        assertEquals(2, cups.saved.size)
        advanceTimeBy(3.seconds)
        assertEquals(listOf(1.0, 2.0, 3.0), cups.saved.map { it.second })
    }

    @Test
    fun aTapRightBeforeLeavingIsSavedAtOnceAndNotAfterTheSeriesSettles() = runTest {
        val cups = Cups(this)
        cups.tap()
        advanceTimeBy(300.milliseconds)
        cups.atHand.value = false
        advanceTimeBy(100.milliseconds)

        assertEquals(listOf(1.0), cups.saved.map { it.second })
    }

    @Test
    fun aSeriesTappedWhileAwayIsStillOneWrite() = runTest {
        val cups = Cups(this)
        cups.atHand.value = false
        repeat(5) { cups.tap() }
        advanceTimeBy(3.seconds)

        assertEquals(listOf(5.0), cups.saved.map { it.second })
    }

    @Test
    fun theNewerOfTwoDevicesWins() = runTest {
        val cups = Cups(this)
        cups.tap()
        fun other(count: Double, after: Duration) = cups.account.update {
            it?.copy(tile_states = mapOf("coffee" to TileState(mapOf("cups" to count), (cups.env.clock.now() + after).toJavaInstant())))
        }
        other(7.0, after = (-1).minutes)
        assertEquals(1.0, cups.held())
        other(8.0, after = 1.seconds)
        assertEquals(8.0, cups.held())
        advanceTimeBy(1.minutes)

        assertEquals(emptyList(), cups.saved, "the older tap does not overwrite it")
    }

    @Test
    fun undoGivesBackWhatTheTileShowed() = runTest {
        val cups = Cups(this)
        cups.tap()
        val second = cups.tap()
        cups.memory.undo("coffee", second)

        assertEquals(1.0, cups.held())
    }

    @Test
    fun leavingFlushesWhatWaits() = runTest {
        val cups = Cups(this)
        cups.tap()
        cups.memory.flush()

        assertEquals(listOf(1.0), cups.saved.map { it.second })
    }

    @Test
    fun aDeletedTileKeepsNoEngine() = runTest {
        val cups = Cups(this)
        cups.tap()
        val engine = checkNotNull(cups.memory.holding)
        cups.account.value = AccountContent()
        runCurrent()

        assertEquals(null to false, cups.memory.holding to engine.loaded)
    }

    @Test
    fun aTileWithNewCodeKeepsNoEngineOfTheOldAndActsOnAWorkingOne() = runTest {
        val cups = Cups(this)
        cups.tap()
        val old = checkNotNull(cups.memory.holding)
        cups.account.update { it?.copy(tiles = mapOf("coffee" to TileProgram(code = "$COUNTER "))) }
        runCurrent()
        assertEquals(null to false, cups.memory.holding to old.loaded)

        cups.tap()

        assertEquals(2.0, cups.held())
    }

    @Test
    fun aTileThatIsGoneRemembersNothing() = runTest {
        val cups = Cups(this)
        cups.tap()
        cups.account.value = AccountContent()
        advanceTimeBy(5.seconds)

        assertEquals(null to 0, cups.held() to cups.saved.size)
        assertEquals(null, cups.memory.act("coffee", "cup"))
    }
}
