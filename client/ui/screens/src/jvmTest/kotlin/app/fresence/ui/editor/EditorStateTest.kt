package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.withGridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.CropRect
import app.fresence.model.RoomId
import app.fresence.model.avatarIn
import app.fresence.model.cardFor
import app.fresence.model.ownAvatar
import app.fresence.model.resolveCard
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.model.IncognitoChoice
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.status.StatusState
import fresence.content.v1.Card
import fresence.content.v1.Layout
import fresence.content.v1.PersonSettings
import fresence.content.v1.WeatherPlace
import fresence.local.v1.Command
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.datetime.TimeZone
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val SOURCES = listOf("battery", "cpu")
private const val STARTER_PACKS_DEADLINE_MS = 10_000L
private const val STARTER_PACKS_POLL_MS = 10L
private const val SAMPLED_DISPATCHES = 50

class EditorStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.state(start: RoomId?) = closing(EditorState(agent, SOURCES, start)).also { runCurrent() }

    private val gallery = object : PhotoSources {
        override val sources = listOf(PhotoSource.GALLERY)
        override suspend fun pick(source: PhotoSource) = "portrait.jpg"
    }

    private val content get() = agent.model.value.me!!.content

    private fun shownIn(room: RoomId): Layout? = cardFor(content, room).layout

    private fun Layout.dropRowTile() = copy(row = row.drop(1))

    private fun tile(id: String, col: Int, cols: Int = 1, rows: Int = 1) =
        newTile(WidgetKind.MEASURE, id)!!.copy(id = id).withGridPlace(Place(col = col, cols = cols, row = 0, rows = rows))

    private fun TestScope.twoTiles() = state(Sample.friends).also { editor -> editor.editBy { Layout(detail = listOf(tile("cpu", 0), tile("ram", 1))) } }

    private fun EditorState.editing() =
        CardEditing(ui.layout.fitted(), emptyList(), "", GridKind.DETAIL, EditorSelection(GridKind.DETAIL) {}, ::submit) { null }

    private fun EditorState.relabel() = editBy { card -> card.copy(detail = card.detail.map { it.copy(label = "edited") }) }

    private fun EditorState.detailTile(id: String) = ui.layout.detail.first { it.id == id }

    @Test
    fun undoOfAStretchKeepsWhatWasEditedSince() = runTestOnMain {
        val editor = twoTiles()

        editor.editing().pushOut(GridKind.DETAIL, listOf(tile("cpu", 0, cols = 2)), PushOutOffer(PushedOut(1)))
        editor.relabel()
        editor.undo()

        assertEquals("edited", editor.detailTile("cpu").label)
        assertEquals(tile("cpu", 0).place, editor.detailTile("cpu").place)
        assertEquals(tile("ram", 1).place, editor.detailTile("ram").place)
    }

    @Test
    fun undoOfAMoveStillWorksAfterTheTileWasRelabelled() = runTestOnMain {
        val editor = twoTiles()

        editor.editing().placeTiles(GridKind.DETAIL, listOf(tile("cpu", 3), tile("ram", 1)))
        editor.relabel()
        assertNotNull(editor.pill)
        editor.undo()

        assertEquals(tile("cpu", 0).place, editor.detailTile("cpu").place)
        assertEquals("edited", editor.detailTile("cpu").label)
    }

    @Test
    fun aSetUsedAfterARemovalTakesThePillsPlace() = runTestOnMain {
        val editor = twoTiles()

        editor.editing().remove(GridKind.DETAIL, 1)
        val removed = editor.ui.layout
        assertNotNull(editor.pill)
        editor.applySet("coder")
        runCurrent()
        assertNull(editor.pill)
        editor.undo()
        runCurrent()

        assertEquals(removed, editor.ui.layout)
    }

    @Test
    fun aRemovedTileWithNoRoomLeftSaysSo() = runTestOnMain {
        val editor = twoTiles()

        editor.editing().remove(GridKind.DETAIL, 1)
        editor.editBy { it.copy(detail = listOf(tile("cpu", 0, cols = GRID_COLUMNS, rows = GridKind.DETAIL.rows))) }
        val full = editor.ui.layout
        assertNotNull(editor.pill)
        editor.undo()

        assertTrue(editor.ui.tilesLeftOut)
        assertNull(editor.pill)
        assertEquals(full, editor.ui.layout)
    }

    @Test
    fun aLeftEditorComesBackWithNoOldPill() = runTestOnMain {
        val editor = twoTiles()

        editor.editing().remove(GridKind.DETAIL, 1)
        val removed = editor.ui.layout
        assertNotNull(editor.pill)
        editor.leave()
        runCurrent()

        assertNull(editor.pill)
        editor.undo()
        assertEquals(removed, editor.ui.layout)
    }

    private fun coffeeLook(version: Int) = TileLook("coffee", version, TileSize(2, 2), state = null, setup = TileSetup())

    private fun coffeeOnCard() = agent.customTiles.view.value.tiles.first { it.id == "coffee" }.onCard

    private suspend fun TestScope.newestCoffeePut(): EditorState {
        agent.customTiles.placeTile(coffeeLook(version = 1), approvedLines = emptyList())
        val editor = state(null)
        val put = assertNotNull(editor.cardTiles.putNewest("coffee"))
        editor.submit(EditorEdit.Version(put))
        runCurrent()
        assertEquals(2, coffeeOnCard())
        assertNotNull(editor.pill)
        return editor
    }

    @Test
    fun undoOfANewVersionPutsTheOneBeforeBack() = runTestOnMain {
        val editor = newestCoffeePut()

        editor.undo()
        runCurrent()

        assertEquals(1, coffeeOnCard())
    }

    @Test
    fun undoOfAVersionKeepsANewerOnePutSince() = runTestOnMain {
        val editor = newestCoffeePut()

        agent.customTiles.pasteTile("coffee", "tile({})")
        agent.customTiles.placeTile(coffeeLook(version = 3), approvedLines = emptyList())
        runCurrent()
        assertNull(editor.pill)
        editor.undo()
        runCurrent()

        assertEquals(3, coffeeOnCard())
    }

    @Test
    fun noUndoOfAVersionIsOfferedOnceItsTileLeftTheAccount() = runTestOnMain {
        val editor = newestCoffeePut()

        agent.customTiles.removeCustomTile("coffee")
        runCurrent()

        assertNull(editor.pill)
    }

    private suspend fun onlyRoom(kept: RoomId) = agent.model.value.rooms.filter { it.id != kept && !it.joining }.forEach { agent.leave(it.id) }

    private fun TestScope.pause() {
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
    }

    private suspend fun remoteRow(change: (Layout) -> Layout) = agent.editAccount(null) {
        val card = it.main_card!!
        it.copy(main_card = card.copy(layout = change(card.layout!!)))
    }

    private suspend fun remoteChessUser(user: String) = agent.editAccount(null) {
        it.copy(settings = (it.settings ?: PersonSettings()).copy(chess_user = user))
    }

    @Test
    fun aVisitFromARoomOnTheMainCardEditsMainAndOffersACardForThatRoom() = runTestOnMain {
        val editor = closing(EditorState(agent, SOURCES, start = null, from = Sample.friends)).also { runCurrent() }
        assertEquals(EditorScope.Main, editor.ui.scope)
        assertEquals(Sample.friends, editor.ui.offered?.id)
        val rooms = content.room_cards
        val shown = editor.ui.layout

        editor.editBy { it.dropRowTile() }
        pause()

        assertEquals(shown.row.size - 1, content.main_card?.layout?.row?.size)
        assertEquals(rooms, content.room_cards)

        editor.select(EditorScope.Room(Sample.friends))
        editor.editBy { it.dropRowTile() }
        pause()

        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertEquals(shown.row.size - 1, content.main_card?.layout?.row?.size)
    }

    @Test
    fun settingARoomAvatarLeavesCardsAndContentSequenceUnchanged() = runTestOnMain {
        val editor = state(Sample.friends)
        val before = content
        val seq = agent.model.value.me!!.contentSeq
        editor.editAvatar()
        editor.avatar.pick(gallery, PhotoSource.GALLERY)
        runCurrent()
        assertNotNull(editor.avatar.ui.preview)
        editor.avatar.save(CropRect(0, 0, 16))
        runCurrent()

        assertEquals(before.main_card, content.main_card)
        assertEquals(before.room_cards, content.room_cards)
        assertTrue(content.ownAvatar(Sample.friends).size > 0)
        assertEquals(seq, agent.model.value.me!!.contentSeq)
        assertEquals(content.ownAvatar(Sample.friends), agent.model.value.avatarIn(Sample.friends, Sample.me)?.bytes)
    }

    @Test
    fun undoingAnEarlierSetCannotDiscardTheNewRoomAvatar() = runTestOnMain {
        val editor = state(Sample.friends)
        editor.applySet("coder")
        runCurrent()
        assertNotNull(editor.ui.undo)
        editor.editAvatar()
        editor.avatar.pick(gallery, PhotoSource.GALLERY)
        runCurrent()
        editor.avatar.save(CropRect(0, 0, 16))
        runCurrent()
        val saved = content.ownAvatar(Sample.friends)
        assertTrue(saved.size > 0)
        assertNull(editor.ui.undo)

        editor.undo()
        runCurrent()

        assertEquals(saved, content.ownAvatar(Sample.friends))
    }

    @Test
    fun removingARoomAvatarKeepsItsLayoutAndFollowsMain() = runTestOnMain {
        val main = agent.avatar("main", CropRect(0, 0, 16)).toByteString()
        val key = Sample.weekend.bytes.hex()
        agent.setAvatar(null, main)
        agent.setAvatar(Sample.weekend, (main.toByteArray() + byteArrayOf(0)).toByteString())
        val editor = state(Sample.weekend)
        val before = content
        val seq = agent.model.value.me!!.contentSeq
        editor.editAvatar()
        editor.avatar.remove()
        runCurrent()

        assertEquals(ByteString.EMPTY, content.ownAvatar(Sample.weekend))
        assertEquals(before.room_cards.getValue(key).layout, content.room_cards.getValue(key).layout)
        assertEquals(before.main_card, content.main_card)
        assertEquals(before.room_cards - key, content.room_cards - key)
        assertEquals(main, content.avatarIn(Sample.weekend))
        assertEquals(seq, agent.model.value.me!!.contentSeq)
    }

    @Test
    fun anOwnCardStartsWithoutAnAvatarAndFollowsTheNextMainAvatar() = runTestOnMain {
        val first = agent.avatar("sample", CropRect(0, 0, 32)).toByteString()
        agent.setAvatar(null, first)
        val editor = state(Sample.friends)

        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertEquals(ByteString.EMPTY, content.ownAvatar(Sample.friends))
        val next = (first.toByteArray() + byteArrayOf(0)).toByteString()
        agent.setAvatar(null, next)
        runCurrent()

        assertEquals(next, content.avatarIn(Sample.friends))
        assertEquals(next, agent.model.value.avatarIn(Sample.friends, Sample.me)?.bytes)
    }

    @Test
    fun changingAnOwnLayoutKeepsItsOwnAvatar() = runTestOnMain {
        val own = agent.avatar("sample", CropRect(0, 0, 32)).toByteString()
        agent.setAvatar(Sample.weekend, own)
        val editor = state(Sample.weekend)

        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        agent.setAvatar(null, (own.toByteArray() + byteArrayOf(0)).toByteString())
        runCurrent()

        assertEquals(own, content.avatarIn(Sample.weekend))
    }

    @Test
    fun theMainCardOfAnAccountWithOneRoomSaysTheRoomMissesIt() = runTestOnMain {
        val model = sampleModel(clock.now())
        val single = SampleAgent(clock, model.copy(rooms = model.rooms.filter { it.id == Sample.friends }))
        val editor = closing(EditorState(single, SOURCES, Sample.friends)).also { runCurrent() }
        assertEquals(EditorScope.Main, editor.ui.scope)

        single.publishShort(setOf(Sample.friends))
        runCurrent()

        assertEquals(Sample.friends, editor.ui.unpublished?.id)
    }

    @Test
    fun aRoomThisDeviceDoesNotFullyPublishToSaysSoUntilItFitsAgain() = runTestOnMain {
        val editor = state(Sample.weekend)
        assertNull(editor.ui.unpublished)

        agent.publishShort(setOf(Sample.weekend))
        runCurrent()
        assertEquals(Sample.weekend, editor.ui.unpublished?.id)
        editor.select(EditorScope.Room(Sample.friends))
        assertNull(editor.ui.unpublished, "another room gets everything")
        editor.select(EditorScope.Main)
        assertNull(editor.ui.unpublished)

        editor.select(EditorScope.Room(Sample.weekend))
        agent.publishShort(emptySet())
        runCurrent()
        assertNull(editor.ui.unpublished)
    }

    @Test
    fun opensOnTheCardOfTheRoomItCameFrom() = runTestOnMain {
        val editor = state(Sample.weekend)

        assertEquals(EditorScope.Room(Sample.weekend), editor.ui.scope)
        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertEquals(content.room_cards.getValue(Sample.weekend.bytes.hex()).layout, editor.ui.layout)
    }

    @Test
    fun aRoomWithoutACardOfItsOwnShowsTheMainCardAndForksOnTheFirstEdit() = runTestOnMain {
        val editor = state(Sample.friends)
        val main = content.main_card!!.layout!!
        assertEquals(ScopeLine.RoomOnMain, editor.ui.line)
        assertEquals(main, editor.ui.layout)

        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertEquals(main.row.drop(1), editor.ui.layout.row)
        assertEquals(main.row, content.main_card!!.layout!!.row)
        assertEquals(main.row.drop(1), shownIn(Sample.friends)!!.row)
    }

    @Test
    fun theOnlyRoomOnTheMainCardOpensOnAllRoomsWithoutTheRoomSwitch() = runTestOnMain {
        onlyRoom(Sample.friends)
        val editor = state(Sample.friends)

        assertEquals(EditorScope.Main, editor.ui.scope)
        assertFalse(editor.ui.roomSwitch)
        assertEquals(ScopeLine.Main, editor.ui.line)
        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertNull(content.room_cards[Sample.friends.bytes.hex()])
        assertEquals(editor.ui.layout.row, shownIn(Sample.friends)!!.row)
    }

    @Test
    fun theOnlyRoomWithItsOwnCardKeepsTheRoomSwitchUntilItUsesTheMainCard() = runTestOnMain {
        onlyRoom(Sample.weekend)
        val editor = state(Sample.weekend)

        assertEquals(EditorScope.Room(Sample.weekend), editor.ui.scope)
        assertTrue(editor.ui.roomSwitch)
        editor.useMainCard()
        runCurrent()
        assertEquals(EditorScope.Main, editor.ui.scope)
        assertFalse(editor.ui.roomSwitch)
    }

    @Test
    fun twoRoomsKeepTheRoomSwitch() = runTestOnMain {
        val editor = state(Sample.friends)

        assertEquals(EditorScope.Room(Sample.friends), editor.ui.scope)
        assertTrue(editor.ui.roomSwitch)
    }

    @Test
    fun anEditShowsBeforeItsCommitLands() = runTestOnMain {
        val editor = state(null)
        val main = content.main_card!!.layout!!

        editor.editBy { it.dropRowTile() }
        editor.editBy { it.dropRowTile() }

        assertEquals(main.row.drop(2), editor.ui.layout.row)
        assertEquals(main.row, content.main_card!!.layout!!.row)
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertEquals(main.row.drop(2), editor.ui.layout.row)
        assertEquals(main.row.drop(2), content.main_card!!.layout!!.row)
    }

    @Test
    fun mainCardEditsDoNotReachARoomThatForked() = runTestOnMain {
        val editor = state(Sample.friends)
        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        val forked = shownIn(Sample.friends)

        editor.select(EditorScope.Main)
        editor.editBy { it.copy(row = emptyList()) }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(ScopeLine.Main, editor.ui.line)
        assertTrue(editor.ui.layout.row.isEmpty())
        assertEquals(forked, shownIn(Sample.friends))
    }

    @Test
    fun aRoomOnTheMainCardFollowsMainCardEdits() = runTestOnMain {
        val editor = state(Sample.friends)

        editor.select(EditorScope.Main)
        editor.editBy { it.copy(row = emptyList()) }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertTrue(shownIn(Sample.friends)!!.row.isEmpty())
        editor.select(EditorScope.Room(Sample.friends))
        assertEquals(ScopeLine.RoomOnMain, editor.ui.line)
    }

    @Test
    fun useMainCardDropsTheOwnCard() = runTestOnMain {
        val editor = state(Sample.weekend)

        editor.useMainCard()
        runCurrent()

        assertNull(content.room_cards[Sample.weekend.bytes.hex()])
        assertEquals(ScopeLine.RoomOnMain, editor.ui.line)
        assertEquals(content.main_card!!.layout, editor.ui.layout)
        assertEquals(content.main_card!!.layout, shownIn(Sample.weekend))
    }

    @Test
    fun useMainCardCanBeUndone() = runTestOnMain {
        val editor = state(Sample.weekend)
        val before = content.room_cards.getValue(Sample.weekend.bytes.hex())

        editor.useMainCard()
        runCurrent()
        assertNotNull(editor.ui.undo)
        assertNull(editor.ui.undo?.set)
        editor.undo()
        runCurrent()

        assertEquals(before, content.room_cards[Sample.weekend.bytes.hex()])
        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
    }

    @Test
    fun useMainCardInTheOnlyRoomKeepsItsUndoOnAllRooms() = runTestOnMain {
        onlyRoom(Sample.weekend)
        val editor = state(Sample.weekend)
        val before = content.room_cards.getValue(Sample.weekend.bytes.hex())

        editor.useMainCard()
        runCurrent()
        assertEquals(EditorScope.Main, editor.ui.scope)
        assertNotNull(editor.ui.undo)
        assertNull(editor.ui.undo?.set)
        editor.undo()
        runCurrent()

        assertEquals(before, content.room_cards[Sample.weekend.bytes.hex()])
        assertEquals(EditorScope.Room(Sample.weekend), editor.ui.scope)
        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertNull(editor.ui.undo)
    }

    @Test
    fun undoFromAllRoomsSaysInTheRoomThatATileDidNotFitBack() = runTestOnMain {
        onlyRoom(Sample.weekend)
        agent.editAccount(null) { it.withSlot(EditorScope.Room(Sample.weekend), Card(layout = Layout(detail = listOf(tile("ram", 0))))) }
        val editor = state(Sample.weekend)
        val wall = tile("cpu", 0, cols = GRID_COLUMNS, rows = GridKind.DETAIL.rows)

        editor.useMainCard()
        runCurrent()
        agent.editAccount(null) { it.copy(main_card = it.main_card!!.copy(layout = Layout(detail = listOf(wall)))) }
        runCurrent()
        editor.undo()
        runCurrent()

        assertEquals(EditorScope.Room(Sample.weekend), editor.ui.scope)
        assertTrue(editor.ui.tilesLeftOut)
    }

    @Test
    fun losingTheRoomEndsTheUndoOfItsMainCard() = runTestOnMain {
        onlyRoom(Sample.weekend)
        val editor = state(Sample.weekend)

        editor.useMainCard()
        runCurrent()
        agent.leave(Sample.weekend)
        runCurrent()

        assertNull(editor.ui.undo)
        editor.undo()
        runCurrent()
        assertNull(content.room_cards[Sample.weekend.bytes.hex()])
    }

    @Test
    fun theStarterPacksArrivingLeaveTheEditorUiAsItWasSoTheMountedEditorDoesNotRecompose() = runTestOnMain {
        val editor = state(null)
        val before = editor.ui
        withContext(Dispatchers.Default) {
            withTimeout(STARTER_PACKS_DEADLINE_MS) { while (editor.sets.none { it.name == null }) delay(STARTER_PACKS_POLL_MS) }
        }
        runCurrent()
        assertEquals(before, editor.ui)
    }

    @Test
    fun aSetReplacesTheEditedCardOnlyAndUndoRestoresIt() = runTestOnMain {
        val editor = state(Sample.friends)
        val set = editor.sets.first { it.id == "coder" }
        val mainBefore = content.main_card

        editor.applySet("coder")
        runCurrent()

        assertEquals(set.layout.withoutIds(), shownIn(Sample.friends)?.withoutIds())
        assertEquals(mainBefore, content.main_card)
        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
        assertEquals("coder", editor.ui.undo?.set?.id)
        assertEquals(editor.ui.rooms.first { it.id == Sample.friends }.name, editor.ui.undo?.roomName)

        editor.undo()
        runCurrent()

        assertNull(editor.ui.undo)
        assertNull(content.room_cards[Sample.friends.bytes.hex()])
        assertEquals(ScopeLine.RoomOnMain, editor.ui.line)
        assertEquals(mainBefore!!.layout, shownIn(Sample.friends))
    }

    @Test
    fun aRoomsNewOwnCardFollowsTheNameOfTheAccount() = runTestOnMain {
        val editor = state(Sample.office)
        editor.select(EditorScope.Room(Sample.office))
        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertNotNull(content.room_cards[Sample.office.bytes.hex()])

        agent.editAccount(null) { it.copy(main_card = it.main_card?.copy(name = "Nika B")) }

        assertEquals("Nika B", cardFor(content, Sample.office).name)
    }

    @Test
    fun undoOfASetOnAnOwnCardBringsTheOldOwnCardBack() = runTestOnMain {
        val editor = state(Sample.weekend)
        val before = content.room_cards.getValue(Sample.weekend.bytes.hex())

        editor.applySet("coder")
        runCurrent()
        assertNotEquals(before, content.room_cards.getValue(Sample.weekend.bytes.hex()))
        editor.undo()
        runCurrent()

        assertEquals(before, content.room_cards.getValue(Sample.weekend.bytes.hex()))
    }

    @Test
    fun aSetOnAllRoomsReplacesTheMainCardAndUndoRestoresIt() = runTestOnMain {
        val editor = state(null)
        val before = content.main_card

        editor.applySet("coder")
        runCurrent()
        assertEquals(editor.sets.first { it.id == "coder" }.layout.withoutIds(), content.main_card!!.layout?.withoutIds())
        assertNull(editor.ui.roomName)

        editor.undo()
        runCurrent()
        assertEquals(before, content.main_card)
    }

    @Test
    fun anEditAfterASetClosesTheUndo() = runTestOnMain {
        val editor = state(Sample.friends)
        editor.applySet("coder")
        runCurrent()
        assertNotNull(editor.ui.undo)

        editor.editBy { it.dropRowTile() }
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertNull(editor.ui.undo)
    }

    @Test
    fun commandsGoToTheDeviceConfigAndTheChessUserToTheAccountSettings() = runTestOnMain {
        val editor = state(null)
        val added = editor.ui.commands + fresence.local.v1.Command(id = "disk_free", command = "df", interval_s = 30, timeout_s = 4)

        editor.editSources(added, "magnus")
        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(added, agent.model.value.config.commands)
        assertEquals("magnus", content.settings?.chess_user)
        assertEquals("magnus", editor.ui.chessUser)
    }

    @Test
    fun aPickedCityShowsAtOnceGoesToTheAccountSettingsAndByIpRemovesIt() = runTestOnMain {
        val editor = state(null)
        val oslo = WeatherPlace("Oslo", "Norway", 599_127, 107_461)

        editor.submit(EditorEdit.City(oslo))
        assertEquals(oslo, editor.ui.weatherPlace)
        pause()
        assertEquals(oslo, content.settings?.weather_place)

        editor.submit(EditorEdit.City(null))
        assertEquals(null, editor.ui.weatherPlace)
        pause()
        assertEquals(null, content.settings?.weather_place)
        assertEquals(null, editor.ui.weatherPlace)
    }

    @Test
    fun aCityPickedRightBeforeLeavingIsSaved() = runTestOnMain {
        val editor = state(null)
        val oslo = WeatherPlace("Oslo", "Norway", 599_127, 107_461)

        editor.submit(EditorEdit.City(oslo))
        editor.leave()
        runCurrent()

        assertEquals(oslo, content.settings?.weather_place)
    }

    @Test
    fun aCommandAndAChessUserTypedCharacterByCharacterShowAtOnceAndEndUpWhole() = runTestOnMain {
        val editor = state(null)
        val typed = listOf("e", "ec", "ech", "echo")

        typed.forEach { text ->
            editor.submit(EditorEdit.Commands(listOf(fresence.local.v1.Command(id = "say", command = text, interval_s = 5))))
            editor.submit(EditorEdit.ChessUser(text))
            assertEquals(text, editor.ui.commands.single().command)
            assertEquals(text, editor.ui.chessUser)
        }
        runCurrent()

        advanceTimeBy(EDITOR_SAVE_DELAY_MS)
        runCurrent()
        assertEquals("echo", agent.model.value.config.commands.single().command)
        assertEquals("echo", content.settings?.chess_user)
        assertEquals("echo", editor.ui.commands.single().command)
        assertEquals("echo", editor.ui.chessUser)
    }

    @Test
    fun aCommandTypedWhileItsFirstWriteIsInFlightKeepsEveryCharacter() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        held.holdConfig()
        val typed = listOf("a", "ab", "abc")

        typed.forEach { text ->
            editor.submit(EditorEdit.Commands(listOf(fresence.local.v1.Command(id = "say", command = text, interval_s = 5))))
            advanceTimeBy(EDITOR_SAVE_DELAY_MS)
            runCurrent()
            assertEquals(text, editor.ui.commands.single().command)
        }
        assertEquals(0, held.configLanded, "the first write is still in flight")

        agent.editAccount(null) { it.copy(packs_hidden = it.packs_hidden + "unrelated") }
        runCurrent()
        assertEquals("abc", editor.ui.commands.single().command)

        held.releaseConfig()
        runCurrent()

        assertEquals(2, held.configLanded)
        assertEquals("abc", agent.model.value.config.commands.single().command)
        assertEquals("abc", editor.ui.commands.single().command)
    }

    @Test
    fun anEditStillPendingWinsOverARemoteChangeToTheSameCard() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        val row = content.main_card!!.layout!!.row

        editor.editBy { it.dropRowTile() }
        remoteRow { it.copy(row = emptyList()) }
        runCurrent()
        assertEquals(row.drop(1), editor.ui.layout.row)
        pause()

        assertEquals(row.drop(1), content.main_card!!.layout!!.row)
        assertEquals(row.drop(1), editor.ui.layout.row)
        assertEquals(1, held.started)
    }

    @Test
    fun aRemoteChangeShowsOnACardWithNothingPendingAndIsNotWrittenOver() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        editor.editBy { it.dropRowTile() }
        pause()

        remoteRow { it.copy(row = emptyList()) }
        runCurrent()
        assertTrue(editor.ui.layout.row.isEmpty())
        pause()

        assertTrue(content.main_card!!.layout!!.row.isEmpty())
        assertEquals(1, held.started)
    }

    @Test
    fun aChessUserStillPendingWinsOverARemoteChange() = runTestOnMain {
        val editor = state(null)

        editor.submit(EditorEdit.ChessUser("local_user"))
        remoteChessUser("remote_user")
        runCurrent()
        assertEquals("local_user", editor.ui.chessUser)
        pause()

        assertEquals("local_user", content.settings?.chess_user)
        assertEquals("local_user", editor.ui.chessUser)
    }

    @Test
    fun aRemoteChessUserShowsWithNothingPendingAndIsNotWrittenOver() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        editor.submit(EditorEdit.ChessUser("local_user"))
        pause()

        remoteChessUser("remote_user")
        runCurrent()
        assertEquals("remote_user", editor.ui.chessUser)
        pause()

        assertEquals("remote_user", content.settings?.chess_user)
        assertEquals(1, held.started)
    }

    @Test
    fun aRefusedChessUserStaysUntilItIsRetypedAndThenSaves() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        val refused = ClientError.Failed("write_failed")
        held.hold()
        editor.submit(EditorEdit.ChessUser("first_user"))
        pause()
        held.failHeld(refused)
        runCurrent()
        pause()
        assertEquals("first_user", editor.ui.chessUser)
        assertEquals(refused, editor.ui.refusal)
        assertEquals(1, held.started)

        editor.submit(EditorEdit.ChessUser("second_user"))
        assertNull(editor.ui.refusal)
        assertEquals("second_user", editor.ui.chessUser)
        pause()

        assertNull(editor.ui.refusal)
        assertEquals("second_user", content.settings?.chess_user)
        assertEquals("second_user", editor.ui.chessUser)
    }

    @Test
    fun theEditedRoomThatDisappearsLeavesTheEditorOnAllRoomsEvenAfterItReturns() = runTestOnMain {
        val shown = MutableStateFlow(agent.model.value)
        val changing = object : Agent by agent {
            override val model = shown
        }
        val editor = closing(EditorState(changing, SOURCES, Sample.weekend)).also { runCurrent() }
        val all = shown.value

        shown.value = all.copy(rooms = all.rooms.filterNot { it.id == Sample.weekend })
        runCurrent()
        assertEquals(EditorScope.Main, editor.ui.scope)
        assertEquals(ScopeLine.Main, editor.ui.line)
        assertEquals(content.main_card!!.layout, editor.ui.layout)

        shown.value = all
        runCurrent()
        assertTrue(editor.ui.rooms.any { it.id == Sample.weekend })
        assertEquals(EditorScope.Main, editor.ui.scope)
        assertEquals(content.main_card!!.layout, editor.ui.layout)
    }

    @Test
    fun aLandingWriteNeverShowsTheValueFromBeforeIt() = runTestOnMain {
        val held = HeldAgent(agent)
        val editor = closing(EditorState(held, SOURCES, null)).also { runCurrent() }
        val row = content.main_card!!.layout!!.row
        val command = Command(id = "say", command = "echo", interval_s = 5)
        held.hold()
        held.holdConfig()
        editor.editBy { it.dropRowTile() }
        editor.editSources(listOf(command), "local_user")
        pause()
        assertEquals(0, held.landed + held.configLanded)

        val frames = mutableSetOf<Any>()
        launch {
            repeat(SAMPLED_DISPATCHES) {
                frames += Triple(editor.ui.layout.row, editor.ui.commands, editor.ui.chessUser)
                yield()
            }
        }
        held.releaseConfig()
        held.release()
        runCurrent()

        assertEquals(2, held.landed)
        assertEquals(1, held.configLanded)
        assertEquals(setOf<Any>(Triple(row.drop(1), listOf(command), "local_user")), frames)
    }

    @Test
    fun hidingInAllRoomsSealsEveryRoomAndKeepsTheCards() = runTestOnMain {
        val editor = state(Sample.weekend)
        val status = closing(StatusState(agent, clock, TimeZone.UTC)).also { runCurrent() }
        val layouts = agent.model.value.cards.keys.associateWith { shownIn(it) }

        status.hide(IncognitoChoice.HOUR)
        runCurrent()

        for (room in agent.model.value.cards.keys) {
            val card = agent.model.value.cards.getValue(room).getValue(Sample.me).card
            assertNotNull(resolveCard(card, emptySet(), emptyMap(), clock.now()).sealed)
            assertEquals(layouts[room], shownIn(room))
        }
        assertEquals(ScopeLine.RoomOwn, editor.ui.line)
    }
}
