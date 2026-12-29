package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.PendingTarget
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerExchange
import app.fresence.model.StickerId
import app.fresence.model.stickerStacks
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val TTL = 1.days

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun photo(seed: Int): Photo =
    Photo(media_id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(), key = ByteArray(32) { seed.toByte() }.toByteString())

private suspend fun TestDevice.askExchange(room: RoomId, target: AccountId, id: ByteString, photo: Photo, ends: Instant) {
    val since = awaitModel(30.seconds) { m -> m.rooms.any { it.id == room && it.members.any { member -> member.account == target } } }
        .rooms.single { it.id == room }.members.single { it.account == target }.sinceEpoch
    val text = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
    val question = Sticker(id = id, made_at = core.serverClock.now().toWire(), paper = Paper.PAPER_YELLOW, items = listOf(text))
    core.feed.put(room, Content(note = Note(target.bytes, question, since, ends_at = ends.toWire(), exchange = Exchange(photo))))
}

class PeeledStickerScenarioTest {
    @Test
    fun twoStickersPeeledOfflineStayPeeled() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val note = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))))
        val first = bob.stick(room, annId, note)
        val second = bob.stick(room, annId, note)
        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().size == 2 }

        harness.setOffline(true)
        ann.peel(room, StickerId(first.id))
        ann.peel(room, StickerId(second.id))

        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().isEmpty() }
        harness.setOffline(false)
    }

    @Test
    fun aRemovalOfAStickerThatNeverReachedTheRoomShowsNothingToAnyone() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val note = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))))
        bob.awaitModel(30.seconds) { m -> m.rooms.any { it.id == room && it.members.size == 2 } }

        harness.setOffline(true)
        val unsent = bob.stick(room, annId, note)
        bob.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().size == 1 }
        bob.tear(room, annId, StickerId(unsent.id))
        harness.setOffline(false)

        bob.awaitModel(30.seconds) { m -> m.pending.none { it.target is PendingTarget.Sticker } }
        val next = bob.stick(room, annId, note)
        val seen = ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().any { it.sticker.id == next.id } }

        assertEquals(listOf(next.id), seen.stickerStacks(room)[annId]?.let { it.shown + it.waiting }.orEmpty().map { it.sticker.id })
    }

    @Test
    fun anExchangeOpensForBothWithTheAnswerAndLeavesBothCardsAtItsEnd() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val bobId = bob.account()
        val id = ByteArray(STICKER_ID_BYTES) { 1 }.toByteString()
        val photo = photo(1)
        val ends = bob.core.serverClock.now() + 7.days

        bob.askExchange(room, annId, id, photo, ends)
        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange?.opened == false }
        ann.core.feed.put(room, Content(answer = Answer(author = bobId.bytes, sticker = id, photo = PhotoAnswer(photo))))

        for (person in listOf(ann, bob)) {
            person.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange?.opened == true }
        }
        for (person in listOf(ann, bob)) {
            person.core.serverClock.learn(ends)
            person.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().isEmpty() }
        }
    }

    @Test
    fun aMemberJoiningBetweenTheNoteAndTheAnswerOrAfterItSeesTheExchangeAsItStands() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val bobId = bob.account()
        val id = ByteArray(STICKER_ID_BYTES) { 1 }.toByteString()
        val asked = photo(1)
        val answered = photo(2)
        bob.askExchange(room, annId, id, asked, bob.core.serverClock.now() + 7.days)
        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange != null }
        bob.stop()

        val cleo = harness.person("Cleo")
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        val closed = cleo.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange != null }
        assertEquals(StickerExchange(asked), closed.stickerStacks(room).getValue(annId).shown.single().exchange)

        ann.core.feed.put(room, Content(answer = Answer(author = bobId.bytes, sticker = id, photo = PhotoAnswer(answered))))
        cleo.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange?.opened == true }

        val dan = harness.person("Dan")
        dan.joinAndWait(ann.invite(room, 1, TTL))
        for (person in listOf(cleo, dan)) {
            val open = person.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown?.singleOrNull()?.exchange?.opened == true }
                .stickerStacks(room).getValue(annId).shown.single().exchange
            assertEquals(asked to answered, open?.senderPhoto to open?.answer?.photo)
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
