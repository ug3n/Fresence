package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.MediaId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ExchangeForgottenUploadScenarioTest {
    @Test
    fun aNoteWhoseFinishedUploadTheServerForgotIsSentAgainAndWrittenOnce() = scenario {
        val server = ForgettingServer()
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

    @Test
    fun anAnswerWhoseFinishedUploadTheServerForgotIsAcceptedAgain() = scenario {
        val server = ForgettingServer()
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

    // The reply to the finished upload is lost, and by the retry the server has forgotten the upload.
    private class ForgettingServer {
        val forgetNext = AtomicBoolean()
        val created = MutableStateFlow(0)

        fun wrap(http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
            val method = chain.request().method
            if (method == "POST") created.update { it + 1 }
            val answer = chain.proceed(chain.request())
            if (method == "PATCH" && forgetNext.compareAndSet(true, false)) {
                answer.close()
                harness.sql("DELETE FROM media.uploads")
                throw IOException("the reply is lost")
            }
            answer
        }.build()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
