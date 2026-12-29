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

class ExchangeForgottenAnswerScenarioTest {
    @Test
    fun anAnswerWhoseFinishedUploadTheServerForgotIsAcceptedAgain() = scenario {
        val server = ForgettingServer(harness)
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device("Bob", wrapMediaHttp = server::wrap).also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        val note = ann.asked(bob, room)
        server.forgetNext.set(true)

        bob.answers(room, note)

        val friends = MediaId(ann.awaitEntry(room) { it.content.answer != null }.answerPhoto())
        harness.awaitNothingQueued(bob)
        assertEquals(2, server.created.value)
        val both = setOf(MediaId(note.senderPhoto()), friends)
        for (device in listOf(ann, bob)) device.awaitModel(30.seconds) { it.media.files.keys == both }
        assertEquals(1, ann.model.value.feed[room].orEmpty().count { it.content.answer != null })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
