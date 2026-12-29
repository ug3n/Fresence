package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.stickerStacks
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

class ExchangeRejoinScenarioTest {
    @Test
    fun aFriendWhoRejoinedWhileTheSenderWasAwayGetsNoNoteAndThePhotoIsFreed() = scenario {
        val (ann, bob, cara) = harness.people("Ann", "Bob", "Cara")
        val room = ann.shared(bob)
        cara.joinAndWait(ann.invite(room, 1, 1.days))
        val note = ann.asked(bob, room)
        val again = cara.invite(room, 1, 1.days)
        cara.awaitEntry(room) { it.content.note != null }
        ann.stop()

        bob.leave(room)
        cara.awaitModel(30.seconds) { m -> m.rooms.single { it.id == room }.members.size == 2 }
        bob.joinAndWait(again)

        val deleted = MutableStateFlow(emptyList<ByteString>())
        val back = harness.device("Ann", home = ann.home, wrapMediaService = { it.recordingDeletes(deleted) })

        back.awaitModel(30.seconds) { m -> m.feed[room].orEmpty().none { it.content.note != null } && m.media.files.isEmpty() }
        harness.awaitOutside("the photo deleted", 15.seconds, { deleted.value }) { it.isNotEmpty() }
        harness.awaitNothingQueued(back)
        assertEquals(listOf(note.senderPhoto()), deleted.value)
        assertEquals(null, back.core.feed.own(room, "note/${note.slot.hex()}")?.note)
        back.sendsThroughTheRoomTo(bob, room)
        assertEquals(1, bob.model.value.stickerStacks(room)[bob.account()]?.shown?.size)
        assertEquals(emptyList(), bob.model.value.feed[room].orEmpty().filter { it.content.note?.exchange != null })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
