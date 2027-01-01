package app.fresence.widget

import app.fresence.client.RecordingLogger
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileTouched
import app.fresence.model.scene.TileUndo
import app.fresence.model.tiles.TileAsk
import app.fresence.model.tiles.TileAskType
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private class Undo(override val tile: String) : TileUndo

private val unused = Proxy.newProxyInstance(CustomTiles::class.java.classLoader, arrayOf(CustomTiles::class.java)) { _, method, _ ->
    error("a tap on a widget does not call CustomTiles.${method.name}")
} as CustomTiles

private class Tiles(private val onAct: () -> Unit) : CustomTiles by unused {
    override val view = MutableStateFlow(CustomTilesView(listOf(CustomTile(WATER, WATER, TileSetup(), emptyList(), wish = null, trouble = null))))
    override val canvases = MutableStateFlow(emptyMap<CanvasSlot, TileArt>())
    val acts = mutableListOf<Pair<String, KnobValue?>>()
    val touches = mutableListOf<FriendTile>()
    var throws = false
    var asked: TileAsk? = null

    override suspend fun tileAsk(tile: String, act: String): TileAsk? = asked

    override suspend fun actOnTile(tile: String, act: String, value: KnobValue?, room: RoomId?): TileActed {
        if (throws) error("no program")
        acts += act to value
        onAct()
        return TileActed.Taken(Undo(tile))
    }

    override suspend fun touchTile(of: FriendTile, act: String, value: KnobValue?): TileTouched {
        touches += of
        return TileTouched.Taken(Undo(of.tile))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeTileActsTest {
    private val add = Tap(act = "add", number = 1.0)
    private val wave = Tap(act = "wave", friends = true)
    private val drawn = model.withOwnTile(waterScene(add)).withFriendTile(waterScene(add, wave))
    private val source = MutableStateFlow(drawn)
    private val log = RecordingLogger()
    private val tiles = Tiles { source.value = model.withOwnTile(waterScene(add, plate = "tertiary")) }
    private val opened = mutableListOf<Pair<String, Tap>>()
    private val acts = HomeTileActs(source, tiles, log, FixedClock) { tile, tap -> opened += tile to tap }

    @Test
    fun aTapOnAnActThatAsksOpensTheAppAndRunsNothing() = runTest {
        tiles.asked = TileAsk(TileAskType.TEXT, "Phrase")

        assertFalse(acts.act(OwnWater, add))

        assertEquals(listOf(WATER to add), opened)
        assertEquals(emptyList(), tiles.acts)
        assertEquals(emptyList(), log.events)
    }

    @Test
    fun aTapOnAnOwnTileRunsTheActWithItsValueAndReportsTheNewDrawing() = runTest {
        assertTrue(acts.act(OwnWater, add))
        assertEquals(listOf<Pair<String, KnobValue?>>("add" to KnobValue.Amount(1.0)), tiles.acts)
    }

    @Test
    fun anActTheTileNoLongerOffersIsNotRun() = runTest {
        assertFalse(acts.act(OwnWater, Tap(act = "remove")))
        assertEquals(emptyList(), tiles.acts)
        assertEquals(listOf("warn:tile_act_refused"), log.events)
    }

    @Test
    fun aLookTakesNoTaps() = runTest {
        source.value = model.withOwnLook(waterScene(add))

        assertFalse(acts.act(OwnWater, add))
        assertEquals(emptyList(), tiles.acts)
    }

    @Test
    fun aFriendsTileTakesOnlyTheActsMeantForFriends() = runTest {
        acts.act(TheosWater, add)
        assertEquals(emptyList(), tiles.touches)

        acts.act(TheosWater, wave)
        assertEquals(listOf(FriendTile(Cast.friends, Cast.theo, WATER)), tiles.touches)
    }

    @Test
    fun aTapThatStartedTheProcessWaitsForTheTile() = runTest {
        source.value = AppModel.initial(model.config)
        val tap = async { acts.act(OwnWater, add) }
        advanceTimeBy(3.seconds)
        assertEquals(emptyList(), tiles.acts)

        source.value = drawn
        assertTrue(tap.await())
    }

    @Test
    fun aTileThatNeverComesUpEndsTheTapInTheTimeOfABroadcast() = runTest {
        source.value = AppModel.initial(model.config)

        assertFalse(acts.act(OwnWater, add))
        assertInsideABroadcast()
    }

    @Test
    fun anActThatDrawsNothingNewEndsInTheTimeOfABroadcast() = runTest {
        tiles.view.value = CustomTilesView(tiles.view.value.tiles)
        val still = HomeTileActs(MutableStateFlow(drawn), tiles, log, FixedClock) { _, _ -> }

        assertFalse(still.act(OwnWater, add))
        assertInsideABroadcast()
    }

    @Test
    fun aFailedActIsLoggedAndDoesNotReachTheReceiver() = runTest {
        tiles.throws = true

        assertFalse(acts.act(OwnWater, add))
        assertEquals(listOf("warn:tile_act_failed"), log.events)
    }

    private fun TestScope.assertInsideABroadcast() = assertTrue(currentTime < 10.seconds.inWholeMilliseconds, "$currentTime ms")
}
