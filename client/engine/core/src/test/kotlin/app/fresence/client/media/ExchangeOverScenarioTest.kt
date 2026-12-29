package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.toWire
import fresence.content.v1.Content
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ExchangeOverScenarioTest {
    @Test
    fun anAnsweredExchangePastItsEndLeavesTheRoomAndTheServerFromBothSides() = scenario {
        val ann = person("Ann")
        val bob = person("Bob")
        val room = ann.device.shared(bob.device)
        val note = answered(ann.device, bob.device, room)
        val friends = ann.device.awaitEntry(room) { it.content.answer != null }.answerPhoto()

        val ends = ann.device.core.serverClock.now() + 2.seconds
        ann.device.core.feed.put(room, Content(note = checkNotNull(note.content.note).copy(ends_at = ends.toWire())))

        assertGone(ann, bob, room, note, friends)
    }

    @Test
    fun aPublishedAnsweredNoteTornByItsSenderTakesBothPhotosAndTheAnswer() = scenario {
        val ann = person("Ann")
        val bob = person("Bob")
        val room = ann.device.shared(bob.device)
        val note = answered(ann.device, bob.device, room)
        val friends = ann.device.awaitEntry(room) { it.content.answer != null }.answerPhoto()

        ann.device.core.tear(room, bob.device.account(), StickerId(note.slot))

        assertGone(ann, bob, room, note, friends)
    }

    private class Person(val device: TestDevice, val deleted: MutableStateFlow<List<ByteString>>)

    private suspend fun person(name: String): Person {
        val deleted = MutableStateFlow(emptyList<ByteString>())
        val device = harness.device(name, wrapMediaService = { it.recordingDeletes(deleted) }).also { it.createAccount(name) }
        return Person(device, deleted)
    }

    private suspend fun answered(ann: TestDevice, bob: TestDevice, room: RoomId): FeedEntry {
        val note = ann.asked(bob, room)
        bob.answers(room, note)
        for (device in listOf(ann, bob)) device.awaitModel(30.seconds) { it.media.files.size == 2 }
        return note
    }

    private suspend fun assertGone(ann: Person, bob: Person, room: RoomId, note: FeedEntry, friends: ByteString) {
        for (person in listOf(ann, bob)) {
            person.device.awaitModel(30.seconds) { m ->
                m.feed[room].orEmpty().none { it.content.note != null || it.content.answer != null } && m.media.files.isEmpty()
            }
            harness.awaitOutside("the photo deleted", 15.seconds, { person.deleted.value }) { it.isNotEmpty() }
            harness.awaitNothingQueued(person.device)
        }
        assertEquals(listOf(note.senderPhoto()), ann.deleted.value)
        assertEquals(listOf(friends), bob.deleted.value)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
