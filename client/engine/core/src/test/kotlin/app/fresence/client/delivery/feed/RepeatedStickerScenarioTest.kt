package app.fresence.client.delivery.feed

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.AccountId
import app.fresence.model.RoomId
import app.fresence.model.stickerStacks
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

private val TTL = 1.days
private val NOTE = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))))

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun CoroutineScope.arrivalsOf(device: TestDevice): MutableStateFlow<List<ByteString>> {
    val seen = MutableStateFlow(emptyList<ByteString>())
    launch(start = CoroutineStart.UNDISPATCHED) { device.core.stickerArrivals.collect { arrival -> seen.update { it + arrival.sticker.id } } }
    return seen
}

private suspend fun MutableStateFlow<List<ByteString>>.until(id: ByteString): List<ByteString> =
    awaitWhere(AWAIT_CEILING, "the arrival of ${id.hex()}", { "arrived ${it.map(ByteString::hex)}" }) { id in it }

private suspend fun TestDevice.awaitRoom(room: RoomId) {
    awaitModel(what = "the room synced") { room in it.feedSyncedAt }
}

private suspend fun TestDevice.awaitSticker(room: RoomId, owner: AccountId, id: ByteString) {
    awaitModel(what = "the sticker ${id.hex()}") { m -> m.stickerStacks(room)[owner]?.shown.orEmpty().any { it.sticker.id == id } }
}

class RepeatedStickerScenarioTest {
    @Test
    fun aRepeatOfAKnownStickerArrivesOnNeitherDeviceEvenAfterARestart() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        val phone = harness.device("Bob phone")
        bob.addDevice(phone.showDeviceCode())
        phone.awaitRoom(room)
        val atBob = arrivalsOf(bob)
        val atPhone = arrivalsOf(phone)
        val known = ann.stick(room, bobId, NOTE).id
        atBob.until(known)
        atPhone.until(known)
        phone.stop()

        val cleo = harness.person("Cleo")
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.awaitSticker(room, bobId, known)
        val back = harness.device("Bob phone", home = phone.home, start = false)
        val atBack = arrivalsOf(back)
        back.core.start()
        val control = ann.stick(room, bobId, NOTE).id

        assertEquals(listOf(known, control), atBob.until(control))
        assertEquals(listOf(control), atBack.until(control))
        coroutineContext.cancelChildren()
    }

    @Test
    fun aNewlyLinkedDeviceIsNotNotifiedOfARepeatedOldSticker() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        val old = ann.stick(room, bobId, NOTE).id
        bob.awaitSticker(room, bobId, old)
        ann.stop()

        val phone = harness.device("Bob phone")
        val atPhone = arrivalsOf(phone)
        bob.addDevice(phone.showDeviceCode())
        phone.awaitRoom(room)
        val back = harness.device("Ann", home = ann.home)
        phone.awaitSticker(room, bobId, old)
        val control = back.stick(room, bobId, NOTE).id

        assertEquals(listOf(control), atPhone.until(control), "old=${old.hex()}")
        coroutineContext.cancelChildren()
    }

    @Test
    fun aDeviceThatWasOfflineAndSeesOnlyTheRepeatIsNotifiedOnce() = scenario {
        val ann = harness.device("Ann", clock = WallJumpClock().apply { by = (-10).minutes })
        ann.createAccount("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val bobId = bob.account()
        bob.awaitRoom(room)
        bob.stop()
        val missed = ann.stick(room, bobId, NOTE).id
        val cleo = harness.person("Cleo")
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        cleo.awaitSticker(room, bobId, missed)

        val back = harness.device("Bob", home = bob.home, start = false)
        val atBack = arrivalsOf(back)
        back.core.start()
        atBack.until(missed)
        val control = ann.stick(room, bobId, NOTE).id

        assertEquals(listOf(missed, control), atBack.until(control))
        coroutineContext.cancelChildren()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
