package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.MediaId
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ExchangeForgottenNoteScenarioTest {
    @Test
    fun aNoteWhoseFinishedUploadTheServerForgotIsSentAgainAndWrittenOnce() = scenario {
        val server = ForgettingServer(harness)
        val ann = harness.device("Ann", wrapMediaHttp = server::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        server.forgetNext.set(true)

        ann.core.media.askForPhoto(exchangePhoto(), room, ann.noteFor(bob, room))

        val note = bob.awaitEntry(room) { it.content.note != null }
        harness.awaitNothingQueued(ann)
        assertEquals(2, server.created.value)
        assertEquals(1, ann.model.value.feed[room].orEmpty().count { it.content.note != null })
        bob.answers(room, note)
        bob.awaitModel(30.seconds) { MediaId(note.senderPhoto()) in it.media.files }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
