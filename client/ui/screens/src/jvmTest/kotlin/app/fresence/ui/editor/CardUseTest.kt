package app.fresence.ui.editor

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.looksLike
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileTrouble
import app.fresence.model.tileRefusal
import app.fresence.model.withoutLeftovers
import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.editor.sets.LineApproval
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Pack
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import fresence.content.v1.CustomTile as NewTile

private const val MINE = "My card"
private val weekend = EditorScope.Room(Sample.weekend)
private val cups = TileProgram(name = "Cups", code = "cups")
private val tower = TileProgram(name = "Tower", code = "tower")
private val pinkTower = tower.copy(code = "pink tower")

private fun shows(tile: String) = Layout(
    detail = listOf(WireWidget(id = "w$tile", scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + tile))).at(0, 0, 2, 1)),
)

private val tokyo = SavedCard(name = "Tokyo", layout = shows("tower"), tiles = mapOf("tower" to tower))

/** The rules of the account around the sample: an edit may run again over what it was based on, and has limits. */
private class RuledAgent(val sample: SampleAgent, override val customTiles: CustomTiles = sample.customTiles) : Agent by sample {
    override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
        val before = sample.content()
        val after = edit(before).withoutLeftovers(before)
        basedOn?.let { edit(it.copy(tiles = emptyMap())) }
        tileRefusal(before, after)?.let { throw ClientError.Limit(it, null) }
        sample.editAccount(null) { after }
    }
}

private class WaitingTiles(inner: CustomTiles, tile: String, line: String) : CustomTiles by inner {
    override val view = MutableStateFlow(
        CustomTilesView(listOf(CustomTile(tile, "Tower", TileSetup(), emptyList(), null, TileTrouble.AwaitsApproval(listOf(line))))),
    )
    val approved = mutableListOf<Pair<String, String>>()

    override suspend fun approveTileLine(tile: String, line: String) {
        approved += tile to line
        view.update { CustomTilesView(it.tiles.map { shown -> shown.copy(trouble = null) }) }
    }
}

private fun Agent.content() = model.value.me!!.content

class CardUseTest : MainClockTest() {
    private class Rig(val agent: HeldAgent, val editor: EditorState) {
        val content get() = agent.content()
        val shown get() = content.main_card?.layout ?: Layout()
        fun use(card: String) = editor.useCard(card, MINE)
    }

    private suspend fun TestScope.rig(content: AccountContent.() -> AccountContent, room: Boolean = false, tiles: (CustomTiles) -> CustomTiles = { it }): Rig {
        val sample = SampleAgent(DemoClock())
        sample.editAccount(null) { it.content() }
        val agent = HeldAgent(RuledAgent(sample, tiles(sample.customTiles)))
        val editor = closing(EditorState(agent, emptyList(), if (room) Sample.weekend else null, closing(EditorSaves(agent))))
        runCurrent()
        return Rig(agent, editor)
    }

    private fun AccountContent.showing(layout: Layout, tiles: Map<String, TileProgram>, saved: Map<String, SavedCard>) =
        copy(main_card = (main_card ?: Card()).copy(layout = layout), room_cards = emptyMap(), tiles = tiles, saved_cards = saved)

    private fun AccountContent.byHand() = showing(shows("cups"), mapOf("cups" to cups), mapOf("tokyo" to tokyo))

    private fun AccountContent.corrected() =
        showing(shows("tower"), mapOf("tower" to tower), mapOf("tokyo" to tokyo.copy(tiles = mapOf("tower" to pinkTower), used = tokyo.layout)))

    private fun AccountContent.changingMain(change: (Layout) -> Layout) = copy(main_card = main_card!!.copy(layout = change(main_card!!.layout!!)))

    private fun TestScope.saved() {
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
    }

    @Test
    fun aCardLaidOutByHandComesBackWithItsCountedCups() = runTestOnMain {
        val counted = TileState()
        val rig = rig({ byHand().copy(tile_states = mapOf("cups" to counted)) })
        assertTrue(rig.use("tokyo"))
        saved()
        assertTrue(rig.shown.looksLike(shows("tower")))
        assertEquals(mapOf("tower" to tower), rig.content.tiles)

        val (mine, kept) = rig.content.saved_cards.entries.single { it.key != "tokyo" }
        assertEquals(MINE, kept.name)
        assertTrue(rig.use(mine))
        saved()
        assertTrue(rig.shown.looksLike(shows("cups")))
        assertEquals(mapOf("cups" to cups), rig.content.tiles)
        assertEquals(mapOf("cups" to counted), rig.content.tile_states)
        assertEquals(2, rig.content.saved_cards.size)
    }

    @Test
    fun anEditNotSavedYetIsInTheKeptCard() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.editor.changeDetail(0) { it.copy(label = "Coffee") }
        rig.use("tokyo")
        saved()
        assertEquals("Coffee", rig.content.saved_cards.entries.single { it.key != "tokyo" }.value.layout!!.detail.single().label)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun aSecondSetUsedWhileTheFirstIsBeingWrittenStillKeepsTheCardByHand() = runTestOnMain {
        val lamp = SavedCard(name = "Lamp", layout = shows("lamp"), tiles = mapOf("lamp" to TileProgram(name = "Lamp", code = "lamp")))
        val rig = rig({ byHand().let { it.copy(saved_cards = it.saved_cards + ("lamp" to lamp)) } })
        rig.agent.hold()
        rig.use("tokyo")
        rig.use("lamp")
        runCurrent()
        rig.agent.release()
        saved()
        assertTrue(rig.shown.looksLike(shows("lamp")))
        assertEquals(setOf("lamp"), rig.content.tiles.keys)
        assertEquals(listOf(MINE), rig.content.saved_cards.filterKeys { it != "tokyo" && it != "lamp" }.map { it.value.name })
    }

    @Test
    fun undoOfACorrectedSetBringsTheOldTileOfTheNewApiBack() = runTestOnMain {
        val old = NewTile(name = "Tower", code = "tower".encodeUtf8())
        val pink = old.copy(code = "pink tower".encodeUtf8())
        val set = tokyo.copy(tiles = emptyMap(), custom_tiles = mapOf("tower" to pink), used = tokyo.layout)
        val rig = rig({ showing(shows("tower"), emptyMap(), mapOf("tokyo" to set)).copy(custom_tiles = mapOf("tower" to old)) })

        rig.use("tokyo")
        saved()
        assertEquals(mapOf("tower" to pink), rig.content.custom_tiles)
        assertNotNull(rig.editor.ui.undo)

        rig.editor.undo()
        saved()
        assertEquals(mapOf("tower" to old), rig.content.custom_tiles)
    }

    @Test
    fun aCorrectedSetUsedAgainLeavesNoCopyAndUndoBringsTheOldLookBack() = runTestOnMain {
        val rig = rig({ corrected() })
        assertEquals(tower, rig.content.tiles["tower"])
        repeat(2) {
            rig.use("tokyo")
            saved()
            assertEquals(mapOf("tower" to pinkTower), rig.content.tiles)
            assertEquals(setOf("tokyo"), rig.content.saved_cards.keys)

            rig.editor.undo()
            saved()
            assertEquals(mapOf("tower" to tower), rig.content.tiles)
            assertEquals(setOf("tokyo"), rig.content.saved_cards.keys)
            assertEquals(pinkTower, rig.content.saved_cards.getValue("tokyo").tiles["tower"])
        }
    }

    @Test
    fun aSetUsedTwiceInARowIsUndoneToTheCardBeforeIt() = runTestOnMain {
        val rig = rig({ byHand().withReadySets() })
        for (use in listOf({ rig.use("tokyo") }, { rig.editor.applySet("first") })) {
            repeat(2) { use() }
            saved()
            use()
            saved()
            rig.editor.undo()
            saved()
            assertTrue(rig.shown.looksLike(shows("cups")))
        }
    }

    @Test
    fun aSetUsedAgainAfterAnotherDeviceChangedTheCardIsPutOnShow() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.use("tokyo")
        saved()
        rig.agent.editAccount(null) { it.copy(main_card = it.main_card!!.copy(layout = words("phone"))) }
        saved()
        assertTrue(rig.shown.looksLike(words("phone")))
        assertTrue(rig.use("tokyo"))
        saved()
        assertTrue(rig.shown.looksLike(shows("tower")))
    }

    @Test
    fun aRefusedSetUsedAgainIsWrittenAndUndoneToTheCardBeforeIt() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.agent.hold()
        rig.use("tokyo")
        saved()
        rig.agent.failHeld(ClientError.Offline)
        saved()
        assertEquals(ClientError.Offline, rig.editor.ui.refusal)

        rig.agent.release()
        assertTrue(rig.use("tokyo"))
        saved()
        assertNull(rig.editor.ui.refusal)
        assertTrue(rig.shown.looksLike(shows("tower")))

        rig.editor.undo()
        saved()
        assertTrue(rig.shown.looksLike(shows("cups")))
        assertEquals(mapOf("cups" to cups), rig.content.tiles)
    }

    @Test
    fun aSetAlreadyOnShowWhenTheScopeOpensOffersNoUndo() = runTestOnMain {
        val rig = rig({ byHand().showing(shows("tower"), mapOf("tower" to tower), mapOf("tokyo" to tokyo)) })
        assertTrue(rig.use("tokyo"))
        saved()
        assertNull(rig.editor.ui.undo)
    }

    @Test
    fun aSetUsedAgainAfterItsTileWasTunedIsUndoneToTheCardBeforeIt() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.use("tokyo")
        saved()
        val tuned = tower.copy(tone = "red")
        rig.agent.editAccount(null) {
            val set = it.saved_cards.getValue("tokyo")
            it.copy(tiles = it.tiles + ("tower" to tuned), saved_cards = it.saved_cards + ("tokyo" to set.copy(tiles = mapOf("tower" to tuned))))
        }
        saved()
        rig.use("tokyo")
        saved()
        rig.editor.undo()
        saved()
        assertTrue(rig.shown.looksLike(shows("cups")))
    }

    @Test
    fun aCorrectedSetInUseInARoomReplacesTheOldLookOnTheMainCard() = runTestOnMain {
        val rig = rig({ corrected().copy(room_cards = mapOf("aa" to Card(layout = shows("tower")))) }, room = true)
        rig.use("tokyo")
        saved()
        rig.editor.select(EditorScope.Main)
        assertTrue(rig.use("tokyo"))
        saved()
        assertEquals(pinkTower, rig.content.tiles[rig.shown.elements().single().removePrefix(TILE_PREFIX)])
    }

    @Test
    fun undoOfASetDoesNotReplaceTheSetAnotherDevicePutOnShow() = runTestOnMain {
        val osaka = SavedCard(name = "Osaka", layout = words("osaka"))
        val rig = rig({ byHand().let { it.copy(saved_cards = it.saved_cards + ("osaka" to osaka)) } })
        rig.use("tokyo")
        saved()
        rig.agent.editAccount(null) { it.copy(main_card = it.main_card!!.copy(layout = osaka.layout), tiles = emptyMap()) }
        saved()
        assertTrue(rig.use("osaka"))
        saved()
        assertNull(rig.editor.ui.undo)
        rig.editor.undo()
        saved()
        assertTrue(rig.shown.looksLike(words("osaka")))
    }

    @Test
    fun undoWhileTheSetIsBeingWrittenBringsTheOldCardBack() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.agent.hold()
        rig.use("tokyo")
        runCurrent()
        rig.editor.undo()
        rig.agent.release()
        saved()
        assertTrue(rig.shown.looksLike(shows("cups")))
        assertEquals(mapOf("cups" to cups), rig.content.tiles)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun aCorrectedSetUsedInOneRoomLeavesTheMainCardAsItWas() = runTestOnMain {
        val rig = rig({ corrected() }, room = true)
        assertEquals(weekend, rig.editor.ui.scope)
        rig.use("tokyo")
        saved()
        val inRoom = rig.content.room_cards.values.single().layout!!
        val copy = inRoom.elements().single().removePrefix(TILE_PREFIX)
        assertEquals(pinkTower, rig.content.tiles[copy])
        assertEquals(tower, rig.content.tiles["tower"])
        assertEquals(shows("tower").elements(), rig.shown.elements())
        assertEquals(setOf("tokyo"), rig.content.saved_cards.keys)

        rig.editor.undo()
        saved()
        assertEquals(emptyMap(), rig.content.room_cards)
        assertEquals(mapOf("tower" to tower), rig.content.tiles)
    }

    private fun words(text: String) = Layout(row = listOf(WireWidget(text = TextTile(text = text))))

    private fun AccountContent.withReadySets() = copy(packs = listOf("first", "second").map { Pack(id = it, name = it, layout = words(it)) })

    private fun AccountContent.full() =
        copy(saved_cards = saved_cards + (2..SAVED_CARDS_MAX).associate { "c$it" to SavedCard(name = "Set $it", layout = words("$it")) })

    private val Rig.kept get() = content.saved_cards.filterKeys { it != "tokyo" }.values.toList()

    @Test
    fun goingThroughReadySetsKeepsTheCardByHandOnce() = runTestOnMain {
        val rig = rig({ byHand().withReadySets() })
        rig.editor.applySet("first")
        saved()
        rig.editor.applySet("second")
        saved()
        assertTrue(rig.shown.looksLike(words("second")))
        assertEquals(emptyMap(), rig.content.tiles)
        assertEquals(listOf(MINE), rig.kept.map { it.name })
        assertTrue(rig.kept.single().layout!!.looksLike(shows("cups")))
        assertEquals(mapOf("cups" to cups), rig.kept.single().tiles)
    }

    @Test
    fun aReadySetOnShowIsNotKeptWhenAnOwnSetReplacesIt() = runTestOnMain {
        val rig = rig({ byHand().withReadySets().showing(words("first"), emptyMap(), mapOf("tokyo" to tokyo)) })
        assertTrue(rig.use("tokyo"))
        saved()
        assertTrue(rig.shown.looksLike(shows("tower")))
        assertEquals(emptyList(), rig.kept)
    }

    @Test
    fun undoingAReadySetBringsTheCardByHandBack() = runTestOnMain {
        val rig = rig({ byHand().withReadySets() })
        rig.editor.applySet("first")
        saved()
        rig.editor.undo()
        saved()
        assertTrue(rig.shown.looksLike(shows("cups")))
        assertEquals(mapOf("cups" to cups), rig.content.tiles)
        assertEquals(listOf(MINE), rig.kept.map { it.name })
    }

    @Test
    fun undoBringsBackACardWithACommandTileOfAnotherComputer() = runTestOnMain {
        val elsewhere = Layout(
            detail = listOf(WireWidget(id = "wload", measure = MeasureTile(ref = ElementRef(element = "cmd_load"))).at(0, 0, 2, 1)),
        )
        val rig = rig({ showing(elsewhere, emptyMap(), emptyMap()).withReadySets() })
        rig.editor.applySet("first")
        saved()
        rig.editor.undo()
        saved()
        assertTrue(rig.shown.looksLike(elsewhere))
    }

    @Test
    fun withTwentyFourSetsAReadySetChangesNothing() = runTestOnMain {
        val rig = rig({ byHand().withReadySets().full() })
        val before = rig.content
        rig.editor.applySet("first")
        saved()
        assertEquals(before, rig.content)
        assertEquals(ClientError.Limit("cards_full", null), rig.editor.ui.refusal)
        assertNull(rig.editor.ui.undo)
    }

    @Test
    fun withTwentyFourSetsNothingChangesUntilOneIsDeleted() = runTestOnMain {
        val rig = rig({ byHand().full() })
        val before = rig.content
        assertFalse(rig.use("tokyo"))
        saved()
        assertEquals(before, rig.content)
        assertEquals(before.main_card!!.layout, rig.editor.ui.layout)
        assertEquals(ClientError.Limit("cards_full", null), rig.editor.ui.refusal)
        assertNull(rig.editor.ui.undo)

        rig.agent.editAccount(null) { it.copy(saved_cards = it.saved_cards - "c2") }
        runCurrent()
        assertNull(rig.editor.ui.refusal)
        assertTrue(rig.use("tokyo"))
    }

    @Test
    fun aTileTheUserRemovedEarlierComesBackWithItsSet() = runTestOnMain {
        val rig = rig({ corrected() })
        rig.editor.saves.dropTile("tower", EditorScope.Main)
        saved()
        assertEquals(emptyList(), rig.shown.elements())
        rig.use("tokyo")
        saved()
        assertEquals(shows("tower").elements(), rig.shown.elements())
    }

    @Test
    fun undoDoesNotReturnATileTheUserRemovedSince() = runTestOnMain {
        val rig = rig({ corrected() })
        rig.use("tokyo")
        saved()
        rig.agent.editAccount(null) { it.copy(tiles = it.tiles - "tower") }
        rig.editor.saves.dropTile("tower", EditorScope.Main)
        saved()
        rig.editor.undo()
        saved()
        assertEquals(emptyMap(), rig.content.tiles)
        assertEquals(emptyList(), rig.shown.elements())
    }

    @Test
    fun undoOfASetKeepsTheTileAnotherDeviceAddedSince() = runTestOnMain {
        val rig = rig({ byHand() })
        rig.use("tokyo")
        saved()
        val added = WireWidget(id = "wphone", text = TextTile(text = "phone")).at(0, 3, 2, 1)
        rig.agent.editAccount(null) { it.changingMain { layout -> layout.copy(detail = layout.detail + added) } }
        saved()
        rig.editor.undo()
        saved()
        assertEquals(setOf("wcups", "wphone"), rig.shown.detail.map { it.id }.toSet())
    }

    @Test
    fun undoOfASetKeepsTheProgramTunedSince() = runTestOnMain {
        val rig = rig({ corrected() })
        rig.use("tokyo")
        saved()
        val tuned = pinkTower.copy(tone = "red")
        rig.agent.editAccount(null) { it.copy(tiles = it.tiles + ("tower" to tuned)) }
        saved()
        rig.editor.undo()
        saved()
        assertEquals(tuned, rig.content.tiles["tower"])
    }

    @Test
    fun undoOfASetIsNotOfferedOnceTheOldCardIsBack() = runTestOnMain {
        val rig = rig({ byHand() })
        val before = rig.content
        rig.use("tokyo")
        saved()
        assertNotNull(rig.editor.ui.undo)
        rig.agent.editAccount(null) { it.copy(main_card = before.main_card, tiles = before.tiles) }
        saved()
        assertNull(rig.editor.ui.undo)
    }

    @Test
    fun aLineIsAskedAboutOnceTheSetIsOnShowAndRunsOnlyWhenAllowed() = runTestOnMain {
        lateinit var tiles: WaitingTiles
        val rig = rig({ byHand() }) { inner -> WaitingTiles(inner, "tower", "uptime").also { tiles = it } }
        assertNull(rig.editor.approval)
        rig.use("tokyo")
        saved()
        val asked = LineApproval("tower", "uptime")
        assertEquals(asked, rig.editor.approval)

        rig.editor.leaveLine(asked)
        saved()
        assertNull(rig.editor.approval)
        assertEquals(emptyList(), tiles.approved)
        assertTrue(rig.shown.looksLike(shows("tower")))

        rig.use("tokyo")
        saved()
        rig.editor.approveLine(checkNotNull(rig.editor.approval))
        saved()
        assertEquals(listOf("tower" to "uptime"), tiles.approved)
        assertNull(rig.editor.approval)
    }

    private val unfinished = SavedCard(name = "Words", layout = words(""))
    private val commanded = SavedCard(
        name = "Load",
        layout = Layout(row = listOf(WireWidget(id = "wload", measure = MeasureTile(ref = ElementRef(element = "cmd_load"))).at(0, 0, 1, 1))),
    )

    @Test
    fun aSetWithATileTheEditorWouldNotSaveIsPutOnShowAndKeepsTheCardByHand() = runTestOnMain {
        for (set in listOf(unfinished, commanded)) {
            for (room in listOf(false, true)) {
                val rig = rig({
                    byHand().let { it.copy(saved_cards = mapOf("set" to set), room_cards = mapOf(Sample.weekend.bytes.hex() to it.main_card!!)) }
                }, room)
                assertTrue(rig.use("set"))
                saved()
                rig.editor.leave()
                saved()
                val shown = if (room) rig.content.room_cards.values.single().layout!! else rig.shown
                assertTrue(shown.looksLike(set.layout!!), "${set.name} room=$room shows $shown")
                assertTrue(rig.editor.ui.layout.looksLike(set.layout!!))
                assertTrue(rig.content.saved_cards.filterKeys { it != "set" }.values.single().layout!!.looksLike(shows("cups")))
            }
        }
    }
}
