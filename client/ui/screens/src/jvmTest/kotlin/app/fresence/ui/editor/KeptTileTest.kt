@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.ElementId
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TILE_SIZES
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.factory.FactoryVisit
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.BatteryTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PANEL_FRAMES = 60

private fun everySizeSaid() = TILE_SIZES.associateWith { TilePreview(scene = saying("drawn ${it.cols}x${it.rows}")) }

private fun saying(text: String) = Scene(width = 100f, height = 50f, nodes = listOf(SceneNode(text = SceneText(text = text))))

/** A card of one own tile that holds drawings only of the sizes given to `cardDraws`. */
private class OwnTileBoard(row: List<WireWidget> = emptyList(), detail: List<WireWidget> = emptyList(), drawnElsewhere: Boolean = false) {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val held = MutableStateFlow(emptyMap<TileSize, Scene>())

    val agent = object : Agent by sample {
        override val model = combine(sample.model, held, ::drawnOnTheCard)
            .stateIn(CoroutineScope(Dispatchers.Unconfined), SharingStarted.Eagerly, sample.model.value)
        override val customTiles = object : CustomTiles by sample.customTiles {
            override fun tilePreviews(looks: Flow<TileLook>) = looks.map { everySizeSaid() }
        }
    }

    init {
        runBlocking {
            val ref = sample.customTiles.placeTile(TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup()), null)
            val me = checkNotNull(sample.model.value.me)
            val other = sample.model.value.cards.values.firstNotNullOf { it[me.account] }.elements.keys.first { it != me.device }
            val drawer = if (drawnElsewhere) other else me.device
            fun List<WireWidget>.own() = map { it.copy(scene = SceneTile(ref = ref.copy(device = drawer.bytes))) }
            sample.setLayout(row = row.own(), detail = detail.own(), commands = emptyList())
        }
    }

    fun cardDraws(vararg sizes: TileSize) {
        held.value = sizes.associateWith { saying("card ${it.cols}x${it.rows}") }
    }

    fun cardDrawsAsTheSketch(size: TileSize) {
        held.value = everySizeSaid().filterKeys { it == size }.mapValues { checkNotNull(it.value.scene) }
    }

    private fun drawnOnTheCard(model: AppModel, scenes: Map<TileSize, Scene>): AppModel {
        val me = model.me ?: return model
        val drawings = scenes.map { (size, scene) ->
            SceneDrawing(cols = size.cols, rows = size.rows, scene = scene, observed_at = clock.now().toWire())
        }
        val id = ElementId(TILE_PREFIX + "coffee")
        fun Map<ElementId, Element>.drawn() = sceneElement("coffee", drawings)?.let { this + (id to it) } ?: (this - id)
        return model.copy(
            cards = model.cards.mapValues { (_, members) ->
                val own = members[me.account] ?: return@mapValues members
                members + (me.account to own.copy(elements = own.elements.mapValues { it.value.drawn() }))
            },
        )
    }
}

class KeptTileTest : MainClockTest() {
    @Test
    fun batteryComputerAndTextTilesDrawOwnReadingsInTheEditor() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val own = initial.cards.values.firstNotNullOf { it[me.account] }
        val elements = own.elements.mapValues { (_, readings) ->
            readings.mapValues { (_, element) ->
                when {
                    element.battery != null -> element.copy(battery = element.battery!!.copy(level = 0.47f))
                    element.load != null -> element.copy(load = element.load!!.copy(fraction = 0.37f))
                    else -> element
                }
            }
        }
        val layout = WireLayout(
            row = listOf(WireWidget(computer = ComputerTile(device = Sample.desktop.bytes, elements = listOf("cpu", "memory"))).at(0, 0, 2, 1)),
            detail = listOf(
                WireWidget(battery = BatteryTile(devices = listOf(Sample.phone.bytes))).at(0, 0),
                WireWidget(text = TextTile(text = "Back at six", subtext = "Calls until then")).at(1, 0, 3, 1),
            ),
        )
        val agent = SampleAgent(
            clock,
            initial.copy(
                me = me.copy(content = me.content.copy(main_card = checkNotNull(me.content.main_card).copy(layout = layout))),
                cards = initial.cards.mapValues { (_, members) ->
                    members.mapValues { (account, card) -> if (account == me.account) card.copy(elements = elements) else card }
                },
            ),
        )
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent)
            onNodeWithText("47", substring = true).assertExists()
            onNodeWithText("37", substring = true).assertExists()
            onNodeWithText("Back at six").assertExists()
            onNodeWithText("Calls until then").assertExists()
        }
    }

    @Test
    fun aTileJustPlacedIsDrawnBeforeTheCardHasItsScene() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val card = checkNotNull(me.content.main_card)
        val coffee = WireWidget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "coffee"))).at(0, 0, 2, 2)
        val content = me.content.copy(main_card = card.copy(layout = WireLayout(detail = listOf(coffee))))
        var state: EditorState? = null
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(SampleAgent(clock, initial.copy(me = me.copy(content = content))), onState = { state = it }, onFactory = {})
            onNodeWithContentDescription("cups", substring = true).assertDoesNotExist()

            val look = TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup())
            runOnIdle { checkNotNull(state).cardTiles.tune(look) }
            mainClock.advanceTimeBy(100)

            onNodeWithContentDescription("cups", substring = true).assertExists()
        }
    }

    @Test
    fun anOwnTileThatWaitsForItsDataIsDrawnAtTheSizeOfItsPlace() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val card = checkNotNull(me.content.main_card)
        val coffee = WireWidget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "coffee"))).at(0, 0, 2, 1)
        val content = me.content.copy(main_card = card.copy(layout = WireLayout(detail = listOf(coffee))))
        val sample = SampleAgent(clock, initial.copy(me = me.copy(content = content)))
        val sized = object : CustomTiles by sample.customTiles {
            override fun tilePreviews(looks: Flow<TileLook>) = looks.map { everySizeSaid() }
        }
        val agent = object : Agent by sample {
            override val customTiles = sized
        }
        var state: EditorState? = null
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, onState = { state = it }, onFactory = {})

            val gallerySized = TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup())
            runOnIdle { checkNotNull(state).cardTiles.tune(gallerySized) }
            mainClock.advanceTimeBy(1000)

            onNodeWithContentDescription("drawn", substring = true).assertContentDescriptionContains("drawn 2x1", substring = true)
        }
    }

    @Test
    fun anOwnTileInTwoPlacesKeepsTheDrawingOfEachWhileAKnobIsDragged() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val card = checkNotNull(me.content.main_card)
        val tile = SceneTile(ref = ElementRef(element = TILE_PREFIX + "coffee"))
        val layout = WireLayout(detail = listOf(WireWidget(id = "wide", scene = tile).at(0, 0, 2, 1), WireWidget(id = "large", scene = tile).at(2, 0, 2, 2)))
        val sample = SampleAgent(clock, initial.copy(me = me.copy(content = me.content.copy(main_card = card.copy(layout = layout)))))
        val dragged = object : CustomTiles by sample.customTiles {
            override fun tilePreviews(looks: Flow<TileLook>) = looks.map { look ->
                everySizeSaid().filterKeys { look.setup.living == null || it == look.size }
            }
        }
        val agent = object : Agent by sample {
            override val customTiles = dragged
        }
        var state: EditorState? = null
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, onState = { state = it }, onFactory = {})
            val look = TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup())
            runOnIdle { checkNotNull(state).cardTiles.tune(look) }
            mainClock.advanceTimeBy(100)

            runOnIdle { checkNotNull(state).cardTiles.tune(look.copy(setup = TileSetup(living = true))) }
            mainClock.advanceTimeBy(100)

            onNodeWithContentDescription("drawn 2x1", substring = true).assertExists()
            onNodeWithContentDescription("drawn 2x2", substring = true).assertExists()
        }
    }

    @Test
    fun anOwnTileInASecondPlaceIsDrawnAtItsSizeWhileTheOtherPlaceIsLeftToTheCard() {
        val board = OwnTileBoard(detail = listOf(WireWidget(id = "large").at(0, 0, 2, 2), WireWidget(id = "wide").at(2, 0, 2, 1)))
        board.cardDrawsAsTheSketch(TileSize(2, 2))
        var state: EditorState? = null
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(board.agent, onState = { state = it }, onFactory = {})
            val tiles = checkNotNull(state).cardTiles
            runOnIdle { tiles.tune(TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup())) }
            runOnIdle { tiles.flush() }
            mainClock.advanceTimeBy(500)
            assertEquals(emptyList(), tiles.ahead)

            board.cardDraws(TileSize(2, 2))
            mainClock.advanceTimeBy(500)

            onNodeWithContentDescription("card 2x2", substring = true).assertExists()
            onNodeWithContentDescription("drawn 2x1", substring = true).assertExists()

            board.cardDraws(TileSize(2, 2), TileSize(2, 1))
            mainClock.advanceTimeBy(1000)

            onNodeWithContentDescription("card 2x1", substring = true).assertExists()
        }
    }

    @Test
    fun aPlacedOwnTileStretchedToANewSizeIsNotLeftWithTheDrawingOfTheOldOne() {
        val board = OwnTileBoard(row = listOf(WireWidget(id = "cup").at(0, 0, 2, 1)))
        board.cardDraws(TileSize(2, 1))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(board.agent, onFactory = {})
            onNodeWithContentDescription("card 2x1", substring = true).assertExists()

            stretchToTheFullRow()

            onNodeWithContentDescription("drawn 4x1", substring = true).assertExists()
        }
    }

    @Test
    fun aStretchedTileOfAnotherDeviceKeepsTheReadingsTheCardHas() {
        val board = OwnTileBoard(row = listOf(WireWidget(id = "cup").at(0, 0, 2, 1)), drawnElsewhere = true)
        board.cardDraws(TileSize(2, 1))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(board.agent, onFactory = {})

            stretchToTheFullRow()

            mainClock.advanceTimeBy(SAVE_MS)

            assertEquals(4, board.agent.model.value.me?.content?.main_card?.layout?.row?.single()?.gridPlace?.cols)
            onNodeWithContentDescription("card 2x1", substring = true).assertExists()
        }
    }

    private fun ComposeUiTest.stretchToTheFullRow() {
        val row = grids().row
        val center = row.cellCenter(col = 0, row = 0, cols = 2, rows = 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(1000)
        val handle = center + Offset(row.cell / 2 + row.step / 2, 0f)
        onRoot().performTouchInput { down(handle) }
        for (step in 1..10) {
            onRoot().performTouchInput { moveTo(handle + Offset(row.step * 2 * step / 10, 0f)) }
            mainClock.advanceTimeByFrame()
        }
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(300)
    }

    @Test
    fun anOwnTileDroppedIntoAOneRowPlaceIsNeverDrawnAtTheSizeOfTheGallery() {
        val sample = SampleAgent(DemoClock())
        runBlocking { sample.setLayout(row = listOf(WireWidget(text = TextTile(text = "Hi")).at(2, 0, 2, 1)), detail = emptyList(), commands = emptyList()) }
        var written = false
        val sized = object : CustomTiles by sample.customTiles {
            override fun tilePreviews(looks: Flow<TileLook>) = looks
                .map { everySizeSaid() }
                .onStart { if (written) awaitCancellation() }

            override suspend fun placeTile(look: TileLook, approvedLine: String?) = sample.customTiles.placeTile(look, approvedLine).also { written = true }
        }
        val agent = object : Agent by sample {
            override val customTiles = sized
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, startBrowsing = true, onFactory = {})
            onNode(hasScrollToKeyAction()).performScrollToKey("yours")
            mainClock.advanceTimeBy(1000)
            onNodeWithText("Water").performScrollTo()
            mainClock.advanceTimeBy(1000)
            val from = onNodeWithText("Water").fetchSemanticsNode().wholeBounds().center
            mainClock.autoAdvance = false
            drag(from) { it.row.cellCenter(col = 0, row = 0, cols = 2, rows = 1) }

            val onTheCard = hasContentDescription("drawn", substring = true) and hasAnyAncestor(hasTestTag(GRID_TILE_TAG))
            val seen = List(60) {
                mainClock.advanceTimeByFrame()
                onAllNodes(onTheCard, useUnmergedTree = true).fetchSemanticsNodes()
                    .flatMap { it.config[SemanticsProperties.ContentDescription] }
            }.flatten().toSet()

            assertTrue(written)
            assertEquals(setOf("drawn 2x1"), seen.map { it.substring(it.indexOf("drawn")).take("drawn 2x1".length) }.toSet())
        }
    }

    @Test
    fun aTileDroppedIntoAOneRowPlaceIsLeftToTheCardAsSoonAsItDrawsIt() {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(WireWidget(text = TextTile(text = "Hi")).at(2, 0, 2, 1)), detail = emptyList(), commands = emptyList()) }
        var state: EditorState? = null
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, startBrowsing = true, onState = { state = it }, onFactory = {})
            onNode(hasScrollToKeyAction()).performScrollToKey("yours")
            mainClock.advanceTimeBy(1000)
            onNodeWithText("Water").performScrollTo()
            mainClock.advanceTimeBy(1000)
            val from = onNodeWithText("Water").fetchSemanticsNode().wholeBounds().center
            mainClock.autoAdvance = false
            drag(from) { it.row.cellCenter(col = 0, row = 0, cols = 2, rows = 1) }

            mainClock.advanceTimeBy(500)

            assertEquals(emptyList(), checkNotNull(state).cardTiles.ahead)
        }
    }

    @Test
    fun aDroppedTileThatCouldNotBeWrittenIsNamedInTheLineAboveTheCard() {
        var state: EditorState? = null
        val write = CompletableDeferred<Unit>()
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(SampleAgent(DemoClock()), onState = { state = it }, onFactory = {})
            val editor = checkNotNull(state)
            runOnIdle { checkNotNull(editor.saves.placeOwn(editor.ui.scope, "mine", write, col = 0)) }
            mainClock.advanceTimeBy(1000)
            onNodeWithText("Connect once before saving this card").assertDoesNotExist()

            write.completeExceptionally(ClientError.Offline)
            mainClock.advanceTimeBy(1000)

            onNodeWithText("Connect once before saving this card").assertExists()
        }
    }

    @Test
    fun thePanelOfAnOwnTileIsNamedAfterTheTile() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val card = checkNotNull(me.content.main_card)
        val coffee = WireWidget(id = "cup", scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "coffee"))).at(0, 0, 2, 2)
        val content = me.content.copy(main_card = card.copy(layout = WireLayout(detail = listOf(coffee))))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(SampleAgent(clock, initial.copy(me = me.copy(content = content))), onFactory = {})
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            mainClock.advanceTimeBy(1000)

            onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Coffee")).assertExists()
        }
    }

    @Test
    fun theSettingsOfATappedOwnTileNeverShowWithoutItsKnobs() {
        val sample = SampleAgent(DemoClock())
        runBlocking {
            val ref = sample.customTiles.placeTile(TileLook("coffee", version = null, size = TileSize(2, 2), state = null, setup = TileSetup()), null)
            val me = checkNotNull(sample.model.value.me)
            val cup = WireWidget(id = "cup", scene = SceneTile(ref = ref.copy(device = me.device.bytes))).at(0, 0, 2, 1)
            val note = WireWidget(id = "note", text = TextTile(text = "Hi")).at(2, 0, 2, 1)
            sample.setLayout(row = listOf(cup, note), detail = emptyList(), commands = emptyList())
        }
        val answer = CompletableDeferred<Unit>()
        val slowToRun = object : CustomTiles by sample.customTiles {
            override fun tilePreview(looks: Flow<TileLook>) = sample.customTiles.tilePreview(looks).onStart { answer.await() }
        }
        val agent = object : Agent by sample {
            override val customTiles = slowToRun
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, onFactory = {})
            val row = grids().row
            onRoot().performTouchInput { click(row.cellCenter(col = 2, row = 0, cols = 2, rows = 1)) }
            mainClock.advanceTimeBy(1000)

            mainClock.autoAdvance = false
            onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 2, rows = 1)) }
            fun watch() = List(PANEL_FRAMES) {
                mainClock.advanceTimeByFrame()
                shows("Open in the Factory") to shows("Too many after")
            }
            val unanswered = watch()
            answer.complete(Unit)
            val frames = unanswered + watch()

            assertTrue(frames.any { (panel, _) -> panel }, "the panel of the own tile never opened")
            assertTrue(frames.none { (panel, knobs) -> panel && !knobs }, "the panel showed without its knobs: $frames")
        }
    }

    private fun ComposeUiTest.shows(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aBuiltInTileOpensTheFactoryWithItsNameInTheRequest() {
        val clock = DemoClock()
        val initial = sampleModel(clock.now())
        val me = checkNotNull(initial.me)
        val card = checkNotNull(me.content.main_card)
        val weather = checkNotNull(newTile(WidgetKind.WEATHER, null)).at(0, 0, 2, 2).copy(id = "sky")
        val content = me.content.copy(main_card = card.copy(layout = WireLayout(detail = listOf(weather))))
        val visits = mutableListOf<FactoryVisit>()
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(SampleAgent(clock, initial.copy(me = me.copy(content = content))), onFactory = { visits += it })
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            mainClock.advanceTimeBy(1000)
            onNodeWithContentDescription("Remake with an agent").performScrollTo().performClick()
        }

        val visit = visits.single()
        assertNull(visit.tile)
        assertEquals(TileSize(2, 2), visit.size)
        assertEquals(weather.id, visit.from)
        assertEquals("Weather, my way: ", visit.request)
    }

    @Test
    fun theMenuOfAnOwnTileInTheGalleryOpensItInTheFactoryAndPutsNothingOnTheCard() {
        val agent = SampleAgent(DemoClock())
        val before = agent.layout()
        val visits = mutableListOf<FactoryVisit>()
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, startBrowsing = true, onFactory = { visits += it })
            openMenuOf("Water")
            onNodeWithText("Open in the Factory").performClick()
            mainClock.advanceTimeBy(1000)
        }

        assertEquals("water", visits.single().tile)
        assertEquals(before, agent.layout())
    }

    @Test
    fun theMenuOfAnOwnTileInTheGalleryAsksBeforeItRemovesTheTile() {
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(SampleAgent(DemoClock()), startBrowsing = true, onFactory = {})
            openMenuOf("Water")
            onNodeWithText("Remove").performClick()
            mainClock.advanceTimeBy(1000)
            onNodeWithText("Remove Water?").assertExists()
            onNodeWithText("Water").assertExists()

            onNodeWithText("Remove").performClick()
            mainClock.advanceTimeBy(1000)
            onNodeWithText("Water").assertDoesNotExist()
        }
    }

    private fun SemanticsNode.wholeBounds() = Rect(positionInRoot, size.toSize())
}

internal fun ComposeUiTest.openMenuOf(name: String) {
    val lists = onAllNodes(hasScrollToKeyAction())
    lists[lists.fetchSemanticsNodes().lastIndex].performScrollToKey("yours")
    mainClock.advanceTimeBy(1000)
    onNodeWithText(name).performScrollTo()
    mainClock.advanceTimeBy(1000)
    fun SemanticsNode.whole() = Rect(positionInRoot, size.toSize())
    val cell = onNodeWithText(name).fetchSemanticsNode().whole()
    val menus = onAllNodes(hasContentDescription("More options"))
    val own = menus.fetchSemanticsNodes().indexOfFirst { cell.contains(it.whole().center) }
    menus[own].performScrollTo()
    mainClock.advanceTimeBy(1000)
    menus[own].performClick()
    mainClock.advanceTimeBy(1000)
}
