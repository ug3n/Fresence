package app.fresence.ui.rooms

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.Connection
import app.fresence.model.FeedEntry
import app.fresence.model.ModelSource
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.WidgetState
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.model.presenceOf
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.time.mediaPosition
import app.fresence.uikit.time.mediaProgress
import fresence.content.v1.Content
import fresence.content.v1.Incognito
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.Value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class RoomStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun TestScope.room(id: RoomId = Sample.friends, on: SampleAgent = agent) = closing(RoomState(on, id, clock)).also { runCurrent() }

    @Test
    fun myCardComesFirstAndADeletedMemberHasNoCard() = runTestOnMain {
        val ui = checkNotNull(room().ui)

        assertEquals("Friends", ui.name)
        assertEquals(Sample.me, ui.cards.first().account)
        assertTrue((ui.cards.first() as PersonUi).me)
        assertTrue(ui.cards.none { it.account == Sample.mira })
        assertFalse(ui.updateNeeded)
        assertFalse(ui.joining)
    }

    @Test
    fun everyCardCarriesTheDevicesOfItsAccountForTheHeaderBadges() = runTestOnMain {
        val model = agent.model.value
        val cards = checkNotNull(room().ui).cards.filterIsInstance<PersonUi>()

        assertEquals(checkNotNull(model.me).devices, cards.first { it.me }.devices)
        cards.filter { !it.me }.forEach { assertEquals(model.people.getValue(it.account).devices, it.devices) }
    }

    @Test
    fun aFriendNoStreamHasSpokenOfReadsUnknownNotOffline() = runTestOnMain {
        val model = agent.model.value
        val cold = model.copy(people = model.people.mapValues { (_, p) -> p.copy(online = null, lastSeen = null) })

        assertEquals(MemberPresence.Unknown, presenceOf(cold, Sample.friends, Sample.sasha, clock.now()))
    }

    @Test
    fun aMemberInIncognitoIsOneSealedRowWithTheirNote() = runTestOnMain {
        val jonas = checkNotNull(room().ui).cards.single { it.account == Sample.jonas }

        assertEquals(SealedUi(Sample.jonas, "Jonas", SealedWhy.Hidden("In class")), jonas)
    }

    @Test
    fun myCardInIncognitoIsHiddenAndKeepsNoTiles() = runTestOnMain {
        agent.editAccount(null) { it.copy(incognito = Incognito(note = "In class")) }
        val mine = checkNotNull(room().ui).cards.first() as PersonUi

        assertEquals(MemberPresence.Hidden, mine.presence)
        assertNotNull(mine.card.sealed)
        assertTrue(mine.card.row.isEmpty())
    }

    @Test
    fun aValuePastItsValidityLeavesItsTileOffline() = runTestOnMain {
        val ilya = checkNotNull(room().ui).cards.single { it.account == Sample.ilya } as PersonUi

        assertTrue(ilya.card.row.any { (it.state as? WidgetState.Shown)?.offline == true })
    }

    @Test
    fun aRoomWaitingForItsKeysShowsMyCardAndTheRowOfItsInviter() = runTestOnMain {
        val ui = checkNotNull(room(Sample.bookClub).ui)

        assertTrue(ui.joining)
        assertEquals(Sample.me, ui.cards.first().account)
        assertEquals(listOf(SealedUi(Sample.sasha, "Sasha", SealedWhy.KeyMissing(online = true, joining = true))), ui.cards.drop(1))
    }

    @Test
    fun aRoomThatNeedsANewerClientKeepsItsCardsAndSaysSo() = runTestOnMain {
        val ui = checkNotNull(room(Sample.oldCrew).ui)

        assertTrue(ui.updateNeeded)
        assertEquals(Sample.me, ui.cards.first().account)
    }

    @Test
    fun aFriendWhoJoinedAndWentOfflineBeforeTheirFirstCardIsARowInsteadOfNobody() = runTestOnMain {
        val model = sampleModel(clock.now())
        val cards = model.cards.getValue(Sample.friends) - Sample.theo
        val people = model.people + (Sample.theo to model.people.getValue(Sample.theo).copy(online = false))
        val cardless = SampleAgent(clock, model.copy(cards = model.cards + (Sample.friends to cards), people = people))

        val theo = checkNotNull(room(on = cardless).ui).cards.single { it.account == Sample.theo }

        assertEquals(SealedUi(Sample.theo, null, SealedWhy.KeyMissing(online = false)), theo)
    }

    @Test
    fun aCardWithoutTheKeyIsASealedRowThatOpensWhenTheyComeOnline() = runTestOnMain {
        val model = sampleModel(clock.now())
        val cards = model.cards.getValue(Sample.friends)
        val sealed = cards.getValue(Sample.theo).copy(sealed = true)
        val keyless = SampleAgent(clock, model.copy(cards = model.cards + (Sample.friends to (cards + (Sample.theo to sealed)))))

        val theo = checkNotNull(room(on = keyless).ui).cards.single { it.account == Sample.theo }

        assertEquals(SealedUi(Sample.theo, "Theo", SealedWhy.KeyMissing(online = true)), theo)
    }

    @Test
    fun aSealedRowDoesNotCallAFriendOnlineWhileThisDeviceHasNoConnection() = runTestOnMain {
        val model = sampleModel(clock.now()).copy(connection = Connection.ServerDown(clock.now()))
        val cut = SampleAgent(clock, model)

        val sasha = checkNotNull(room(Sample.bookClub, on = cut).ui).cards.single { it.account == Sample.sasha }

        assertEquals(SealedUi(Sample.sasha, "Sasha", SealedWhy.KeyMissing(online = false, joining = true)), sasha)
    }

    @Test
    fun aFriendWhoIsNotOnlineKeepsTheTrackWithoutItsProgressOrPlaying() {
        val model = agent.model.value
        val maya = model.people.getValue(Sample.maya)
        val away = model.copy(people = model.people + (Sample.maya to maya.copy(online = false, lastSeen = clock.now())))
        fun tracks(of: AppModel) = checkNotNull(roomUi(of, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>()
            .first { it.account == Sample.maya }
            .let { it.card.row + it.card.detail }
            .flatMap { (it.state as? WidgetState.Shown)?.elements?.values.orEmpty() }
            .mapNotNull { it.element.media }

        val online = tracks(model)
        val gone = tracks(away)

        assertTrue(online.any { it.playing && mediaProgress(it, clock.now()) != null })
        assertEquals(online.map { Triple(it.title, it.artist, it.art_url) }, gone.map { Triple(it.title, it.artist, it.art_url) })
        assertTrue(gone.none { it.playing || mediaPosition(it, clock.now()) != null })
    }

    @Test
    fun cardsShowTheFoldedStackWithTheViewersOwnQueuedNotesAsPending() {
        val model = agent.model.value
        val feed = model.feed.getValue(Sample.friends)
        val sample = feed.first { it.content.note?.target == Sample.theo.bytes }
        var seq = feed.maxOf { it.seq }
        fun note(by: AccountId, on: AccountId, id: Int, sticker: Sticker = checkNotNull(sample.content.note?.sticker), pending: Boolean = false): FeedEntry {
            val made = sticker.copy(id = ByteArray(STICKER_ID_BYTES) { id.toByte() }.toByteString())
            seq++
            return sample.copy(
                author = by,
                slot = made.id,
                seq = seq,
                firstSeq = seq,
                content = Content(note = Note(target = on.bytes, sticker = made)),
                pending = pending,
            )
        }
        val invalid = checkNotNull(sample.content.note?.sticker).copy(paper = Paper.PAPER_UNSPECIFIED)
        val queued = note(Sample.me, Sample.theo, 1, pending = true)
        val altered = model.copy(
            feed = mapOf(Sample.friends to feed + note(Sample.maya, Sample.theo, 2, invalid) + note(Sample.theo, Sample.me, 3, invalid) + queued),
        )

        val ui = checkNotNull(roomUi(altered, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>()
        val own = ui.first { it.me }
        val theo = ui.first { it.account == Sample.theo }
        assertEquals(2, own.stickers.size)
        assertEquals(4, theo.stickers.size)
        assertEquals(listOf(null, null), own.stickers.map { it.owner })
        assertEquals(setOf(theo.card.name.value), theo.stickers.map { it.owner }.toSet())
        assertTrue((own.stickers + theo.stickers).all { it.author != null })
        assertEquals(queued.slot, theo.stickers.last().sticker.id)
        assertEquals(listOf(false, false, false, true), theo.stickers.map { it.pending })
        assertTrue(theo.canTear)

        val crowd = (10..16).map { note(Sample.jonas, Sample.theo, it) }
        val waitingOfMaya = note(Sample.maya, Sample.theo, 20)
        val waitingOfMine = note(Sample.me, Sample.theo, 21)
        val full = model.copy(feed = mapOf(Sample.friends to feed + crowd + waitingOfMaya + waitingOfMine))
        val crowded = checkNotNull(roomUi(full, Sample.friends, clock.now())).cards.filterIsInstance<PersonUi>().first { it.account == Sample.theo }
        assertEquals(11, crowded.stickers.size)
        assertEquals(waitingOfMine.slot, crowded.stickers.last().sticker.id)
        assertTrue(crowded.stickers.last().pending)
        assertTrue(crowded.stickers.none { it.sticker.id == waitingOfMaya.slot })
        assertTrue(crowded.canTear)
    }

    @Test
    fun aRoomThatLeftTheModelClosesThePage() = runTestOnMain {
        val state = room(Sample.weekend)
        assertNotNull(state.ui)

        agent.leave(Sample.weekend)
        runCurrent()

        assertNull(state.ui)
    }

    private class CountedClock(private val clock: Clock) : Clock {
        var reads = 0

        override fun now(): Instant = clock.now().also { reads++ }
    }

    private class Models(first: AppModel) : ModelSource {
        override val model = MutableStateFlow(first)
    }

    private fun AppModel.renamed(room: RoomId, account: AccountId, name: String): AppModel {
        val here = cards.getValue(room)
        val card = here.getValue(account)
        return copy(cards = cards + (room to (here + (account to card.copy(card = card.card.copy(name = name))))))
    }

    @Test
    fun aRoomOnScreenIsNotDrawnAgainForAChangeInAnotherRoom() = runTestOnMain {
        val source = Models(agent.model.value)
        val counted = CountedClock(clock)
        val state = closing(RoomState(source, Sample.friends, counted))
        backgroundScope.launch { state.uiState.collect {} }
        runCurrent()
        counted.reads = 0

        repeat(5) { n ->
            source.model.update { it.renamed(Sample.office, Sample.anton, "Anton $n").copy(syncedAt = clock.now(), pushed = mapOf("n$n" to Value())) }
            runCurrent()
        }
        assertEquals(0, counted.reads)

        source.model.update { it.renamed(Sample.friends, Sample.theo, "Theodor") }
        runCurrent()
        assertEquals(1, counted.reads)
        assertEquals("Theodor", (state.uiState.value?.cards?.single { it.account == Sample.theo } as PersonUi).card.name.value)
    }

    @Test
    fun aRoomNobodyLooksAtFollowsNothingAndIsPresentWhenItIsBack() = runTestOnMain {
        val source = Models(agent.model.value)
        val counted = CountedClock(clock)
        val state = closing(RoomState(source, Sample.friends, counted))
        val shown = backgroundScope.launch { state.uiState.collect {} }
        runCurrent()
        shown.cancel()
        runCurrent()
        counted.reads = 0

        repeat(5) { n ->
            source.model.update { it.renamed(Sample.friends, Sample.theo, "Theo $n") }
            testScheduler.advanceTimeBy(60_000L)
            runCurrent()
        }
        assertEquals(0, counted.reads)

        state.catchUp()
        assertEquals("Theo 4", (state.uiState.value?.cards?.single { it.account == Sample.theo } as PersonUi).card.name.value)
    }

    @Test
    fun aRoomReadsNothingOfTheModelBesideWhatItFollows() {
        val model = agent.model.value
        val friends = model.cards.getValue(Sample.friends)
        val variants = listOf(
            model,
            model.copy(cards = model.cards + (Sample.friends to friends - Sample.theo)),
            model.copy(cards = model.cards + (Sample.friends to friends - Sample.me)),
            model.copy(cards = emptyMap()),
            model.copy(connection = Connection.ServerDown(clock.now())),
            model.copy(me = null),
        )
        for (each in variants) {
            for (room in each.rooms) assertEquals(roomUi(each, room.id, clock.now()), roomUi(each.about(room.id), room.id, clock.now()), room.name.value)
        }
    }

    @Test
    fun aBatteryReadingTwoDaysOldStaysOnTheCardAsOffline() = runTestOnMain {
        val state = room()
        agent.advance(2.days)
        testScheduler.advanceTimeBy(60_000L)
        runCurrent()

        val ilya = checkNotNull(state.ui).cards.single { it.account == Sample.ilya } as PersonUi
        val battery = ilya.card.row.first()
        val shown = assertIs<WidgetState.Shown>(battery.state)
        assertTrue(shown.offline)
        assertTrue(battery.batteries.single().offline)
        assertNotNull(battery.batteries.single().element?.element?.battery)
    }
}
