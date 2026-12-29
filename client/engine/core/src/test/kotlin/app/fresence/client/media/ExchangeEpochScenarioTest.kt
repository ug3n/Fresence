package app.fresence.client.media

import app.fresence.client.Hold
import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.MediaId
import fresence.rooms.v1.RoomServiceClient
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

class ExchangeEpochScenarioTest {
    @Test
    fun anAnswerQueuedAcrossANewEpochLeavesInItWithoutASecondUpload() = scenario {
        val link = MediaLink()
        val hold = Hold()
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device(
            "Bob",
            wrapMediaHttp = link::wrap,
            wrapRoomService = { real ->
                object : RoomServiceClient by real {
                    override fun SendMessage() = hold.on(real.SendMessage())
                }
            },
        ).also { it.createAccount("Bob") }
        val cleo = harness.device("Cleo").also { it.createAccount("Cleo") }
        val room = ann.shared(bob)
        val note = ann.asked(bob, room)

        hold.overtake({ bob.answers(room, note) }) {
            harness.awaitOutbox(bob, "the answer waiting to leave") { it.exchanges.isEmpty() && it.writes.isNotEmpty() }
            cleo.joinAndWait(ann.invite(room, 1, 1.days))
        }

        val friends = MediaId(ann.awaitEntry(room) { it.content.answer != null }.answerPhoto())
        cleo.awaitModel(30.seconds) { it.media.files.keys == setOf(MediaId(note.senderPhoto()), friends) }
        harness.awaitNothingQueued(bob)
        assertEquals(1, link.created().size)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
