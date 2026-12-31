package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.kind
import app.fresence.card.tile.showsSeries
import app.fresence.card.tile.visibility
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.CardKey
import app.fresence.model.ClientError
import app.fresence.model.GridPoint
import app.fresence.model.InviterView
import app.fresence.model.LocalFile
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.model.STICKER_MAX_BYTES
import app.fresence.model.StickerId
import app.fresence.model.UploadId
import app.fresence.model.WidgetState
import app.fresence.model.cardFor
import app.fresence.ui.Packs
import app.fresence.ui.app.AppState
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.builtinSources
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.SampleTimeline
import app.fresence.ui.onboarding.firstCardLayouts
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.onboarding.sample.sampleStickerId
import app.fresence.ui.onboarding.starterSets
import app.fresence.ui.onboarding.tryOnLayouts
import app.fresence.ui.room.HoldMenu
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.sticker.Continued
import app.fresence.ui.room.sticker.ShotFiles
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerTool
import app.fresence.ui.room.sticker.TakenShot
import app.fresence.ui.settings.roomListRows
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.DeviceKind
import fresence.content.v1.Ink
import fresence.content.v1.Layout
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RoomsStateTest : MainClockTest() {
    private val clock = DemoClock()

    private fun TestScope.home(agent: Agent = SampleAgent(clock)) = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

    private fun withoutRooms(): SampleAgent {
        val model = sampleModel(clock.now())
        return SampleAgent(clock, model.copy(rooms = emptyList(), cards = emptyMap(), people = emptyMap()))
    }

    @Test
    fun theComposerDoesNotDefaultToTheAloneStarterRoomWhenAJoinedRoomExists() = runTestOnMain {
        val model = sampleModel(clock.now())
        val joined = model.rooms.first { it.id == Sample.friends }.copy(name = RoomName("Friends"))
        val starter = joined.copy(id = RoomId("0starter".encodeUtf8()), members = joined.members.take(1), invites = emptyList())
        val state = home(SampleAgent(clock, model.copy(rooms = listOf(starter, joined))))

        assertEquals(Sample.friends, state.ui.current)
        assertEquals(setOf(starter.id, Sample.friends), state.ui.rooms.mapTo(HashSet()) { it.id })
    }

    @Test
    fun anAloneRoomIsTheDefaultWhenItIsTheOnlyOne() = runTestOnMain {
        val model = sampleModel(clock.now())
        val starter = model.rooms.first { it.id == Sample.friends }.let { it.copy(members = it.members.take(1)) }
        val state = home(SampleAgent(clock, model.copy(rooms = listOf(starter), cards = emptyMap(), people = emptyMap())))

        assertEquals(Sample.friends, state.ui.current)
    }

    @Test
    fun openingStickersKeepsTheCardAndRowAnchorsUntilClosed() = runTestOnMain {
        val state = home()
        val card = Rect(16f, 120f, 344f, 420f)
        val row = Rect(236f, 384f, 332f, 448f)
        state.openStickers(Sample.friends, Sample.theo, 2, card, row)
        assertEquals(StickersOpen(Sample.friends, Sample.theo, 2, card, row), state.stickers)
        state.closeStickers()
        assertNull(state.stickers)
    }

    @Test
    fun theRowStaysOnTheCardUntilTheViewerHasDrawnItsNotes() = runTestOnMain {
        val state = home()
        val card = Rect(16f, 120f, 344f, 420f)
        val row = Rect(236f, 384f, 332f, 448f)
        state.openStickers(Sample.friends, Sample.theo, 2, card, row)
        assertFalse(state.stickersDrawn)
        state.stickerNotesDrawn()
        assertTrue(state.stickersDrawn)
        state.closeStickers()
        assertFalse(state.stickersDrawn)
        state.stickerNotesDrawn()
        state.openStickers(Sample.friends, Sample.theo, 1, card, row)
        assertFalse(state.stickersDrawn)
    }

    private fun TestScope.counted(): Pair<RoomsState, List<Set<CardKey>>> {
        val told = mutableListOf<Set<CardKey>>()
        val agent = SampleAgent(clock)
        val counting = object : Agent by agent {
            override fun cardsOnScreen(cards: Set<CardKey>) {
                told += cards
            }
        }
        return closing(RoomsState(counting, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() } to told
    }

    @Test
    fun theFriendsCardsOfTheCurrentRoomAreToldWhileTheScreenIsShown() = runTestOnMain {
        val (state, told) = counted()

        state.screen(true)
        runCurrent()
        assertEquals(
            listOf(Sample.theo, Sample.maya, Sample.jonas, Sample.ilya, Sample.nora).mapTo(HashSet()) { CardKey(Sample.friends, it) },
            told.last(),
        )

        state.select(Sample.office)
        runCurrent()
        assertEquals(setOf(CardKey(Sample.office, Sample.anton), CardKey(Sample.office, Sample.lena)), told.last())
    }

    @Test
    fun leavingTheScreenAndARoomStillJoiningTellNoCards() = runTestOnMain {
        val (state, told) = counted()
        state.screen(true)
        runCurrent()

        state.screen(false)
        runCurrent()
        assertEquals(emptySet(), told.last())

        state.screen(true)
        state.select(Sample.bookClub)
        runCurrent()
        assertEquals(emptySet(), told.last())
    }

    @Test
    fun theFirstRoomIsCurrentUntilOneIsPicked() = runTestOnMain {
        val state = home()

        assertEquals(Sample.friends, state.ui.current)
        assertEquals(listOf("Friends", "Weekend", "Office", "Book club", "Old crew"), state.ui.rooms.map { it.name })
        state.select(Sample.office)
        runCurrent()
        assertEquals(Sample.office, state.ui.current)
    }

    @Test
    fun roomsStillWaitingForKeysOrNeedingAnUpdateAreMarked() = runTestOnMain {
        val rooms = home().ui.rooms.associateBy { it.id }

        assertTrue(rooms.getValue(Sample.bookClub).joining)
        assertTrue(rooms.getValue(Sample.oldCrew).updateNeeded)
    }

    @Test
    fun withNoRoomsThereIsNoCurrentRoomAndMyOwnCardShows() = runTestOnMain {
        val state = home(withoutRooms())

        assertNull(state.ui.current)
        assertEquals(Sample.ME_NAME, state.ui.own?.card?.name?.value)
    }

    @Test
    fun invitingAFriendMakesARoomAndOpensItsInviteSheet() = runTestOnMain {
        val state = home(withoutRooms())

        state.inviteFriend("Friends")
        runCurrent()

        val room = checkNotNull(state.ui.current)
        assertEquals(listOf("Friends"), state.ui.rooms.map { it.name })
        assertEquals(room, state.invite?.room)
        state.closeInvite()
        assertNull(state.invite)
    }

    @Test
    fun aStuckStickerIsOnTheCardWhenStickReturnsSoTheLandedPaperNeverBlinks() = runTestOnMain {
        val state = home()
        val note = checkNotNull(state.personCard(Sample.friends, Sample.theo)).stickers.first().sticker
        assertEquals(0, state.personCard(Sample.office, Sample.anton)?.stickers?.size)

        assertTrue(state.stick(Sample.office, Sample.anton, note))

        assertEquals(1, state.personCard(Sample.office, Sample.anton)?.stickers?.size)
    }

    @Test
    fun aStickerTheServerRefusesAsTooLargeReportsTheLimitAndLeavesTheDraftToTheCaller() = runTestOnMain {
        val source = SampleAgent(clock)
        val refusing = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = throw ClientError.Limit("too_large", null)
        }
        val state = closing(RoomsState(refusing, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        val note = checkNotNull(state.personCard(Sample.friends, Sample.theo)).stickers.first().sticker

        assertFalse(state.stick(Sample.friends, Sample.theo, note.copy(id = ByteString.EMPTY)))
        runCurrent()

        assertEquals(ClientError.Limit("too_large", null), assertIs<RoomsEvent.Failed>(state.ui.events.single()).error)
    }

    @Test
    fun aRefusedStickerWhoseDraftWasReplacedWhileItWaitedKeepsItsDrawing() = runTestOnMain {
        val source = SampleAgent(clock)
        val refusing = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = throw ClientError.Limit("too_large", null)
        }
        val state = closing(RoomsState(refusing, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        val waiting = StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = true)
        waiting.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        state.openDraft(StickerDraft(Sample.office, Sample.anton, "Anton", inPlace = true))

        assertFalse(state.stickDraft(waiting, waiting.sticker()))

        assertEquals(1, state.keptSticker(Sample.friends, Sample.theo)?.items?.size)
    }

    @Test
    fun aLandedStickerIsOnTheCardWhileItsSendIsStillOut() = runTestOnMain {
        val answer = CompletableDeferred<Unit>()
        val source = SampleAgent(clock)
        val slow = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = source.stick(room, owner, sticker).also { answer.await() }
        }
        val state = closing(RoomsState(slow, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", inPlace = true)
        draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        state.openDraft(draft)

        val sent = async { state.stickDraft(draft, draft.toStick()) }
        runCurrent()

        assertNull(state.draft, "the paper stayed over the screen until the server answered")
        assertTrue(sent.await())
        answer.complete(Unit)
    }

    private fun RoomsState.drawOver(note: Sticker, owner: AccountId): StickerDraft {
        val over = Continued("Theo", note, Rect.Zero, 0f)
        val draft = StickerDraft(Sample.friends, owner, "Theo", continued = over, kept = keptSticker(Sample.friends, owner, note.id))
        return draft.also(::openDraft)
    }

    @Test
    fun aStickerStuckBackClosesTheOneItWasDrawnOverAndARefusedOneKeepsBoth() = runTestOnMain {
        var refuses = true
        val source = SampleAgent(clock)
        val agent = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker =
                if (refuses) throw ClientError.Limit("too_large", null) else source.stick(room, owner, sticker)
        }
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        val own = checkNotNull(source.model.value.me).account
        val note = checkNotNull(state.personCard(Sample.friends, own)).stickers.first().sticker
        state.openStickers(Sample.friends, own, 0, Rect.Zero, Rect.Zero)
        state.stickerNotesDrawn()
        assertEquals(own, state.viewingStickers(Sample.friends))
        val draft = state.drawOver(note, Sample.theo)
        assertNull(state.viewingStickers(Sample.friends), "the row is missing from the card that shows as the sticker flies away")
        draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))

        assertFalse(state.stickDraft(draft, draft.sticker()))
        assertEquals(draft, state.draft)
        assertNotNull(state.stickers)

        refuses = false
        assertTrue(state.stickDraft(draft, draft.sticker()))
        assertNull(state.draft)
        assertNull(state.stickers)
        assertEquals(note.items.size, checkNotNull(state.personCard(Sample.friends, Sample.theo)).stickers.last().sticker.owner_items)
    }

    @Test
    fun aDrawingLeftOverOneStickerWaitsOnlyThere() = runTestOnMain {
        val state = home()
        val note = StickerDraft(Sample.friends, Sample.theo, "Theo").sticker()
        val draft = state.drawOver(note, Sample.theo)
        draft.addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500)))
        draft.keep()
        state.closeSticker(draft)

        assertNull(state.keptSticker(Sample.friends, Sample.theo))
        assertEquals(1, state.keptSticker(Sample.friends, Sample.theo, note.id)?.items?.size)
    }

    @Test
    fun onlyAFriendsStickerOnTheOwnCardCanBeDrawnOn() = runTestOnMain {
        val state = home()
        val own = checkNotNull(state.ui.own).account
        fun offered(on: AccountId, stack: Int = 0, change: (StickerUi) -> StickerUi = { it }): Boolean {
            val open = StickersOpen(Sample.friends, on, 0, Rect.Zero, Rect.Zero)
            val note = checkNotNull(state.personCard(Sample.friends, own)).stickers.first { it.author != null && !it.mine }
            return stickBackOn(open, null, HoldMenu(), state) { account ->
                state.personCard(Sample.friends, account)?.let { if (account == note.author) it.copy(stickers = List(stack) { note }) else it }
            }?.offered(change(note)) == true
        }
        val crowded = StickerItem(ink = Ink.INK_BLACK, text = StickerText("x".repeat(STICKER_MAX_BYTES - 300), 500, 500, 120))

        assertTrue(offered(own))
        assertFalse(offered(Sample.theo))
        assertFalse(offered(own, stack = STICKERS_PER_ROOM))
        assertFalse(offered(own) { it.copy(mine = true) })
        assertFalse(offered(own) { it.copy(author = AccountId("gone".encodeUtf8())) })
        assertFalse(offered(own) { it.copy(sticker = it.sticker.copy(items = listOf(crowded))) })
    }

    @Test
    fun onlyAStickerWriteInAFailedStateIsNotSent() {
        val model = sampleModel(clock.now())
        val stuck =
            PendingWrite(
                PendingKind.Sticker,
                PendingTarget.Sticker(Sample.friends, StickerId("a".encodeUtf8())),
                PendingState.Failed(ClientError.UpgradeRequired("9")),
            )
        val waiting = PendingWrite(PendingKind.Sticker, PendingTarget.Sticker(Sample.friends, StickerId("b".encodeUtf8())), PendingState.Waiting)
        val removal =
            PendingWrite(
                PendingKind.StickerRemoval,
                PendingTarget.Sticker(Sample.friends, StickerId("c".encodeUtf8())),
                PendingState.Failed(ClientError.Offline),
            )

        assertEquals(setOf("a".encodeUtf8()), notSentStickers(model.copy(pending = listOf(stuck, waiting, removal))).keys)
    }

    private class Deciding(clock: DemoClock) : Agent by SampleAgent(clock) {
        val sent = mutableListOf<PendingWrite>()
        val deleted = mutableListOf<PendingWrite>()

        override suspend fun retryPending(write: PendingWrite) {
            sent += write
        }

        override suspend fun cancelPending(write: PendingWrite) {
            deleted += write
        }
    }

    @Test
    fun aRefusedStickerIsSentAgainOrDeletedByTheWriteItCarries() = runTestOnMain {
        val model = sampleModel(clock.now())
        fun theo(of: AppModel) = checkNotNull(roomUi(of, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>().first { !it.me }
        val target = PendingTarget.Sticker(Sample.friends, StickerId(theo(model).stickers.first().sticker.id))
        val stuck = PendingWrite(PendingKind.Sticker, target, PendingState.Failed(ClientError.Limit("too_large", null)))
        val refused = checkNotNull(theo(model.copy(pending = listOf(stuck))).stickers.first().refused)
        val agent = Deciding(clock)
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

        state.resendSticker(refused)
        state.discardSticker(refused)
        runCurrent()

        assertEquals(listOf(stuck), agent.sent)
        assertEquals(listOf(stuck), agent.deleted)
    }

    @Test
    fun aRoomTheDeviceCannotContinueIsBrokenInTheListTheHeaderItemAndThePage() {
        val model = sampleModel(clock.now())
        val room = model.rooms.first { !it.joining }
        val broken = model.copy(rooms = model.rooms.map { if (it.id == room.id) it.copy(broken = "epoch_refused") else it })

        assertEquals(true, roomListRows(broken, clock.now()).first { it.id == room.id }.broken)
        assertEquals(listOf(room.id), roomListRows(broken, clock.now()).filter { it.broken }.map { it.id })
        assertEquals(false, roomListRows(model, clock.now()).any { it.broken })
        assertEquals(true, roomUi(broken, room.id, clock.now())?.broken)
        assertEquals(false, roomUi(model, room.id, clock.now())?.broken)
    }

    @Test
    fun aNotSentStickerIsCountedOnThePageWithoutBeingDrawnOnThePaper() {
        val model = sampleModel(clock.now())
        val theo = checkNotNull(roomUi(model, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>().first { !it.me }
        val sticker = theo.stickers.first()
        val target = PendingTarget.Sticker(Sample.friends, StickerId(sticker.sticker.id))
        val stuck = PendingWrite(PendingKind.Sticker, target, PendingState.Failed(ClientError.UpgradeRequired("9")))

        assertEquals(0, checkNotNull(roomUi(model, Sample.friends, clock.now())).notSentCount)
        assertEquals(1, checkNotNull(roomUi(model.copy(pending = listOf(stuck)), Sample.friends, clock.now())).notSentCount)
    }

    @Test
    fun failedStickerActionsReportFailureSoTheUiCanKeepItsDraftAndStack() = runTestOnMain {
        val source = SampleAgent(clock)
        val called = mutableListOf<String>()
        val refusing = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = throw ClientError.Offline

            override suspend fun peel(room: RoomId, id: StickerId) {
                called += "peel"
                throw ClientError.Offline
            }

            override suspend fun tear(room: RoomId, owner: AccountId, id: StickerId) {
                called += "tear"
                throw ClientError.Offline
            }
        }
        val state = closing(RoomsState(refusing, clock, awaitedJoin = AwaitedJoin()))
        val cards = checkNotNull(roomUi(source.model.value, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>()
        val theo = cards.first { it.account == Sample.theo }
        val own = cards.first { it.me }
        val note = theo.stickers.first().sticker
        assertFalse(state.stick(Sample.friends, Sample.theo, note.copy(id = ByteString.EMPTY)))
        assertFalse(state.tear(Sample.friends, own, StickerId(own.stickers.last().sticker.id)))
        assertFalse(state.tear(Sample.friends, theo, StickerId(theo.stickers.last().sticker.id)))
        assertEquals(listOf("peel", "tear"), called)
        assertEquals(3, state.ui.events.size)
        assertTrue(state.ui.events.all { it is RoomsEvent.Failed && it.error is ClientError.Offline })
    }

    @Test
    fun anAnswerToAnExchangeGivesItsShotToTheEngineAndSaysWhetherItWasTaken() = runTestOnMain {
        val source = SampleAgent(clock)
        val taken = mutableListOf<LocalFile>()
        val queueing = object : Agent by source {
            override suspend fun answerExchange(room: RoomId, owner: AccountId, id: StickerId, file: LocalFile): UploadId {
                if (taken.isNotEmpty()) throw ClientError.Offline
                taken += file
                return UploadId("answer")
            }
        }
        val state = closing(RoomsState(queueing, clock, awaitedJoin = AwaitedJoin()))
        val asked = StickerId(sampleStickerId(400))
        assertTrue(state.answerExchange(Sample.friends, Sample.theo, asked, "shot.jpg"))
        assertEquals(listOf(LocalFile("shot.jpg")), taken)
        assertFalse(state.answerExchange(Sample.friends, Sample.theo, asked, "again.jpg"))
        assertEquals(1, state.ui.events.size)
        assertFalse(state.answerExchange(SamplesRoom, Sample.theo, asked, "sample.jpg"))
        assertEquals(1, state.ui.events.size)
    }

    @Test
    fun aNewStickerOnAPhoneOpensWithoutTheKeyboard() = runTestOnMain {
        val state = closing(RoomsState(SampleAgent(clock), clock, awaitedJoin = AwaitedJoin()))

        state.openFreshSticker(Sample.friends, HoldTarget.Friend(Sample.theo, "Theo"), null, null, inPlace = false, shapes = emptyList())

        assertEquals(StickerTool.PEN, state.draft?.tool)
    }

    @Test
    fun anAskedExchangeStaysInFlightUntilItsNoteCanDrawTheOwnPhoto() = runTestOnMain {
        val source = SampleAgent(clock)
        var made: Sticker? = null
        val asking = object : Agent by source {
            override suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker =
                source.stick(room, owner, question).also { made = it }
        }
        val files = object : ShotFiles {
            override suspend fun picture(file: String): ImageBitmap? = null

            override suspend fun delete(file: String) = Unit
        }
        val faces = MutableStateFlow(emptyMap<ByteString, ExchangeFace>())
        val state = closing(RoomsState(asking, clock, awaitedJoin = AwaitedJoin(), exchanges = faces))
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", shots = files).apply { step(camera = true) }
        val question = StickerDraft(Sample.friends, Sample.theo, "Theo").apply { addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500))) }.sticker()
        draft.ask.take(TakenShot("shot.jpg", ImageBitmap(1, 1)))
        state.openDraft(draft)

        val sent = async { state.stickDraft(draft, question) }
        runCurrent()
        assertFalse(sent.isCompleted, "the flying paper let go before the note had its photo")

        faces.value = mapOf(checkNotNull(made).id to ExchangeFace(sender = ImageBitmap(1, 1), mine = true))
        assertTrue(sent.await())
    }

    @Test
    fun anExchangeGoesToTheEngineOnlyWithItsPhotoAndNeverAsAPlainSticker() = runTestOnMain {
        val source = SampleAgent(clock)
        val asked = mutableListOf<LocalFile>()
        var refuses = true
        val asking = object : Agent by source {
            override suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = error("stuck as a plain sticker")

            override suspend fun askExchange(room: RoomId, owner: AccountId, question: Sticker, file: LocalFile): Sticker {
                asked += file
                if (refuses) throw ClientError.Offline
                return source.stick(room, owner, question)
            }
        }
        val deleted = mutableListOf<String>()
        val files = object : ShotFiles {
            override suspend fun picture(file: String): ImageBitmap? = null

            override suspend fun delete(file: String) {
                deleted += file
            }
        }
        val state = closing(RoomsState(asking, clock, awaitedJoin = AwaitedJoin()))
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", shots = files).apply { step(camera = true) }
        val question = StickerDraft(Sample.friends, Sample.theo, "Theo").apply { addStroke(listOf(GridPoint(100, 500), GridPoint(900, 500))) }.sticker()
        state.openDraft(draft)

        assertFalse(state.stickDraft(draft, question))
        assertEquals(emptyList(), asked)

        draft.ask.take(TakenShot("shot.jpg", ImageBitmap(1, 1)))
        assertFalse(state.stickDraft(draft, question))
        assertEquals("shot.jpg", state.draft?.ask?.shot?.file)
        assertEquals(emptyList(), deleted)

        refuses = false
        assertTrue(state.stickDraft(draft, question))
        assertNull(state.draft)
        assertEquals(List(2) { LocalFile("shot.jpg") }, asked)
        testScheduler.runCurrent()
        assertEquals(listOf("shot.jpg"), deleted)
    }

    @Test
    fun aRefusedExchangeIsToldOnceAndLeavesTheQueue() = runTestOnMain {
        val source = SampleAgent(clock)
        val gone = ClientError.Failed(REASON_EXCHANGE_GONE)
        val upload = PendingTarget.Upload(UploadId("answer"), setOf(Sample.friends))
        val refused = PendingWrite(PendingKind.Sticker, upload, PendingState.Failed(gone))
        val model = MutableStateFlow(source.model.value.copy(pending = listOf(refused)))
        val cancelled = mutableListOf<PendingWrite>()
        val queueing = object : Agent by source {
            override val model = model

            override suspend fun cancelPending(write: PendingWrite) {
                cancelled += write
            }
        }
        val state = closing(RoomsState(queueing, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        model.value = model.value.copy(pending = listOf(refused.copy(state = PendingState.Waiting), refused))
        runCurrent()
        assertEquals(listOf(refused), cancelled)
        assertEquals(listOf(gone), state.ui.events.map { (it as RoomsEvent.Failed).error })
    }

    @Test
    fun roomCreateOfflineKeepsTheInputAndRetries() = runTestOnMain {
        val source = withoutRooms()
        var creates = 0
        val flaky = object : Agent by source {
            override suspend fun createRoom(name: String): RoomId {
                if (creates++ == 0) throw ClientError.Offline
                return source.createRoom(name)
            }
        }
        val state = closing(RoomsState(flaky, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()

        state.inviteFriend("Friends")
        runCurrent()

        val failed = assertIs<RoomsEvent.Failed>(state.ui.events.single())
        assertEquals(ClientError.Offline, failed.error)
        assertFalse(state.ui.working)
        assertNull(state.invite)
        state.consumed(failed)
        failed.retry!!()
        runCurrent()
        assertEquals(2, creates)
        assertEquals(listOf("Friends"), state.ui.rooms.map { it.name })
        assertNotNull(state.invite)
        assertEquals(emptyList(), state.ui.events)
    }

    @Test
    fun aFailedMuteDuringARoomCreateDoesNotLetASecondCreateStart() = runTestOnMain {
        val source = withoutRooms()
        val answer = CompletableDeferred<Unit>()
        var creates = 0
        val slow = object : Agent by source {
            override suspend fun createRoom(name: String): RoomId {
                creates++
                answer.await()
                return source.createRoom(name)
            }

            override suspend fun editConfig(edit: (Config) -> Config): Unit = throw ClientError.Offline
        }
        val state = closing(RoomsState(slow, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()

        state.inviteFriend("Friends")
        runCurrent()
        state.setMuted(Sample.weekend, true)
        runCurrent()
        state.inviteFriend("Friends")
        runCurrent()

        assertEquals(1, creates)
        assertTrue(state.ui.working)
        answer.complete(Unit)
        runCurrent()
        assertFalse(state.ui.working)
    }

    @Test
    fun aNewRoomTappedTwiceIsMadeOnceAndOpensItsInvite() = runTestOnMain {
        val source = SampleAgent(clock)
        val answer = CompletableDeferred<Unit>()
        val names = mutableListOf<String>()
        val slow = object : Agent by source {
            override suspend fun createRoom(name: String): RoomId {
                names += name
                answer.await()
                return source.createRoom(name)
            }
        }
        val state = closing(RoomsState(slow, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        state.openNewRoom()

        state.createRoom("   ")
        runCurrent()
        assertEquals(emptyList(), names)

        state.createRoom("  " + "a".repeat(ROOM_NAME_LIMIT + 1))
        state.createRoom("Trip")
        state.closeNewRoom()
        runCurrent()
        assertEquals(listOf("a".repeat(ROOM_NAME_LIMIT)), names)
        assertNotNull(state.overlayState.value.newRoom)

        answer.complete(Unit)
        runCurrent()
        assertNull(state.overlayState.value.newRoom)
        assertNotNull(state.invite)
        assertEquals(names.single(), state.ui.rooms.single { it.id == state.ui.current }.name)
    }

    @Test
    fun leaveFromTheListOfflineOffersNoRetry() = runTestOnMain {
        val source = SampleAgent(clock)
        var leaves = 0
        val flaky = object : Agent by source {
            override suspend fun leave(room: RoomId) {
                if (leaves++ == 0) throw ClientError.Offline
                source.leave(room)
            }
        }
        val state = closing(RoomsState(flaky, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()

        state.leave(Sample.friends)
        runCurrent()

        val failed = assertIs<RoomsEvent.Failed>(state.ui.events.single())
        assertEquals(ClientError.Offline, failed.error)
        assertTrue(source.model.value.rooms.any { it.id == Sample.friends })
        assertNull(failed.retry)
        state.consumed(failed)
        state.leave(Sample.friends)
        runCurrent()
        assertTrue(source.model.value.rooms.none { it.id == Sample.friends })
    }

    @Test
    fun aGarbageLinkOpensTheJoinSheetWithAProblem() = runTestOnMain {
        val state = home(withoutRooms())

        state.openLink("  see you at 8 ")
        val join = assertNotNull(state.join)

        assertNull(join.ui.preview)
        assertNotNull(join.ui.problem)
        state.closeJoin()
        assertNull(state.join)
    }

    @Test
    fun anEmptyPasteOpensNothing() = runTestOnMain {
        val state = home(withoutRooms())

        state.openLink("   ")

        assertNull(state.join)
    }

    @Test
    fun joiningByALinkSelectsTheNewRoomWhenTheSheetCloses() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        newcomer.createAccount("Nika")
        val state = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

        state.openLink(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Lisbon trip", "Maya"))
        state.join!!.join()
        runCurrent()
        val joined = checkNotNull(state.join?.ui?.joined)
        state.closeJoin()
        runCurrent()

        assertEquals(joined, state.ui.current)
        assertEquals(listOf("Lisbon trip"), state.ui.rooms.map { it.name })
    }

    private class Arriving(clock: DemoClock, private val full: AppModel, present: Set<AccountId>) : Agent by SampleAgent(clock, full) {
        override val model = MutableStateFlow(only(present))

        fun arrive(friends: List<AccountId>) = model.update { only(setOf(Sample.me) + friends).copy(config = it.config) }

        override suspend fun editConfig(edit: (Config) -> Config) = model.update { it.copy(config = edit(it.config)) }

        private fun only(keep: Set<AccountId>): AppModel = full.copy(
            rooms = full.rooms.map { room -> room.copy(members = room.members.filter { it.account in keep }) },
            cards = full.cards.mapValues { (_, cards) -> cards.filterKeys { it in keep } },
        )
    }

    @Test
    fun theFirstFriendIsHandedOverOnceAndOutlivesTheEndOfTheSamples() = runTestOnMain {
        val agent = Arriving(clock, sampleModel(clock.now(), sampleConfig().copy(samples_gone = false)), setOf(Sample.me))
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(state.ui.samples)
        assertNull(state.ui.handoff)

        agent.arrive(listOf(Sample.nora))
        runCurrent()
        assertTrue(agent.model.value.config.samples_gone)
        assertFalse(state.ui.samples)
        assertEquals(Sample.nora, state.ui.handoff)

        state.handoffShown()
        agent.arrive(listOf(Sample.nora, Sample.jonas))
        runCurrent()
        assertNull(state.ui.handoff)
    }

    @Test
    fun aDeviceThatJoinedByCodeShowsNoExampleFriendsBesideAFriendWhoseAppIsClosed() = runTestOnMain {
        val linked = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false, linking = true)).copy(cards = emptyMap())
        val notYetListed = linked.copy(rooms = linked.rooms.map { it.copy(members = emptyList()) })
        for (model in listOf(linked, notYetListed)) {
            val agent = SampleAgent(clock, model)
            AppState(agent, "0.30.1", backgroundScope) {}
            val state = home(agent)

            assertFalse(state.ui.samples)
            assertNull(state.ui.handoff)
        }
    }

    @Test
    fun aFriendWhoJoinedWhileTheAppWasClosedIsHandedOverOnTheNextStart() = runTestOnMain {
        val agent = Arriving(clock, sampleModel(clock.now(), sampleConfig().copy(samples_gone = false)), setOf(Sample.me, Sample.nora))
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(agent.model.value.config.samples_gone)
        assertEquals(Sample.nora, state.ui.handoff)
    }

    @Test
    fun theInviterOpensInTheirOwnRowWithoutTheSamplesHandingOver() = runTestOnMain {
        val home = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false))
        val invited = home.copy(rooms = home.rooms.map { it.copy(inviter = InviterView(Sample.nora, AccountName("Nora"))) })
        val agent = Arriving(clock, invited, setOf(Sample.me))
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

        agent.arrive(listOf(Sample.nora))
        runCurrent()

        assertTrue(agent.model.value.config.samples_gone)
        assertFalse(state.ui.samples)
        assertNull(state.ui.handoff)
    }

    @Test
    fun samplesShowUntilTheFirstFriendCardAndDoNotComeBack() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        val state = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(state.ui.samples)
        assertNull(state.ui.own)
        val friends = state.sampleHome.cards.filterIsInstance<PersonUi>()
        assertEquals(listOf("Theo", "Ilya", "Maya"), friends.map { it.card.name.value })
        assertTrue(friends.none { it.me })
        assertEquals(listOf(1, 0, 0), friends.map { it.stickers.size })
        val withPosts = friends.filter { sample -> (sample.card.row + sample.card.detail).any { it.widget.kind.showsSeries } }
        assertEquals(listOf("Ilya"), withPosts.map { it.card.name.value })
        assertTrue(withPosts.single().card.posts.isNotEmpty())

        newcomer.createAccount("Nika")
        state.inviteFriend("Friends")
        runCurrent()
        assertEquals(listOf("Friends"), state.ui.rooms.map { it.name })
        assertTrue(state.ui.samples)

        state.openLink(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Lisbon trip", "Maya"))
        state.join!!.join()
        runCurrent()
        assertTrue(state.ui.samples)

        newcomer.advance(5.seconds)
        runCurrent()
        assertFalse(state.ui.samples)

        state.leave(Sample.weekend)
        runCurrent()
        assertEquals(listOf("Friends"), state.ui.rooms.map { it.name })
        assertFalse(state.ui.samples)
    }

    @Test
    fun sampleFriendsKeepLivingWhileTheSamplesShow() = runTestOnMain {
        val state = closing(RoomsState(OnboardingAgent(clock), clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        val opening = state.sampleHome.cards
        backgroundScope.launch { state.sampleHome.cardsState.collect {} }
        var away = false
        var back = false
        repeat(SampleTimeline.LAP.inWholeSeconds.toInt() + 60) {
            clock.advance(1.seconds)
            advanceTimeBy(1.seconds)
            runCurrent()
            val maya = state.sampleHome.cards.last()
            if (maya is SealedUi) {
                away = true
            } else if (away) {
                back = true
            }
        }
        assertTrue(away, "no sample went incognito in a lap")
        assertTrue(back, "the incognito sample did not come back")
        assertTrue(state.sampleHome.cards != opening)
        assertTrue(state.ui.samples)
    }

    @Test
    fun sampleFriendsStandStillWhileNoScreenShowsThemAndCatchUpWhenOneDoes() = runTestOnMain {
        val state = closing(RoomsState(OnboardingAgent(clock), clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        val opening = state.sampleHome.cards

        clock.advance(1.minutes)
        advanceTimeBy(1.minutes)
        assertSame(opening.first(), state.sampleHome.cards.first())

        backgroundScope.launch { state.sampleHome.cardsState.collect {} }
        runCurrent()
        assertNotSame(opening.first(), state.sampleHome.cards.first())
    }

    @Test
    fun aHomeWithoutSamplesKeepsNoTimerRunning() = runTestOnMain {
        val home = SampleHome(clock, Duration.ZERO, gone = true)
        backgroundScope.launch { home.cardsState.collect {} }
        val living = launch { home.live(MutableStateFlow(false)) }

        advanceTimeBy(1.minutes)
        testScheduler.advanceUntilIdle()

        assertEquals(1.minutes.inWholeMilliseconds, testScheduler.currentTime)
        living.cancel()
    }

    @Test
    fun noSampleRowIsBareAtAnyPointOfTheTimeline() {
        (0..2 * SampleTimeline.LAP.inWholeSeconds.toInt() step 5).forEach { at ->
            sampleCards(clock.now(), at.seconds).filterIsInstance<PersonUi>().forEach { sample ->
                val shown = sample.card.row.filter { it.visibility() != Visibility.HIDDEN }
                assertTrue(shown.isNotEmpty(), "${sample.card.name} has a bare row at ${at}s")
                assertTrue(shown.all { it.state is WidgetState.Shown }, "${sample.card.name} shows an empty tile at ${at}s")
            }
        }
    }

    @Test
    fun aSampleGoingIncognitoIsAHiddenRowAndComesBackAsACard() {
        val before = sampleCards(clock.now(), 269.seconds)
        val away = sampleCards(clock.now(), 271.seconds)
        val back = sampleCards(clock.now(), 376.seconds)
        assertTrue(before.all { it is PersonUi })
        assertIs<SealedUi>(away.last())
        assertEquals(before.map { it.account }, away.map { it.account })
        assertTrue(back.all { it is PersonUi })
    }

    @Test
    fun sampleFriendsAreTypedPeopleWithRealReadings() {
        val samples = sampleFriends(clock.now())
        samples.forEach { sample ->
            val card = sample.card
            val views = card.row + card.detail
            val tiles = views.map { it.widget }
            assertNull(card.avatar, "${card.name} has a picture avatar")
            assertTrue(tiles.none { it.text != null }, "${card.name} has a typed note")
            assertTrue(tiles.count { it.battery != null || it.computer != null } <= 1, "${card.name} has more than one device tile")
            val visible = views.filter { it.visibility() != Visibility.HIDDEN }
            assertTrue(visible.all { it.state is WidgetState.Shown }, "${card.name} has a tile with nothing behind it")
            val open = card.detail.map { it.widget.copy(place = null) }
            assertTrue(card.row.none { it.widget.copy(place = null) in open }, "${card.name} repeats a tile")
        }
    }

    @Test
    fun theEditMarkStaysWhileTheNameIsTheGeneratedOne() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        newcomer.createAccount("Quiet Otter")
        newcomer.editConfig { it.copy(generated_name = "Quiet Otter") }
        val state = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(state.ui.renamable)

        state.rename("  ")
        runCurrent()
        assertEquals("Quiet Otter", state.ui.own?.card?.name?.value)

        state.rename(" Nika ")
        runCurrent()
        assertEquals("Nika", state.ui.own?.card?.name?.value)
        assertFalse(state.ui.renamable)
    }

    @Test
    fun aNameTypedOnTheCardReachesARoomWithACardOfItsOwn() = runTestOnMain {
        val agent = SampleAgent(clock)
        agent.editAccount(null) { it.copy(room_cards = it.room_cards.mapValues { (_, card) -> card.copy(name = Sample.ME_NAME) }) }
        val state = home(agent)

        state.rename("Nika B")
        runCurrent()

        val content = checkNotNull(agent.model.value.me).content
        assertTrue(content.room_cards.isNotEmpty())
        for (room in agent.model.value.rooms) assertEquals("Nika B", cardFor(content, room.id).name)
    }

    @Test
    fun anAccountWhoseCardHasNotArrivedHasNoOwnCardYet() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        newcomer.createAccount("Quiet Otter")
        newcomer.editAccount(null) { it.copy(main_card = null) }
        val state = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertNull(state.ui.own)

        newcomer.editAccount(null) { it.copy(main_card = Card(name = "Quiet Otter")) }
        runCurrent()
        assertEquals("Quiet Otter", state.ui.own?.card?.name?.value)
    }

    @Test
    fun anAccountInNoRoomSeesThisDevicesReadingsOnItsOwnCard() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        newcomer.createAccount("Quiet Otter")
        val device = assertNotNull(newcomer.model.value.me).device
        val battery = Widget(battery = BatteryTile(devices = listOf(device.bytes)))
        newcomer.editAccount(null) { it.copy(main_card = Card(name = "Quiet Otter", layout = Layout(row = listOf(battery)))) }
        val state = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }

        val shown = assertNotNull(state.ui.own).card.row.single().state
        assertEquals(listOf("battery"), assertIs<WidgetState.Shown>(shown).elements.values.map { it.element.id })
    }

    @Test
    fun theLaunchEntryPlaysOncePerInstall() = runTestOnMain {
        val newcomer = OnboardingAgent(clock)
        val first = closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }
        assertTrue(first.entry)

        first.entryShown()
        runCurrent()
        assertFalse(first.entry)
        assertFalse(closing(RoomsState(newcomer, clock, awaitedJoin = AwaitedJoin())).also { runCurrent() }.entry)
    }

    @Test
    fun leavingARoomRemovesItFromTheList() = runTestOnMain {
        val state = home()

        state.leave(Sample.office)
        runCurrent()

        assertTrue(Sample.office !in state.ui.rooms.map { it.id })
    }

    @Test
    fun roomsKeepTheModelOrderWhateverIsSelected() = runTestOnMain {
        val state = home()
        val order = state.ui.rooms.map { it.id }

        state.select(Sample.oldCrew)
        runCurrent()
        state.select(Sample.weekend)
        runCurrent()

        assertEquals(order, state.ui.rooms.map { it.id })
        assertEquals(Sample.weekend, state.ui.current)
    }

    @Test
    fun leavingTheCurrentRoomFallsBackToTheFirstOne() = runTestOnMain {
        val state = home()
        state.select(Sample.office)
        runCurrent()

        state.leave(Sample.office)
        runCurrent()

        assertEquals(Sample.friends, state.ui.current)
    }

    @Test
    fun leavingAnotherRoomKeepsTheCurrentOne() = runTestOnMain {
        val state = home()
        state.select(Sample.office)
        runCurrent()

        state.leave(Sample.weekend)
        runCurrent()

        assertEquals(Sample.office, state.ui.current)
    }

    @Test
    fun selectingAnUnknownRoomFallsBackToTheFirstOne() = runTestOnMain {
        val state = home()

        state.select(Sample.office)
        runCurrent()
        state.leave(Sample.office)
        runCurrent()
        state.select(Sample.office)
        runCurrent()

        assertEquals(Sample.friends, state.ui.current)
    }

    private class Listing(clock: DemoClock, private val full: AppModel = sampleModel(clock.now())) : Agent by SampleAgent(clock, full) {
        override val model = MutableStateFlow(full)

        override suspend fun leave(room: RoomId) = drop(room)

        fun drop(room: RoomId) = model.update { it.copy(rooms = it.rooms.filterNot { listed -> listed.id == room }) }

        fun removedBySomeoneElse(room: RoomId) {
            drop(room)
            model.update { it.copy(removedFrom = mapOf(room to RoomName("Gone"))) }
        }

        fun listAgain() = model.update { full }

        fun sessionLost() = model.update { it.copy(me = null, rooms = emptyList()) }
    }

    @Test
    fun aRoomLeftAndListedAgainDoesNotTakeTheScreenBack() = runTestOnMain {
        val agent = Listing(clock)
        val state = home(agent)
        state.select(Sample.office)
        runCurrent()
        state.leave(Sample.office)
        runCurrent()

        agent.listAgain()
        runCurrent()

        assertEquals(Sample.friends, state.ui.current)
    }

    @Test
    fun aRoomSomeoneRemovedMeFromAndListedAgainDoesNotTakeTheScreenBack() = runTestOnMain {
        val agent = Listing(clock)
        val state = home(agent)
        state.select(Sample.office)
        runCurrent()
        agent.removedBySomeoneElse(Sample.office)
        runCurrent()

        agent.listAgain()
        runCurrent()

        assertEquals(Sample.friends, state.ui.current)
    }

    @Test
    fun theRoomShownAfterALeaveStaysWhenTheLeftOneIsListedAboveIt() = runTestOnMain {
        val agent = Listing(clock)
        val state = home(agent)
        state.leave(Sample.friends)
        runCurrent()
        val shown = state.ui.current

        agent.listAgain()
        runCurrent()

        assertEquals(shown, state.ui.current)
    }

    @Test
    fun theCurrentRoomStaysWhenTheSessionDropsTheListForAWhile() = runTestOnMain {
        val agent = Listing(clock)
        val state = home(agent)
        state.select(Sample.office)
        runCurrent()
        agent.sessionLost()
        runCurrent()

        agent.listAgain()
        runCurrent()

        assertEquals(Sample.office, state.ui.current)
    }

    @Test
    fun theRoomStateIsKeptPerRoom() = runTestOnMain {
        val state = home()

        assertTrue(state.roomState(Sample.friends) === state.roomState(Sample.friends))
    }

    @Test
    fun aRoomMutedFromTheRoomListShowsMutedThereAndOnlyForThatRoomUntilUnmuted() = runTestOnMain {
        val agent = SampleAgent(clock)
        val state = home(agent)
        assertTrue(state.ui.rooms.none { it.muted })

        state.setMuted(Sample.weekend, true)
        runCurrent()

        assertEquals(listOf(Sample.weekend.bytes.hex()), agent.model.value.config.muted_rooms)
        assertEquals(setOf(Sample.weekend), state.ui.rooms.filter { it.muted }.mapTo(HashSet()) { it.id })
        state.setMuted(Sample.weekend, true)
        runCurrent()
        assertEquals(1, agent.model.value.config.muted_rooms.size)
        state.setMuted(Sample.weekend, false)
        runCurrent()
        assertTrue(state.ui.rooms.none { it.muted })
        assertEquals(emptyList(), agent.model.value.config.muted_rooms)
    }

    private inner class TryOnAgent(private val source: SampleAgent = withoutRooms()) : Agent by source {
        var writes = 0
        var fails = false
        lateinit var layouts: List<Layout>

        override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
            writes++
            if (fails) throw ClientError.Offline
            source.editAccount(basedOn, edit)
        }

        suspend fun wear(layout: Layout) = source.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }

        suspend fun prepare() {
            val device = checkNotNull(model.value.me).device
            layouts = tryOnLayouts(starterSets(Packs, checkNotNull(model.value.me).devices.first { it.id == device }.kind.builtinSources()).first(), device)
            source.editConfig { it.copy(samples_gone = false) }
            wear(layouts.first())
        }

        fun stored() = model.value.me?.content?.main_card?.layout
    }

    private suspend fun TestScope.tryingOn(agent: TryOnAgent): RoomsState {
        agent.prepare()
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        state.uiState.first { it.tryOn != null }
        return state
    }

    @Test
    fun aComputerTriesOnItsOwnStarterSetAndShowsItsLoadWhereAPhoneShowsTheBattery() = runTestOnMain {
        val agent = TryOnAgent()
        val me = checkNotNull(agent.model.value.me)
        assertEquals(DeviceKind.DEVICE_KIND_DESKTOP, me.devices.first { it.id == me.device }.kind)
        val state = tryingOn(agent)
        agent.wear(firstCardLayouts(DeviceKind.DEVICE_KIND_DESKTOP.builtinSources(), me.device).first())
        runCurrent()

        assertEquals(0, state.ui.tryOn?.page)
        val others = agent.layouts.drop(1).map { it.row + it.detail }
        assertTrue(others.all { tiles -> tiles.any { it.computer != null } && tiles.none { it.battery != null } }, "$others")
    }

    @Test
    fun theTryOnPageIsTheSetTheStoredCardHoldsAndAnEditedCardHasNone() = runTestOnMain {
        val agent = TryOnAgent()
        val state = tryingOn(agent)
        assertEquals(0, state.ui.tryOn?.page)
        assertEquals(4, state.ui.tryOn?.pages?.size)

        agent.wear(agent.layouts[2])
        runCurrent()
        assertEquals(2, state.ui.tryOn?.page)

        agent.wear(agent.layouts[2].copy(row = agent.layouts[2].row.drop(1)))
        runCurrent()
        assertNull(state.ui.tryOn)
    }

    @Test
    fun aJoinedRoomThatStillWaitsIsTheOneShownAfterARestart() = runTestOnMain {
        val home = sampleModel(clock.now())
        val mine = home.rooms.first { it.id == Sample.friends }.let { room -> room.copy(members = room.members.filter { it.account == Sample.me }) }
        val waiting = home.rooms.first { it.id == Sample.bookClub }
        fun opened(vararg rooms: RoomView) = home(SampleAgent(clock, home.copy(rooms = rooms.toList(), cards = emptyMap(), people = emptyMap()))).ui.current

        assertEquals(waiting.id, opened(mine, waiting))
        assertEquals(waiting.id, opened(mine, waiting.copy(refused = true)))
        assertEquals(Sample.weekend, opened(mine, waiting, home.rooms.first { it.id == Sample.weekend }))
    }

    @Test
    fun aRefusedJoinDoesNotSendThePersonBackToTheirOwnRoom() = runTestOnMain {
        val home = sampleModel(clock.now())
        val mine = home.rooms.first { it.id == Sample.friends }.let { room -> room.copy(members = room.members.filter { it.account == Sample.me }) }
        val waiting = home.rooms.first { it.id == Sample.bookClub }
        val before = home.copy(rooms = listOf(mine, waiting), cards = emptyMap(), people = emptyMap())
        val model = MutableStateFlow(before)
        val agent = object : Agent by SampleAgent(clock, before) {
            override val model = model
        }
        val state = closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin()))
        runCurrent()
        assertEquals(waiting.id, state.ui.current)

        model.value = before.copy(rooms = listOf(mine, waiting.copy(refused = true)))
        runCurrent()

        assertEquals(waiting.id, state.ui.current)
    }

    @Test
    fun aRefusedCardIsNamedAfterTheInviterTheInviteNamed() {
        val home = sampleModel(clock.now())
        val stranger = AccountId(ByteString.of(9, 9, 9))
        val refused = home.rooms.first { it.id == Sample.bookClub }
            .copy(joining = true, refused = true, inviter = InviterView(stranger, AccountName("Alice")))

        val ui = checkNotNull(roomUi(home.copy(rooms = listOf(refused), cards = emptyMap()), refused.id, clock.now()))

        assertEquals("Alice", ui.inviterName)
    }

    @Test
    fun theOwnRoomKeepsItsSetsWhileAJoinedRoomWaitsForItsInviter() = runTestOnMain {
        val home = sampleModel(clock.now())
        val mine = home.rooms.first { it.id == Sample.friends }.let { room -> room.copy(members = room.members.filter { it.account == Sample.me }) }
        val waiting = home.rooms.first { it.id == Sample.bookClub }
        val agent = TryOnAgent(SampleAgent(clock, home.copy(rooms = listOf(mine, waiting), cards = emptyMap(), people = emptyMap())))
        val state = tryingOn(agent)

        state.select(waiting.id)
        runCurrent()

        assertEquals(waiting.id, state.ui.current)
        assertEquals(4, state.ui.tryOn?.pages?.size, "the sets left the own room before its page did")
    }

    @Test
    fun aFastSeriesOfPagesWritesOnlyTheLastOne() = runTestOnMain {
        val agent = TryOnAgent()
        val state = tryingOn(agent)

        for (page in 1..3) {
            state.tryOn(page)
            advanceTimeBy(TryOnSettle / 2)
        }
        assertEquals(0, agent.writes)
        advanceTimeBy(TryOnSettle * 2)
        runCurrent()

        assertEquals(1, agent.writes)
        assertEquals(agent.layouts[3], agent.stored())
        assertEquals(3, state.ui.tryOn?.page)
    }

    @Test
    fun aFailedTryOnWriteReturnsToTheStoredPage() = runTestOnMain {
        val agent = TryOnAgent()
        val state = tryingOn(agent)
        agent.fails = true

        state.tryOn(2)
        runCurrent()
        assertEquals(2, state.ui.tryOn?.page)
        advanceTimeBy(TryOnSettle * 2)
        runCurrent()

        assertEquals(1, agent.writes)
        assertEquals(0, state.ui.tryOn?.page)
        assertEquals(agent.layouts.first(), agent.stored())
    }
}
