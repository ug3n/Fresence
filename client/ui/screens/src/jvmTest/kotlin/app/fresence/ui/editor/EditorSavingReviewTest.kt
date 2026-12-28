package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.ElementRef
import fresence.content.v1.ImageTile
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.WeatherPlace
import fresence.local.v1.Command
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorSavingReviewTest : MainClockTest() {
    private class Rig(val sample: SampleAgent, val agent: HeldAgent, val saves: EditorSaves, val editor: EditorState)

    private suspend fun TestScope.rig(layout: Layout = Layout(detail = listOf(SavedImage, SavedText))): Rig {
        val sample = SampleAgent(DemoClock())
        sample.setLayout(row = layout.row, detail = layout.detail)
        val agent = HeldAgent(sample)
        val saves = closing(EditorSaves(agent))
        val editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        return Rig(sample, agent, saves, editor)
    }

    private fun TestScope.pause() {
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
    }

    private fun EditorState.label(text: String) = changeDetail(1) { it.copy(label = text) }

    @Test
    fun aDelayedModelAfterASuccessfulWriteDoesNotDiscardTheNextEdit() = runTestOnMain {
        val sample = SampleAgent(DemoClock())
        sample.setLayout(detail = listOf(SavedImage, SavedText))
        val writes = HeldAgent(sample)
        val delayedModel = MutableStateFlow(writes.model.value)
        val agent = object : Agent by writes {
            override val model = delayedModel
        }
        val saves = closing(EditorSaves(agent))
        val editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        writes.hold()
        editor.label("First")
        pause()
        editor.label("Later")
        writes.release()
        runCurrent()
        // Core.model uses combine/stateIn, so its emission need not precede editAccount's return.
        delayedModel.value = writes.model.value
        runCurrent()
        pause()
        assertEquals("Later", sample.layout().detail[1].label)
    }

    @Test
    fun aDelayedModelAfterAChessWriteDoesNotDiscardTheNextUser() = runTestOnMain {
        val sample = SampleAgent(DemoClock())
        val writes = HeldAgent(sample)
        val delayedModel = MutableStateFlow(writes.model.value)
        val agent = object : Agent by writes {
            override val model = delayedModel
        }
        val saves = closing(EditorSaves(agent))
        val editor = closing(EditorState(agent, emptyList(), null, saves))
        runCurrent()
        writes.hold()
        editor.submit(EditorEdit.ChessUser("first_user"))
        pause()
        editor.submit(EditorEdit.ChessUser("later_user"))
        writes.release()
        runCurrent()
        delayedModel.value = writes.model.value
        runCurrent()
        pause()
        assertEquals("later_user", sample.model.value.me!!.content.settings?.chess_user)
    }

    @Test
    fun aDelayedModelDoesNotLoseUseMainCardWhileARoomSaveFinishes() = runTestOnMain {
        val sample = SampleAgent(DemoClock())
        sample.setLayout(detail = listOf(SavedImage, SavedText))
        val writes = HeldAgent(sample)
        val delayedModel = MutableStateFlow(writes.model.value)
        val agent = object : Agent by writes {
            override val model = delayedModel
        }
        val saves = closing(EditorSaves(agent))
        val editor = closing(EditorState(agent, emptyList(), Sample.friends, saves))
        runCurrent()
        val room = EditorScope.Room(Sample.friends)
        assertNull(sample.model.value.me!!.content.slot(room))
        writes.hold()
        editor.label("Earlier room edit")
        pause()
        editor.useMainCard()
        runCurrent()
        writes.release()
        runCurrent()
        delayedModel.value = writes.model.value
        runCurrent()
        pause()
        assertNull(sample.model.value.me!!.content.slot(room), "The older save must not recreate the removed override")
    }

    @Test
    fun leavingAfterACommandFailureStillSavesAnIndependentChessEdit() = runTestOnMain {
        val rig = rig()
        rig.agent.holdConfig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo", interval_s = 5))))
        pause()
        rig.agent.failConfig(ClientError.Failed("disk_full"))
        runCurrent()
        rig.editor.submit(EditorEdit.ChessUser("valid_user"))
        rig.editor.close()
        runCurrent()
        assertEquals("valid_user", rig.agent.model.value.me!!.content.settings?.chess_user)
    }

    @Test
    fun leavingAfterAChessFailureStillSavesAnIndependentCommandEdit() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.submit(EditorEdit.ChessUser("valid_user"))
        pause()
        rig.agent.failHeld(ClientError.Failed("write_failed"))
        runCurrent()
        val commands = listOf(Command(id = "say", command = "echo", interval_s = 5))
        rig.editor.submit(EditorEdit.Commands(commands))
        rig.editor.close()
        runCurrent()
        assertEquals(commands, rig.agent.commands())
        assertEquals(1, rig.agent.configLanded)
    }

    @Test
    fun leavingWithOneInvalidCommandPreservesTheOtherValidCommandEdit() = runTestOnMain {
        val rig = rig()
        val first = Command(id = "first", command = "echo first", interval_s = 5)
        val second = Command(id = "second", command = "echo second", interval_s = 5)
        rig.sample.setCommands(listOf(first, second))
        runCurrent()
        rig.editor.submit(EditorEdit.CommandChange(first.copy(interval_s = 0)))
        rig.editor.submit(EditorEdit.CommandChange(second.copy(command = "echo changed")))
        rig.editor.leave()
        runCurrent()
        assertEquals(listOf(first, second.copy(command = "echo changed")), rig.agent.commands())
    }

    @Test
    fun leavingWithTwoInvalidCommandsKeepsEachCommandsLastValidEdit() = runTestOnMain {
        val rig = rig()
        val first = Command(id = "first", command = "echo first", interval_s = 5)
        val second = Command(id = "second", command = "echo second", interval_s = 5)
        rig.sample.setCommands(listOf(first, second))
        runCurrent()
        rig.editor.submit(EditorEdit.CommandChange(second.copy(interval_s = 0)))
        val changed = first.copy(command = "echo changed")
        rig.editor.submit(EditorEdit.CommandChange(changed))
        rig.editor.submit(EditorEdit.CommandChange(changed.copy(interval_s = 0)))
        rig.editor.leave()
        runCurrent()
        assertEquals(listOf(changed, second), rig.agent.commands())
    }

    @Test
    fun leavingWithANewInvalidCommandDoesNotPublishItsOrphanTile() = runTestOnMain {
        val rig = rig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "new", command = "echo", interval_s = 0))))
        val tile = WireWidget(measure = MeasureTile(ref = ElementRef(element = commandRef("new"))), id = "newtile").at(0, 0)
        rig.editor.editBy { it.copy(row = listOf(tile)) }
        rig.editor.label("Keep this edit")
        rig.editor.leave()
        runCurrent()
        assertTrue(rig.agent.commands().none { it.id == "new" })
        assertFalse(
            rig.agent.written.any { tile in it.main_card?.layout?.row.orEmpty() },
            "A tile for a new command must not be written when that command was never stored",
        )
        assertEquals("Keep this edit", rig.agent.layout().detail[1].label)
    }

    @Test
    fun fixingANewCommandsIntervalPublishesItsWaitingTile() = runTestOnMain {
        val rig = rig()
        val command = Command(id = "new", command = "echo", interval_s = 0)
        rig.editor.submit(EditorEdit.Commands(listOf(command)))
        val tile = WireWidget(measure = MeasureTile(ref = ElementRef(element = commandRef("new"))), id = "newtile").at(0, 0)
        rig.editor.editBy { it.copy(row = listOf(tile)) }
        pause()
        assertEquals(0, rig.agent.configLanded)
        assertEquals(0, rig.agent.started)
        rig.editor.submit(EditorEdit.CommandChange(command.copy(interval_s = 5)))
        pause()
        assertEquals(1, rig.agent.configLanded)
        assertEquals(listOf(tile), rig.agent.layout().row)
    }

    @Test
    fun deletingANewUnstoredCommandKeepsItsTileOutOfWrites() = runTestOnMain {
        val rig = rig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "new", command = "echo", interval_s = 5))))
        val tile = WireWidget(measure = MeasureTile(ref = ElementRef(element = commandRef("new"))), id = "newtile").at(0, 0)
        rig.editor.editBy { it.copy(row = listOf(tile)) }
        rig.editor.submit(EditorEdit.Commands(emptyList()))
        pause()
        assertTrue(rig.agent.written.none { tile in it.main_card?.layout?.row.orEmpty() })
        rig.editor.leave()
        runCurrent()
        assertTrue(rig.agent.written.none { tile in it.main_card?.layout?.row.orEmpty() })
        assertFalse(rig.saves.working)
    }

    @Test
    fun aSuccessfulFlushDoesNotGiveANewBrokenTileTheDeletedTilesOldProblem() = runTestOnMain {
        val old = SavedImage.copy(image = ImageTile(url = "http://old"))
        val rig = rig(Layout(detail = listOf(old)))
        rig.editor.submit(EditorEdit.TileChange(GridKind.DETAIL, rig.editor.ui.layout.detail[0].id, old.copy(label = "Keep this label")))
        val broken = SavedImage.copy(image = ImageTile(url = "http://new")).at(1, 0)
        rig.editor.editBy { it.copy(detail = it.detail + broken) }
        rig.editor.submit(EditorEdit.Tiles(rig.editor.ui.layout, Layout(detail = rig.editor.ui.layout.detail.drop(1))))
        pause()
        rig.editor.submit(EditorEdit.TileChange(GridKind.DETAIL, rig.editor.ui.layout.detail[0].id, broken.copy(label = "New label")))
        pause()
        assertFalse(
            rig.agent.written.any { content ->
                content.main_card?.layout?.detail.orEmpty().any { it.image?.url == "http://new" }
            },
            "A new invalid image must not inherit a deleted tile's grandfathered problem",
        )
    }

    @Test
    fun aHiddenTileAndVisibleTileKeepTheirIdsWhenTheVisibleTileChanges() = runTestOnMain {
        val hidden = SavedImage.copy(label = "Hidden overlap", id = "hidden")
        val rig = rig(Layout(detail = listOf(SavedImage, hidden, SavedText)))
        val ids = rig.editor.ui.layout.ids
        rig.editor.submit(EditorEdit.TileChange(GridKind.DETAIL, rig.editor.ui.layout.detail[2].id, SavedText.copy(label = "Visible edit")))
        assertEquals(ids, rig.editor.ui.layout.ids)
        pause()
        assertEquals(listOf(SavedImage, hidden, SavedText.copy(label = "Visible edit")), rig.agent.layout().detail)
    }

    @Test
    fun aSetAppliedWhileAnEarlierSaveIsBlockedWinsAfterThatSave() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.label("Earlier")
        pause()
        rig.editor.applySet("coder")
        val applied = rig.editor.ui.layout
        runCurrent()
        rig.agent.release()
        runCurrent()
        pause()
        assertEquals(applied, rig.agent.layout())
        assertEquals(1, rig.agent.mostOpen)
    }

    @Test
    fun useMainCardWhileAnEarlierRoomSaveIsBlockedDoesNotRecreateTheCard() = runTestOnMain {
        val rig = rig()
        val room = EditorScope.Room(Sample.friends)
        rig.editor.select(room)
        rig.agent.hold()
        rig.editor.label("Earlier room edit")
        pause()
        rig.editor.useMainCard()
        runCurrent()
        rig.agent.release()
        runCurrent()
        pause()
        assertNull(rig.agent.model.value.me!!.content.slot(room))
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun ordinaryInvalidInputsStayOutOfWritesThroughSetUndoAndExit() = runTestOnMain {
        val rig = rig()
        rig.editor.changeDetail(0) { SavedImage.copy(image = ImageTile(url = "http://invalid")) }
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "new", command = "echo", interval_s = 0))))
        rig.editor.submit(EditorEdit.ChessUser("bad user!"))
        pause()
        assertEquals(0, rig.agent.started)
        assertEquals(0, rig.agent.configStarted)
        rig.editor.applySet("coder")
        runCurrent()
        rig.editor.undo()
        runCurrent()
        rig.editor.close()
        runCurrent()
        assertTrue(rig.agent.written.all { it.main_card!!.layout!!.problems(emptyList(), "").isEmpty() })
        assertEquals(Layout(detail = listOf(SavedImage, SavedText)), rig.agent.layout())
        assertEquals(0, rig.agent.configStarted)
        assertFalse(rig.agent.model.value.me!!.content.settings?.chess_user == "bad user!")
    }

    private val tooLarge = ClientError.Limit("too_large", null)

    @Test
    fun aRefusedLabelDoesNotTakeTheNewerOneWithItOnExit() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.label("Too large")
        pause()
        rig.editor.label("Fits")

        rig.agent.failHeld(tooLarge)
        runCurrent()
        assertNull(rig.editor.ui.refusal)
        rig.editor.leave()
        runCurrent()

        assertEquals("Fits", rig.sample.layout().detail[1].label)
        assertTrue(rig.saves.events.isEmpty())
    }

    @Test
    fun aRefusedCommandDoesNotBlockTheNewerOne() = runTestOnMain {
        val rig = rig()
        val newer = listOf(Command(id = "say", command = "echo", interval_s = 5))
        rig.agent.holdConfig()
        rig.editor.submit(EditorEdit.Commands(listOf(Command(id = "say", command = "echo long", interval_s = 5))))
        pause()
        rig.editor.submit(EditorEdit.Commands(newer))
        pause()

        rig.agent.failConfig(tooLarge)
        runCurrent()

        assertEquals(newer, rig.sample.model.value.config.commands)
        assertNull(rig.editor.ui.refusal)
    }

    @Test
    fun aRefusedChessUserDoesNotBlockTheNewerOne() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.submit(EditorEdit.ChessUser("first_user"))
        pause()
        rig.editor.submit(EditorEdit.ChessUser("later_user"))

        rig.agent.failHeld(tooLarge)
        runCurrent()
        pause()

        assertEquals("later_user", rig.sample.model.value.me!!.content.settings?.chess_user)
        assertNull(rig.editor.ui.refusal)
    }

    @Test
    fun aRefusedCityDoesNotBlockTheNewerOne() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.saves.pickPlace(WeatherPlace(name = "Oslo"))
        pause()
        rig.saves.pickPlace(WeatherPlace(name = "Bergen"))

        rig.agent.failHeld(tooLarge)
        runCurrent()
        pause()

        assertEquals("Bergen", rig.sample.model.value.me!!.content.settings?.weather_place?.name)
        assertNull(rig.saves.refusal(EditorScope.Main))
    }

    private val friends = EditorScope.Room(Sample.friends)
    private val refused = ClientError.Failed("tile_refused")

    private fun Rig.slot(scope: EditorScope) = agent.model.value.me!!.content.slot(scope)

    private val Rig.shown: Layout get() = editor.ui.layout

    private fun Rig.sent(): List<String> = agent.written.flatMap { it.tileIds() }

    private fun TestScope.drop(rig: Rig, col: Int = 2): CompletableDeferred<Unit> {
        val write = CompletableDeferred<Unit>()
        assertNotNull(rig.saves.placeOwn(rig.editor.ui.scope, DROPPED, write, col))
        runCurrent()
        assertTrue(DROPPED in rig.shown.ids)
        return write
    }

    private fun TestScope.fail(write: CompletableDeferred<Unit>) {
        write.completeExceptionally(refused)
        runCurrent()
    }

    private fun TestScope.succeed(write: CompletableDeferred<Unit>) {
        write.complete(Unit)
        runCurrent()
    }

    private fun TestScope.show(rig: Rig, scope: EditorScope) {
        rig.editor.select(scope)
        runCurrent()
    }

    private fun Rig.remove(id: String) = editor.submit(EditorEdit.Tiles(shown, shown.without(setOf(id))))

    private fun Rig.restore(from: Layout) = editor.submit(EditorEdit.Tiles(from.without(setOf(DROPPED)), from))

    @Test
    fun nothingIsSentWhileATileIsBeingWrittenAndSuccessMovesNothing() = runTestOnMain {
        val rig = rig()
        val write = drop(rig, col = 0)
        rig.editor.label("Edited meanwhile")
        pause()
        assertEquals(0, rig.agent.started)
        assertEquals(emptyList(), rig.editor.ui.problems)
        val shown = rig.shown
        succeed(write)
        assertEquals(shown, rig.shown)
        assertEquals(shown, rig.agent.layout())
        assertEquals(1, rig.agent.started)
        assertFalse(rig.editor.saves.working)
    }

    @Test
    fun aFailedTileWriteReturnsTheNeighboursAndSaysSoUntilTheNextEdit() = runTestOnMain {
        val rig = rig()
        val before = rig.shown
        val write = drop(rig, col = 0)
        assertTrue(rig.shown.detail.first { it.id == SavedImage.id }.place != SavedImage.place)
        pause()
        fail(write)
        pause()
        assertEquals(before, rig.shown)
        assertEquals(refused, rig.editor.ui.refusal)
        assertEquals(emptyList(), rig.saves.events)
        assertEquals(0, rig.agent.started)
        assertFalse(rig.editor.saves.working)
        rig.editor.label("Next")
        runCurrent()
        assertNull(rig.editor.ui.refusal)
    }

    @Test
    fun undoingARemovalAfterAFailedTileWriteBringsNoGhost() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        val dropped = rig.shown
        rig.remove(DROPPED)
        fail(write)
        rig.restore(dropped)
        pause()
        assertFalse(DROPPED in rig.shown.ids)
        assertFalse(DROPPED in rig.sent())
    }

    @Test
    fun undoingASetAfterAFailedTileWriteBringsNoGhost() = runTestOnMain {
        val rig = rig()
        val before = rig.shown
        val write = drop(rig)
        rig.editor.applySet("coder")
        runCurrent()
        fail(write)
        rig.editor.undo()
        runCurrent()
        pause()
        assertEquals(before, rig.shown)
        assertEquals(before, rig.agent.layout())
        assertFalse(DROPPED in rig.sent())
    }

    @Test
    fun aTileStaysOnItsScopeThroughASwitchAndAnExitDuringItsWrite() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        show(rig, friends)
        rig.editor.close()
        runCurrent()
        assertEquals(0, rig.agent.started)
        succeed(write)
        assertTrue(DROPPED in rig.agent.layout().ids)
        assertNull(rig.slot(friends))
        assertEquals(emptyList(), rig.saves.events)
    }

    @Test
    fun aTileWriteThatFailsOffItsScopeIsReportedOnceByTheNotice() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        show(rig, friends)
        fail(write)
        val event = assertIs<EditorEvent.Reverted>(rig.saves.events.single())
        assertEquals<Any>(EditorScope.Main to true, event.scope to event.inEditor)
        assertNull(rig.editor.ui.refusal)
        show(rig, EditorScope.Main)
        assertNull(rig.editor.ui.refusal)
        assertEquals(1, rig.saves.events.size)
    }

    @Test
    fun aTileWriteThatFailsAfterTheExitOffersToOpenTheEditor() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        rig.editor.close()
        fail(write)
        val event = assertIs<EditorEvent.Reverted>(rig.saves.events.single())
        assertFalse(event.inEditor)
    }

    @Test
    fun aTileWriteThatFailsAfterTheScopeIsShownAgainIsSaidInPlace() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        show(rig, friends)
        show(rig, EditorScope.Main)
        fail(write)
        assertEquals(refused, rig.editor.ui.refusal)
        assertEquals(emptyList(), rig.saves.events)
    }

    @Test
    fun aHalfTypedLinkAtTheFailureDoesNotSendTheFailedTile() = runTestOnMain {
        val rig = rig()
        val write = drop(rig)
        rig.editor.label("Kept")
        rig.editor.changeDetail(0) { it.copy(image = ImageTile(url = "http://half")) }
        fail(write)
        pause()
        assertFalse(DROPPED in rig.sent())
        assertEquals("http://half", rig.shown.detail[0].image!!.url)
        assertEquals(SavedImage, rig.agent.layout().detail[0])
        assertEquals("Kept", rig.agent.layout().detail[1].label)
    }

    @Test
    fun aFailedTileWriteLeavesARoomOnTheMainCard() = runTestOnMain {
        val rig = rig()
        show(rig, friends)
        val write = drop(rig, col = 0)
        fail(write)
        pause()
        assertNull(rig.slot(friends))
        assertEquals(0, rig.agent.started)
    }

    @Test
    fun editsThatNetToZeroLeaveARoomOnTheMainCardAfterAFailedTileWrite() = runTestOnMain {
        val rig = rig()
        show(rig, friends)
        val write = drop(rig)
        val dropped = rig.shown
        rig.editor.editBy { it.copy(detail = it.detail.moved(0, 0, 1, GridKind.DETAIL)!!) }
        rig.editor.editBy { it.copy(detail = it.detail.moved(0, 0, 0, GridKind.DETAIL)!!) }
        assertEquals(dropped, rig.shown)
        fail(write)
        pause()
        assertNull(rig.slot(friends))
        assertEquals(0, rig.agent.started)
    }

    @Test
    fun aTileBroughtBackAfterUseMainCardLeavesWithItsFailedWrite() = runTestOnMain {
        val rig = rig()
        show(rig, friends)
        val write = drop(rig)
        val dropped = rig.shown
        rig.remove(DROPPED)
        rig.editor.useMainCard()
        rig.restore(dropped)
        runCurrent()
        assertTrue(DROPPED in rig.shown.ids)
        pause()
        assertEquals(0, rig.agent.started)
        fail(write)
        pause()
        assertFalse(DROPPED in rig.shown.ids)
        assertFalse(DROPPED in rig.sent())
        assertNull(rig.slot(friends))
        rig.restore(dropped)
        pause()
        assertFalse(DROPPED in rig.shown.ids)
        assertFalse(DROPPED in rig.sent())
    }

    @Test
    fun useMainCardDuringATileWriteOutlivesItsFailure() = runTestOnMain {
        val rig = rig()
        show(rig, friends)
        rig.editor.label("Own room card")
        pause()
        assertNotNull(rig.slot(friends))
        val write = drop(rig)
        rig.editor.useMainCard()
        fail(write)
        pause()
        assertNull(rig.slot(friends))
        assertEquals(rig.agent.layout(), rig.shown)
    }

    @Test
    fun aCardWriteThatLandsDuringATileWriteKeepsTheTilePending() = runTestOnMain {
        val rig = rig()
        rig.agent.hold()
        rig.editor.label("Earlier")
        pause()
        val write = drop(rig)
        rig.remove(DROPPED)
        rig.agent.release()
        runCurrent()
        fail(write)
        assertEquals(refused, rig.editor.ui.refusal)
    }

    @Test
    fun aTileDroppedAgainWithAFailedIdStaysOnTheCard() = runTestOnMain {
        val rig = rig()
        fail(drop(rig))
        val again = drop(rig)
        rig.editor.label("Next")
        runCurrent()
        assertTrue(DROPPED in rig.shown.ids)
        succeed(again)
        assertTrue(DROPPED in rig.agent.layout().ids)
    }
}

private fun AccountContent.tileIds(): List<String> = (listOfNotNull(main_card) + room_cards.values).flatMap { it.layout?.ids.orEmpty() }

private const val DROPPED = "droppedtile"
