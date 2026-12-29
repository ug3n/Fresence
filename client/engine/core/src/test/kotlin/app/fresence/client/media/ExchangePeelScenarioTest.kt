package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.FeedEntry
import app.fresence.model.PendingKind
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

class ExchangePeelScenarioTest {
    @Test
    fun aPeelOnTheLaptopDropsTheAnswerThePhoneHasQueued() = scenario {
        val scene = scene()
        scene.link.down.value = true
        scene.phone.answers(scene.room, scene.note)

        scene.laptop.core.peel(scene.room, StickerId(scene.note.slot))

        harness.awaitNothingQueued(scene.phone)
        scene.link.down.value = false
        scene.assertNothingSent()
    }

    @Test
    fun anAnswerTakenAfterThePeelWasHeardOfIsNotSent() = scenario {
        val scene = scene()
        scene.laptop.core.peel(scene.room, StickerId(scene.note.slot))
        scene.phone.awaitModel(30.seconds) { m -> m.feed[scene.room].orEmpty().none { it.content.note != null } }

        scene.phone.answers(scene.room, scene.note)

        harness.awaitNothingQueued(scene.phone)
        scene.assertNothingSent()
    }

    private class Scene(val ann: TestDevice, val phone: TestDevice, val laptop: TestDevice, val link: MediaLink, val room: RoomId, val note: FeedEntry) {
        suspend fun assertNothingSent() {
            ann.awaitModel(30.seconds) { m -> m.feed[room].orEmpty().none { it.content.note != null } && m.media.files.isEmpty() }
            laptop.sendsThroughTheRoomTo(ann, room)
            assertEquals(emptyList(), link.created())
            assertEquals(emptyList(), phone.model.value.pending.filter { it.kind == PendingKind.Sticker })
            assertEquals(emptyList(), ann.model.value.feed[room].orEmpty().filter { it.content.answer != null })
        }
    }

    private suspend fun scene(): Scene {
        val link = MediaLink()
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val phone = harness.device("Bob", wrapMediaHttp = link::wrap).also { it.createAccount("Bob") }
        val laptop = harness.device("Bob's laptop").also { it.joinAccountOf(phone) }
        val room = ann.createRoom("Home")
        phone.joinAndWait(ann.invite(room, 1, 1.days))
        ann.awaitModel { m -> m.rooms.firstOrNull { it.id == room }?.members.orEmpty().size == 2 }
        val note = ann.asked(phone, room)
        laptop.awaitEntry(room) { it.content.note != null }
        return Scene(ann, phone, laptop, link, room, note)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
