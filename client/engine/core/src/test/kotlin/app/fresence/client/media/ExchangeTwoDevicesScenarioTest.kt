package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ExchangeTwoDevicesScenarioTest {
    @Test
    fun ofTwoAnswersFromTwoDevicesTheFirstStaysEverywhere() = scenario {
        val (phoneLink, tabletLink) = List(2) { MediaLink() }
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val phone = harness.device("Bob", wrapMediaHttp = phoneLink::wrap).also { it.createAccount("Bob") }
        val tablet = harness.device("Bob's tablet", wrapMediaHttp = tabletLink::wrap).also { it.joinAccountOf(phone) }
        val room = ann.shared(phone)
        val note = ann.asked(phone, room)
        tablet.awaitEntry(room) { it.content.note != null }
        phoneLink.down.value = true
        tabletLink.down.value = true
        phone.answers(room, note)
        tablet.answers(room, note)

        phoneLink.down.value = false
        val first = ann.awaitEntry(room) { it.content.answer != null }.answerPhoto()
        tablet.awaitEntry(room) { it.content.answer != null }
        assertEquals(listOf(first), tablet.answersShown(room))
        tabletLink.down.value = false
        harness.awaitNothingQueued(tablet)
        assertEquals(1, tabletLink.created().size)
        tablet.sendsThroughTheRoomTo(ann, room)
        ann.sendsThroughTheRoomTo(phone, room)

        for (device in listOf(ann, phone, tablet)) assertEquals(listOf(first), device.answersShown(room))
        val both = setOf(MediaId(note.senderPhoto()), MediaId(first))
        for (device in listOf(ann, phone)) device.awaitModel(30.seconds) { it.media.files.keys == both }
        tablet.awaitModel(30.seconds) { it.media.files.keys.containsAll(both) }
    }

    @Test
    fun aNewDeviceOfTheFriendGetsBothPhotosAndTakesNothingBack() = scenario {
        val deleted = MutableStateFlow(emptyList<ByteString>())
        val ann = harness.device("Ann", wrapMediaService = { it.recordingDeletes(deleted) }).also { it.createAccount("Ann") }
        val phone = harness.device("Bob", wrapMediaService = { it.recordingDeletes(deleted) }).also { it.createAccount("Bob") }
        val room = ann.shared(phone)
        val note = ann.asked(phone, room)
        phone.answers(room, note)
        val friends = ann.awaitEntry(room) { it.content.answer != null }.answerPhoto()
        ann.stop()

        val tablet = harness.device("Bob's tablet", wrapMediaService = { it.recordingDeletes(deleted) }).also { it.joinAccountOf(phone) }

        assertTrue(tablet.awaitEntry(room) { it.content.note != null }.forwarded)
        assertEquals(friends, tablet.awaitEntry(room) { it.content.answer != null }.answerPhoto())
        tablet.awaitModel(30.seconds) { it.media.files.keys == setOf(MediaId(note.senderPhoto()), MediaId(friends)) }
        val again = harness.device("Ann", home = ann.home, wrapMediaService = { it.recordingDeletes(deleted) })
        tablet.sendsThroughTheRoomTo(again, room)
        harness.awaitNothingQueued(tablet)
        assertEquals(listOf(friends), again.answersShown(room))
        assertEquals(emptyList(), deleted.value)
    }

    private fun TestDevice.answersShown(room: RoomId): List<ByteString> =
        model.value.feed[room].orEmpty().filter { it.content.answer != null }.map { it.answerPhoto() }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
