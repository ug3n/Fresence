package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.StickerId
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private val LIFE = 2.seconds..2.seconds

class ExchangeFriendOfflineScenarioTest {
    @Test
    fun aQueuedAnswerStopsTheFriendsOwnTimer() = scenario {
        val link = MediaLink()
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device("Bob", wrapMediaHttp = link::wrap, exchangeLifeOnceSeen = LIFE).also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        ann.core.media.askForPhoto(exchangePhoto(), room, ann.noteFor(bob, room))
        ann.core.media.askForPhoto(exchangePhoto(), room, ann.noteFor(bob, room, OTHER_STICKER_ID))
        val answered = bob.awaitEntry(room) { it.slot == STICKER_ID }
        val left = bob.awaitEntry(room) { it.slot == OTHER_STICKER_ID }
        link.down.value = true

        for (note in listOf(answered, left)) {
            bob.core.exchangeInFront(room, bob.account(), StickerId(note.slot), viewfinder = true)
        }
        bob.answers(room, answered)

        val peeled = ann.awaitEntry(room) { it.content.hidden != null }
        assertEquals(listOf(OTHER_STICKER_ID), peeled.hiddenStickers())
        assertEquals(2, bob.core.stores.sync.state.value.exchange_ends.size)
        link.down.value = false
        ann.awaitEntry(room) { it.content.answer != null }
        harness.awaitNothingQueued(bob)
        assertEquals(listOf(OTHER_STICKER_ID), checkNotNull(bob.core.feed.own(room, "hidden")?.hidden).authors.flatMap { it.ids })
        assertEquals(listOf(STICKER_ID), ann.model.value.feed[room].orEmpty().filter { it.content.note != null }.map { it.slot })
    }

    @Test
    fun aPhotoTakenOfflineWaitsBesideTheClosedOneAndBothOpenAfterARestart() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.shared(bob)
        val note = ann.asked(bob, room)
        val senders = MediaId(note.senderPhoto())
        harness.setOffline(true)
        bob.answers(room, note)
        bob.stop()

        val cold = harness.device("Bob", home = bob.home)

        cold.awaitModel { m ->
            val waiting = m.feed[room].orEmpty().singleOrNull { it.pending && it.content.answer != null }
            waiting != null && MediaId(waiting.answerPhoto()) in m.media.files
        }
        assertTrue(senders !in cold.model.value.media.files)
        harness.setOffline(false)
        val friends = MediaId(ann.awaitEntry(room) { it.content.answer != null }.answerPhoto())
        for (device in listOf(ann, cold)) device.awaitModel(30.seconds) { it.media.files.keys == setOf(senders, friends) }
    }

    private fun FeedEntry.hiddenStickers() = content.hidden?.authors.orEmpty().flatMap { it.ids }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
