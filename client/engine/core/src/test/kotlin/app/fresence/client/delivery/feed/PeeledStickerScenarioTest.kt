package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.PendingTarget
import app.fresence.model.STICKER_ID_BYTES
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
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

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
        val since = bob.awaitModel(30.seconds) { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
            .rooms.single { it.id == room }.members.single { it.account == annId }.sinceEpoch
        val id = ByteArray(STICKER_ID_BYTES) { 1 }.toByteString()
        val now = bob.core.serverClock.now()
        val text = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
        val question = Sticker(id = id, made_at = now.toWire(), paper = Paper.PAPER_YELLOW, items = listOf(text))
        val photo = Photo(media_id = id, key = ByteArray(32) { 1 }.toByteString())
        val ends = now + 7.days

        bob.core.feed.put(
            room,
            Content(note = Note(annId.bytes, question, since, ends_at = ends.toWire(), exchange = Exchange(photo))),
        )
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

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
