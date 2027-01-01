@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.StoredTile
import app.fresence.model.TileReads
import app.fresence.model.TileRebinding
import app.fresence.model.mergeContent
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.writtenToSets
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_changes_not_saved
import app.fresence.ui.resources.card_editor_return
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Background
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal val SavedImage = WireWidget(image = ImageTile(url = "https://example.com/image.png"), id = "savedimage").at(0, 0)
internal val SavedText = WireWidget(text = TextTile(text = "Before"), id = "savedtext").at(1, 0)
private val Water = WireWidget(id = "water", scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "water"))).at(0, 1, 2, 1)
private val LookedSteps = WireWidget(
    id = "steps",
    measure = MeasureTile(ref = ElementRef(element = "steps")),
    drawn = SceneTile(ref = ElementRef(element = TILE_PREFIX + "water")),
).at(2, 2)
private val Phone = "phone".encodeUtf8()
private val Computer = "computer".encodeUtf8()

class EditorSavingTest : MainClockTest() {
    private class Rig(val sample: SampleAgent, val agent: HeldAgent, val saves: EditorSaves, val editor: EditorState) {
        val reverts: List<EditorEvent.Reverted> get() = saves.events.filterIsInstance<EditorEvent.Reverted>()
        val reverted: List<EditorScope> get() = reverts.map { it.scope }
    }

    private suspend fun TestScope.rig(layout: Layout = Layout(detail = listOf(SavedImage, SavedText)), room: Boolean = false): Rig {
        val sample = SampleAgent(DemoClock())
        sample.setLayout(row = layout.row, detail = layout.detail)
        val agent = HeldAgent(sample)
        val saves = closing(EditorSaves(agent))
        val editor = closing(EditorState(agent, emptyList(), if (room) Sample.weekend else null, saves))
        runCurrent()
        return Rig(sample, agent, saves, editor)
    }

    private fun EditorState.label(text: String) = changeDetail(1) { it.copy(label = text) }
    private fun EditorState.link(url: String) = changeDetail(0) { it.copy(image = ImageTile(url = url)) }
    private fun TestScope.pause() {
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
    }
    private fun Rig.saved(): Layout = agent.layout()

    @Test
    fun typingALabelWritesTheAccountOnce() = runTestOnMain {
        val rig = rig()
        for (text in listOf("a", "ab", "abc")) {
            rig.editor.label(text)
            advanceTimeBy(200)
            runCurrent()
        }
        assertEquals(0, rig.agent.started)
        advanceTimeBy(499)
        runCurrent()
        assertEquals(0, rig.agent.started)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, rig.agent.started)
        assertEquals("abc", rig.saved().detail[1].label)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun leavingRightAfterAnEditStillSavesIt() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.label("Saved after leaving")
        rig.editor.close()
        runCurrent()
        assertEquals(1, rig.agent.started)
        rig.agent.release()
        runCurrent()
        assertEquals("Saved after leaving", rig.saved().detail[1].label)
    }

    @Test
    fun aRemovedOwnTileIsWrittenOffTheCardWhileAnotherTileIsUnfinished() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedImage, SavedText, Water)))
        rig.editor.changeDetail(1) { it.copy(text = TextTile(text = "")) }

        rig.saves.dropTile("water", EditorScope.Main)
        pause()
        assertEquals(listOf(SavedImage.id, SavedText.id), rig.saved().detail.map { it.id })
        assertEquals(SavedText.text, rig.saved().detail[1].text)

        rig.saves.leave(EditorScope.Main, inEditor = false)
        runCurrent()
        assertEquals(listOf(SavedImage.id, SavedText.id), rig.saved().detail.map { it.id })
    }

    @Test
    fun removingTheProgramOfALookLeavesTheTilePlain() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedText, LookedSteps)))

        assertFalse(rig.saves.dropTile("water", EditorScope.Main))
        pause()

        assertEquals(LookedSteps.copy(drawn = null), rig.saved().detail.single { it.id == LookedSteps.id })
    }

    @Test
    fun aRemovedOwnTileIsOffEveryCardWhenTheEditorClosesAtOnce() = runTestOnMain {
        val layout = Layout(detail = listOf(SavedImage, SavedText, Water))
        val room = EditorScope.Room(Sample.weekend)
        val rig = rig(layout)
        rig.sample.editAccount(null) { it.withSlot(room, Card(layout = layout)) }
        runCurrent()

        rig.saves.dropTile("water", EditorScope.Main)
        rig.editor.close()
        runCurrent()

        val content = rig.agent.model.value.me!!.content
        for (scope in listOf(EditorScope.Main, room)) {
            assertEquals(listOf(SavedImage.id, SavedText.id), content.slot(scope)!!.layout!!.detail.map { it.id })
        }
    }

    /** Edits the account as the engine does: a new version moves the widgets with it, a draft merges over what was written since. */
    private class Rebinding(private val sample: SampleAgent) : Agent by sample {
        private val before = TileProgram(code = "reads the phone")
        private val after = TileProgram(code = "needs a shell")
        private val rebinding = TileRebinding("water", StoredTile.Old(after), TileReads.SHELL, Computer, Computer)
        private var placed = false

        override val customTiles = object : CustomTiles by sample.customTiles {
            override suspend fun placeTile(look: TileLook, approvedLines: List<String>): ElementRef {
                placed = true
                sample.editAccount(null) {
                    val next = it.writtenToSets("water", StoredTile.Old(before), StoredTile.Old(after)).copy(tiles = it.tiles + ("water" to after))
                    rebinding.onEveryCard(next)
                }
                return ElementRef(element = TILE_PREFIX + "water", device = Computer)
            }

            override fun rebinding(tile: String) = rebinding.takeIf { placed && tile == "water" }
        }

        override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) =
            sample.editAccount(null) { newest -> if (basedOn == null) edit(newest) else mergeContent(basedOn, edit(basedOn), newest) }

        suspend fun holdsWaterOnThePhone(room: EditorScope) {
            val card = Card(layout = Layout(detail = listOf(Water.copy(scene = SceneTile(ref = Water.scene!!.ref!!.copy(device = Phone))))))
            sample.editAccount(null) {
                it.copy(
                    devices = listOf(
                        Device(device_id = Phone, kind = DeviceKind.DEVICE_KIND_PHONE),
                        Device(device_id = Computer, kind = DeviceKind.DEVICE_KIND_DESKTOP),
                    ),
                    tiles = mapOf("water" to before),
                    main_card = card,
                    saved_cards = mapOf("plain" to SavedCard(name = "Plain", layout = Layout(detail = listOf(SavedText)))),
                ).withSlot(room, card)
            }
        }

        fun water(scope: EditorScope): Widget = sample.model.value.me!!.content.slot(scope)!!.layout!!.detail.single()

        fun putNewVersion(editor: EditorState) =
            editor.cardTiles.putVersion(TileLook("water", version = 1, size = TileSize(2, 1), state = null, setup = TileSetup(emptyMap())))
    }

    @Test
    fun aRoomDraftThatRestyledTheWidgetKeepsTheNewDevice() = runTestOnMain {
        val room = EditorScope.Room(Sample.weekend)
        val agent = Rebinding(SampleAgent(DemoClock()))
        agent.holdsWaterOnThePhone(room)
        val editor = closing(EditorState(agent, emptyList(), Sample.weekend, closing(EditorSaves(agent))))
        runCurrent()

        editor.changeDetail(0) { it.copy(label = "Mine") }
        runCurrent()
        agent.putNewVersion(editor)
        runCurrent()
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals("Mine", agent.water(room).label)
        assertEquals(Computer, agent.water(room).scene!!.ref!!.device)
    }

    @Test
    fun undoAfterAVersionChangeBringsBackNoDeviceThatCannotDraw() = runTestOnMain {
        val agent = Rebinding(SampleAgent(DemoClock()))
        agent.holdsWaterOnThePhone(EditorScope.Room(Sample.weekend))
        val editor = closing(EditorState(agent, emptyList(), null, closing(EditorSaves(agent))))
        runCurrent()

        assertTrue(editor.useCard("plain", "Mine"))
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        agent.putNewVersion(editor)
        runCurrent()
        editor.undo()
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(Computer, agent.water(EditorScope.Main).scene!!.ref!!.device)
    }

    @Test
    fun aRefusedRemovalFromARoomNeverOpenedIsAnnounced() = runTestOnMain {
        val room = EditorScope.Room(Sample.weekend)
        val rig = rig()
        rig.sample.editAccount(null) { it.withSlot(room, Card(layout = Layout(detail = listOf(Water)))) }
        runCurrent()
        rig.agent.hold()

        rig.saves.dropTile("water", EditorScope.Main)
        runCurrent()
        rig.agent.failHeld(ClientError.Limit("too_large", null))
        runCurrent()

        assertEquals(listOf<EditorScope>(room), rig.reverted)
        assertTrue(rig.reverts.single().inEditor)
    }

    @Test
    fun aRemovedOwnTileBroughtBackByASetOnAnotherDeviceOutlivesTheNextEditHere() = runTestOnMain {
        val card = Layout(detail = listOf(SavedImage, SavedText, Water))
        val rig = rig(card)
        rig.sample.editAccount(null) {
            val program = TileProgram(code = "water")
            val kept = SavedCard(name = "Kept", layout = card, tiles = mapOf("water" to program))
            it.copy(tiles = mapOf("water" to program), saved_cards = mapOf("kept" to kept))
        }
        runCurrent()
        rig.editor.cardTiles.remove("water")
        pause()
        assertEquals(listOf(SavedImage.id, SavedText.id), rig.saved().detail.map { it.id })
        val computer = closing(EditorState(rig.sample, emptyList(), null, closing(EditorSaves(rig.sample))))
        runCurrent()
        assertTrue(computer.useCard("kept", "Mine"))
        pause()
        assertEquals(card.detail.map { it.id }, rig.saved().detail.map { it.id })

        rig.editor.label("Later")
        pause()

        assertEquals("Later", rig.saved().detail[1].label)
        assertEquals(card.detail.map { it.id }, rig.saved().detail.map { it.id })
    }

    @Test
    fun aRemovedOwnTileStaysOffWhileTheModelStillShowsItsProgram() = runTestOnMain {
        val card = Layout(detail = listOf(SavedImage, SavedText, Water))
        val sample = SampleAgent(DemoClock())
        sample.setLayout(detail = card.detail)
        sample.editAccount(null) { it.copy(tiles = mapOf("water" to TileProgram(code = "water"))) }
        val late = MutableStateFlow(sample.model.value)
        val agent = object : Agent by sample {
            override val model = late
        }
        val editor = closing(EditorState(agent, emptyList(), null, closing(EditorSaves(agent))))
        runCurrent()

        editor.cardTiles.remove("water")
        editor.saves.edit(EditorScope.Main, card)
        pause()
        assertEquals(listOf(SavedImage.id, SavedText.id), sample.layout().detail.map { it.id })

        late.value = sample.model.value
        runCurrent()
        editor.saves.edit(EditorScope.Main, card)
        pause()
        assertEquals(listOf(SavedImage.id, SavedText.id), sample.layout().detail.map { it.id })
    }

    @Test
    fun aFailedDropDoesNotBringBackARemovedOwnTile() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedImage, SavedText, Water)))
        rig.editor.changeDetail(1) { it.copy(text = TextTile(text = "")) }
        val write = CompletableDeferred<Unit>()
        assertNotNull(rig.saves.placeOwn(EditorScope.Main, "dropped", write, col = 2))

        rig.saves.dropTile("water", EditorScope.Main)
        write.completeExceptionally(ClientError.Offline)
        runCurrent()

        assertEquals(listOf(SavedImage.id, SavedText.id), rig.saved().detail.map { it.id })
    }

    @Test
    fun aRefusalOnTheMainCardShownAfterItsRoomWasLeftIsNotAnnounced() = runTestOnMain {
        val rig = rig(room = true)
        rig.sample.leave(Sample.weekend)
        runCurrent()
        assertEquals(EditorScope.Main, rig.editor.ui.scope)
        rig.agent.hold()

        rig.editor.label("Too large")
        pause()
        rig.agent.failHeld(ClientError.Limit("too_large", null))
        runCurrent()

        assertEquals(ClientError.Limit("too_large", null), rig.editor.ui.refusal)
        assertTrue(rig.reverted.isEmpty())
    }

    @Test
    fun aCardHeldByARefusedCommandIsAnnouncedOnce() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.addCommandTile()
        rig.editor.select(EditorScope.Room(Sample.friends))
        runCurrent()
        rig.agent.failConfig(ClientError.Failed("disk_full"))
        runCurrent()
        assertEquals(listOf<EditorScope>(EditorScope.Main), rig.reverted)
        rig.saves.consumed(rig.reverts.single())

        rig.editor.label("Room")
        pause()

        assertTrue(rig.reverted.isEmpty())
    }

    @Test
    fun switchingScopeFlushesThePendingEdit() = runTestOnMain {
        val rig = rig()
        rig.editor.label("Main")
        rig.editor.select(EditorScope.Room(Sample.friends))
        runCurrent()
        assertEquals("Main", rig.saved().detail[1].label)
        assertEquals(1, rig.agent.started)
    }

    @Test
    fun aCommandOnlyEditIsDoneOnlyAfterTheDiskWrite() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 5))))
        pause()
        assertEquals(1, rig.agent.configStarted)
        assertEquals(0, rig.agent.configLanded)
        assertEquals("echo", rig.agent.model.value.config.commands.single().command)
        assertTrue(rig.editor.saves.working)
        rig.agent.releaseConfig()
        runCurrent()
        assertEquals(1, rig.agent.configLanded)
        assertFalse(rig.editor.saves.working)
    }

    private fun Rig.addCommandTile() {
        editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 5))))
        editor.editBy { it.copy(row = listOf(WireWidget(measure = MeasureTile(ref = ElementRef(element = commandRef("say")))).at(0, 0))) }
    }

    @Test
    fun aTileForANewCommandIsSavedAfterTheCommand() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.addCommandTile()
        pause()
        assertEquals(0, rig.agent.started)
        rig.agent.releaseConfig()
        runCurrent()
        assertEquals(1, rig.agent.configLanded)
        assertEquals(1, rig.agent.started)
        assertEquals(commandRef("say"), rig.saved().row.single().measure!!.ref!!.element)
    }

    @Test
    fun aFailedCommandWriteKeepsTheTilePending() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.addCommandTile()
        pause()
        rig.agent.failConfig(ClientError.Failed("disk_full"))
        runCurrent()
        assertEquals(0, rig.agent.started)
        assertTrue(rig.saved().row.isEmpty())
        assertEquals(1, rig.editor.ui.layout.row.size)
        assertTrue(rig.editor.saves.working)
        assertEquals(ClientError.Failed("disk_full"), rig.editor.ui.refusal)
    }

    @Test
    fun aTileIsNotLostAfterItsRefusedCommandIsCorrected() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.addCommandTile()
        pause()
        rig.agent.failConfig(ClientError.Failed("disk_full"))
        runCurrent()
        rig.editor.submit(EditorEdit.CommandChange(rig.editor.ui.commands.single().copy(command = "echo fixed")))
        pause()
        assertNull(rig.editor.ui.refusal)
        rig.editor.leave()
        runCurrent()
        assertEquals(commandRef("say"), rig.saved().row.single().measure!!.ref!!.element)
    }

    @Test
    fun aTooLargeEditShowsTheReasonAndStaysHeld() = runTestOnMain {
        val rig = rig()
        val before = rig.saved()
        rig.agent.hold()
        rig.editor.label("Too large")
        pause()
        rig.agent.failHeld(ClientError.Limit("too_large", null))
        runCurrent()
        assertEquals("Too large", rig.editor.ui.layout.detail[1].label)
        assertEquals(before, rig.saved())
        assertEquals(ClientError.Limit("too_large", null), rig.editor.ui.refusal)
        assertTrue(rig.reverted.isEmpty())
        pause()
        assertEquals(1, rig.agent.started)
        rig.editor.label("Smaller")
        pause()
        assertEquals("Smaller", rig.saved().detail[1].label)
        assertNull(rig.editor.ui.refusal)
    }

    @Test
    fun applyingASetInsideTheSaveWindowIsNotOverwrittenByTheFlush() = runTestOnMain {
        val rig = rig()
        rig.editor.label("Held")
        rig.editor.applySet("coder")
        runCurrent()
        val applied = rig.editor.sets.first { it.id == "coder" }.layout
        pause()
        assertEquals(applied.withoutIds(), rig.saved().withoutIds())
        assertEquals(1, rig.agent.started)
    }

    @Test
    fun usingTheMainCardInsideTheSaveWindowDoesNotRecreateTheRoomCard() = runTestOnMain {
        val rig = rig(room = true)
        rig.editor.editBy { it.copy(row = emptyList()) }
        rig.editor.useMainCard()
        runCurrent()
        pause()
        assertNull(rig.agent.model.value.me!!.content.slot(EditorScope.Room(Sample.weekend)))
        assertEquals(rig.saved(), rig.editor.ui.layout)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun undoingASetInsideTheSaveWindowWritesOnlyTheRestoredCard() = runTestOnMain {
        val rig = rig()
        rig.editor.applySet("coder")
        runCurrent()
        rig.editor.undo()
        runCurrent()
        pause()
        assertEquals(Layout(detail = listOf(SavedImage, SavedText)), rig.saved())
        assertEquals(2, rig.agent.started)
    }

    @Test
    fun undoingASetDoesNotBringBackAnOwnTileRemovedAfterIt() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedImage, SavedText, Water)))
        rig.editor.applySet("coder")
        runCurrent()

        rig.editor.cardTiles.remove("water")
        runCurrent()
        rig.editor.undo()
        runCurrent()
        pause()

        assertEquals(Layout(detail = listOf(SavedImage, SavedText)), rig.saved())
    }

    @Test
    fun undoingAPushOutDoesNotBringBackAnOwnTileRemovedAfterIt() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedImage, SavedText, Water)))
        val before = rig.editor.ui.layout
        val pushed = before.copy(detail = before.detail.take(1))
        rig.editor.submit(EditorEdit.Tiles(before, pushed))

        rig.editor.cardTiles.remove("water")
        rig.editor.submit(EditorEdit.Tiles(pushed, before))
        pause()

        assertEquals(Layout(detail = listOf(SavedImage, SavedText)), rig.saved())
    }

    @Test
    fun aRemovedOwnTileThatIsWrittenAgainStaysOnTheCard() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedImage, SavedText, Water)))
        val before = rig.editor.ui.layout
        rig.editor.cardTiles.remove("water")

        rig.saves.tileWritten("water")
        rig.editor.submit(EditorEdit.Tiles(rig.editor.ui.layout, before))
        pause()

        assertEquals(before, rig.saved())
    }

    @Test
    fun undoingAPushOutInsideTheSaveWindowRestoresTheTiles() = runTestOnMain {
        val rig = rig()
        val before = rig.editor.ui.layout
        rig.editor.submit(EditorEdit.Tiles(before, before.copy(detail = before.detail.take(1))))
        rig.editor.submit(EditorEdit.Tiles(rig.editor.ui.layout, before))
        pause()
        assertEquals(before, rig.saved())
        assertEquals(0, rig.agent.started)
    }

    @Test
    fun anEditAfterTheEditorShowedTheOtherVersionIsSavedWithNoNotice() = runTestOnMain {
        val rig = rig()
        rig.sample.updateLayout { it.copy(row = listOf(Clock1.copy(id = "remoteclock"))) }
        runCurrent()
        rig.editor.label("On the new version")
        pause()
        assertEquals(listOf(Clock1.copy(id = "remoteclock")), rig.saved().row)
        assertEquals("On the new version", rig.saved().detail[1].label)
        assertEquals(emptyList(), rig.saves.events)
    }

    @Test
    fun aTileKeepsItsIdThroughMoveCarryAndDeleteOfANeighbour() = runTestOnMain {
        val rig = rig()
        val editor = rig.editor
        val id = editor.ui.layout.detail[1].id
        assertTrue(id.isNotEmpty())
        editor.editBy { it.copy(detail = it.detail.moved(1, 2, 0, GridKind.DETAIL)!!) }
        assertEquals(id, editor.ui.layout.detail[1].id)
        val before = editor.ui.layout
        val carried = before.detail.carriedAcross(1, before.row, SavedText.gridPlace, GridKind.DETAIL, GridKind.ROW)!!
        editor.edit(before, before.copy(row = carried.target, detail = carried.source))
        assertEquals(id, editor.ui.layout.row.single().id)
        editor.editBy { it.copy(detail = emptyList()) }
        assertEquals(id, editor.ui.layout.row.single().id)
        pause()
        assertEquals(editor.ui.layout, rig.saved())
    }

    @Test
    fun anImageTileWithAnHttpLinkIsNotPublished() = runTestOnMain {
        val rig = rig()
        rig.editor.link("http://example.com/broken")
        pause()
        assertEquals(SavedImage, rig.saved().detail.first())
        assertEquals(listOf(Problem.IMAGE_URL), rig.editor.ui.problems.map { it.problem })
        assertEquals(rig.editor.ui.layout.detail.first().id, rig.editor.ui.problems.single().key)
        assertEquals(0, rig.agent.started)
    }

    @Test
    fun aCommandWithZeroIntervalIsNotSaved() = runTestOnMain {
        val rig = rig()
        val before = rig.agent.commands()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 0))))
        pause()
        assertEquals(before, rig.agent.commands())
        assertEquals(0, rig.agent.configStarted)
        assertTrue(rig.editor.ui.problems.any { it.problem == Problem.COMMAND })
        assertEquals(0, rig.editor.ui.commands.single().interval_s)
    }

    @Test
    fun fixingTheLinkPublishesTheHeldEdit() = runTestOnMain {
        val rig = rig()
        rig.editor.link("http://example.com/broken")
        pause()
        rig.editor.link("https://example.com/fixed")
        pause()
        assertEquals("https://example.com/fixed", rig.saved().detail.first().image!!.url)
        assertTrue(rig.editor.ui.problems.isEmpty())
        assertEquals(1, rig.agent.started)
    }

    @Test
    fun aProblemAlreadyInTheCardDoesNotBlockAMove() = runTestOnMain {
        val image = SavedImage.copy(image = ImageTile(url = "http://example.com/old"))
        val rig = rig(Layout(detail = listOf(image, SavedText)))
        rig.editor.editBy { it.copy(detail = it.detail.moved(1, 2, 0, GridKind.DETAIL)!!) }
        pause()
        assertEquals(2, rig.saved().detail[1].place!!.col)
        assertEquals(image, rig.saved().detail.first())
        assertTrue(rig.editor.ui.problems.isEmpty())
    }

    @Test
    fun aBlankTextTileAlreadyInTheCardDoesNotBlockSaving() = runTestOnMain {
        val blank = SavedText.copy(text = TextTile(text = ""))
        val rig = rig(Layout(detail = listOf(SavedImage, blank)))
        rig.editor.label("A label")
        pause()
        assertEquals("A label", rig.saved().detail[1].label)
        assertTrue(rig.editor.ui.problems.isEmpty())
    }

    @Test
    fun aMalformedChessUserIsNotSaved() = runTestOnMain {
        val rig = rig()
        val before = rig.agent.model.value.me!!.content.settings?.chess_user
        rig.editor.submit(EditorEdit.ChessUser("bad user!"))
        pause()
        assertEquals(before, rig.agent.model.value.me!!.content.settings?.chess_user)
        assertEquals("bad user!", rig.editor.ui.chessUser)
        assertTrue(rig.editor.ui.problems.any { it.problem == Problem.CHESS_USER })
    }

    @Test
    fun undoingASetAfterAnInvalidLinkNeverWritesTheLink() = runTestOnMain {
        val rig = rig()
        rig.editor.label("Valid held edit")
        rig.editor.link("http://example.com/broken")
        rig.editor.applySet("coder")
        runCurrent()
        rig.editor.undo()
        runCurrent()
        pause()
        assertEquals(SavedImage, rig.saved().detail.first())
        assertEquals("Valid held edit", rig.saved().detail[1].label)
        assertTrue(rig.agent.written.all { it.main_card?.layout?.problems(emptyList(), "")?.isEmpty() != false })
    }

    @Test
    fun leavingARoomOnTheMainCardWithOnlyABrokenLinkKeepsItOnTheMainCard() = runTestOnMain {
        val rig = rig(room = true)
        rig.editor.useMainCard()
        pause()
        rig.editor.link("http://example.com/broken")
        rig.editor.leave()
        runCurrent()
        pause()
        assertNull(rig.agent.model.value.me!!.content.slot(EditorScope.Room(Sample.weekend)))
        assertEquals(listOf<EditorScope>(EditorScope.Room(Sample.weekend)), rig.reverted)
    }

    @Test
    fun leavingWithABrokenLinkSavesTheCardWithTheTileReverted() = runTestOnMain {
        val rig = rig()
        rig.editor.link("http://example.com/broken")
        rig.editor.label("Keep this")
        rig.editor.leave()
        runCurrent()
        assertEquals(SavedImage, rig.saved().detail.first())
        assertEquals("Keep this", rig.saved().detail[1].label)
        assertEquals(listOf<EditorScope>(EditorScope.Main), rig.reverted)
    }

    @Test
    fun aNewTileWithABrokenLinkIsDroppedOnExit() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedText)))
        rig.editor.editBy { it.copy(detail = it.detail + SavedImage.copy(image = ImageTile(url = "http://bad"))) }
        rig.editor.leave()
        runCurrent()
        assertEquals(listOf(SavedText), rig.saved().detail)
        assertEquals(listOf<EditorScope>(EditorScope.Main), rig.reverted)
    }

    @Test
    fun deletingAValidTileBeforeAnInvalidOneRevertsOnlyTheInvalidOne() = runTestOnMain {
        val rig = rig(Layout(detail = listOf(SavedText, SavedImage)))
        val editor = rig.editor
        val broken = SavedImage.copy(image = ImageTile(url = "http://bad"))
        editor.submit(EditorEdit.TileChange(GridKind.DETAIL, editor.ui.layout.detail[1].id, broken))
        editor.submit(EditorEdit.Tiles(editor.ui.layout, editor.ui.layout.copy(detail = editor.ui.layout.detail.drop(1))))
        editor.leave()
        runCurrent()
        assertEquals(listOf(SavedImage), rig.saved().detail)
    }

    @Test
    fun theNoticeOffersTheWayBackToTheEditor() {
        val sample = SampleAgent(DemoClock())
        runBlocking { sample.setLayout(detail = listOf(SavedImage, SavedText)) }
        val noticeText = runBlocking { getString(Res.string.card_editor_changes_not_saved) }
        val openText = runBlocking { getString(Res.string.card_editor_return) }
        val target = EditorScope.Room(Sample.friends)
        var reopened: EditorState? = null
        lateinit var editor: EditorState
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                val saves = remember { closing(EditorSaves(sample)) }
                editor = remember { closing(EditorState(sample, emptyList(), Sample.friends, saves)) }
                TileTime(Instant.parse("2026-11-29T00:00:00Z"), LocalRunner provides runner) {
                    EditorSavingNotice(saves) { room ->
                        saves.reopen(room)
                        reopened = closing(EditorState(sample, emptyList(), (room as EditorScope.Room).room))
                    }
                    MaterialTheme { Box { NoticeHost(runner.notices) } }
                }
            }
            mainClock.autoAdvance = false
            runOnIdle {
                editor.link("http://bad")
                editor.close()
            }
            mainClock.advanceTimeBy(500)
            onNodeWithText(noticeText).assertExists()
            onNodeWithText(openText).performClick()
            waitForIdle()
            assertEquals(target, assertNotNull(reopened).ui.scope)
            assertEquals(SavedImage, assertNotNull(reopened).ui.layout.detail.first())
        }
    }

    @Test
    fun editingWhileASaveIsInFlightKeepsTheLaterCharactersWithoutAConflict() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.label("a")
        pause()
        rig.editor.label("abc")
        pause()
        assertEquals(1, rig.agent.started)
        rig.agent.release()
        runCurrent()
        assertEquals(2, rig.agent.started)
        assertEquals(1, rig.agent.mostOpen)
        assertEquals("abc", rig.saved().detail[1].label)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun anOfflineDeviceThatHasNeverSyncedKeepsTheEditUntilItCanBeSaved() = runTestOnMain {
        val rig = rig()
        rig.agent.synced = false
        rig.agent.offline = true
        rig.editor.label("Waiting for the first sync")
        pause()
        assertEquals(ClientError.Offline, rig.editor.ui.refusal)
        assertEquals("Waiting for the first sync", rig.editor.ui.layout.detail[1].label)
        assertEquals("", rig.saved().detail[1].label)
        rig.agent.synced = true
        rig.agent.offline = false
        rig.editor.label("Now synced")
        pause()
        assertEquals("Now synced", rig.saved().detail[1].label)
    }

    @Test
    fun leavingOfflineAfterASyncHandsTheEditToTheCore() = runTestOnMain {
        val rig = rig()
        rig.agent.offline = true
        rig.editor.label("Saved offline")
        rig.editor.close()
        runCurrent()
        assertEquals("Saved offline", rig.saved().detail[1].label)
        assertTrue(rig.agent.model.value.pending.any { it.target == app.fresence.model.PendingTarget.Account })
        rig.agent.offline = false
        runCurrent()
        val reopened = closing(EditorState(rig.agent, emptyList(), null, rig.saves))
        assertEquals(rig.saved(), reopened.ui.layout)
        assertTrue(rig.agent.model.value.pending.isEmpty())
    }

    @Test
    fun aTileIdSurvivesASuccessfulSave() = runTestOnMain {
        val rig = rig()
        val ids = rig.editor.ui.layout.ids
        rig.editor.label("Saved")
        pause()
        assertEquals(ids, rig.editor.ui.layout.ids)
        assertEquals(ids, rig.saved().ids)
    }

    @Test
    fun undoDoesNotPublishAProblemThatWasOnlyInTheOldCard() = runTestOnMain {
        val broken = SavedImage.copy(image = ImageTile(url = "http://old"))
        val rig = rig(Layout(detail = listOf(broken, SavedText)))
        rig.editor.applySet("coder")
        runCurrent()
        val set = rig.saved()
        rig.editor.undo()
        pause()
        assertEquals(set, rig.saved())
        assertEquals("http://old", rig.editor.ui.layout.detail.first().image!!.url)
        assertTrue(rig.editor.ui.problems.any { it.problem == Problem.IMAGE_URL })
    }

    @Test
    fun anUnrelatedLayoutDoesNotWaitForACommandWrite() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 5))))
        rig.editor.label("Independent")
        pause()
        assertEquals("Independent", rig.saved().detail[1].label)
        assertEquals(0, rig.agent.configLanded)
        rig.agent.releaseConfig()
        runCurrent()
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun aNoticeActionReturnsToTheRevertedScopeInTheRetainedEditor() = runTestOnMain {
        val rig = rig()
        val room = EditorScope.Room(Sample.friends)
        rig.editor.select(room)
        rig.editor.link("http://broken")
        rig.editor.select(EditorScope.Main)
        runCurrent()
        rig.saves.reopen(rig.reverted.single())
        runCurrent()
        assertEquals(room, rig.editor.ui.scope)
        assertEquals(SavedImage, rig.editor.ui.layout.detail.first())
    }

    @Test
    fun aScopeSwitchOffersToGoBackAndAnExitToOpenTheEditor() = runTestOnMain {
        val rig = rig()
        rig.editor.select(EditorScope.Room(Sample.friends))
        rig.editor.link("http://broken")
        rig.editor.select(EditorScope.Main)
        runCurrent()
        val switched = rig.reverts.single()
        rig.editor.link("http://broken")
        rig.editor.leave()
        runCurrent()
        assertEquals(listOf(true, false), listOf(switched.inEditor, rig.reverts.single().inEditor))
    }

    @Test
    fun aLinkBackgroundWithAnEmptyFieldShowsNoErrorAndIsDroppedOnExitWithoutTheNotice() = runTestOnMain {
        val rig = rig()
        rig.editor.changeDetail(1) { it.copy(background = Background(url = "")) }
        rig.editor.label("Keep this")
        pause()
        assertEquals(emptyList(), rig.editor.ui.problems)
        rig.editor.leave()
        runCurrent()
        assertNull(rig.saved().detail[1].background)
        assertEquals("Keep this", rig.saved().detail[1].label)
        assertEquals(emptyList(), rig.reverted)
    }

    @Test
    fun leavingWithAnInvalidCommandFollowsLaterConfigChanges() = runTestOnMain {
        val rig = rig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 0))))
        rig.editor.leave()
        runCurrent()
        val commands = listOf(Command(id = "later", command = "date", interval_s = 5))
        rig.sample.setCommands(commands)
        runCurrent()
        assertEquals(commands, rig.editor.ui.commands)
        assertFalse(rig.editor.saves.working)
    }
}
