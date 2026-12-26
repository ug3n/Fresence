package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.stickerStacks
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.cancelChildren
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days

private val TTL = 1.days
private val NOTE = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))))

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun AppModel.stuckOn(room: RoomId, owner: AccountId): List<ByteString> =
    stickerStacks(room)[owner]?.let { it.shown + it.waiting }.orEmpty().map { it.sticker.id }

private suspend fun TestDevice.stuckOnceItHas(room: RoomId, owner: AccountId, id: ByteString): List<ByteString> =
    awaitModel(what = "$name sees the sticker ${id.hex()}") { id in it.stuckOn(room, owner) }.stuckOn(room, owner)

private suspend fun TestDevice.stuckOnceGone(room: RoomId, owner: AccountId, gone: AccountId): List<ByteString> =
    awaitModel(what = "$name sees the member gone") { m ->
        m.rooms.firstOrNull { it.id == room }?.members?.none { it.account == gone } == true
    }.stuckOn(room, owner)

private suspend fun TestDevice.awaitOutOf(room: RoomId) {
    awaitModel(what = "$name is out of the room") { m -> m.rooms.none { it.id == room } }
}

class LeftMemberStickerScenarioTest {
    @Test
    fun aStickerOfAMemberWhoLeftDoesNotComeBackWithTheirRejoinEvenToADeviceThatWasOffline() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val bobId = bob.account()
        val old = bob.stick(room, annId, NOTE).id
        ann.stuckOnceItHas(room, annId, old)
        cleo.stuckOnceItHas(room, annId, old)
        cleo.stop()

        bob.leave(room)
        bob.awaitOutOf(room)
        assertEquals(emptyList(), ann.stuckOnceGone(room, annId, bobId))
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val fresh = bob.stick(room, annId, NOTE).id

        assertEquals(listOf(fresh), ann.stuckOnceItHas(room, annId, fresh), "Ann, old=${old.hex()}")
        assertEquals(listOf(fresh), bob.stuckOnceItHas(room, annId, fresh), "Bob, old=${old.hex()}")
        val cleoBack = harness.device("Cleo", home = cleo.home)
        assertEquals(listOf(fresh), cleoBack.stuckOnceItHas(room, annId, fresh), "Cleo, old=${old.hex()}")
        ann.stop()
        val annBack = harness.device("Ann", home = ann.home)
        assertEquals(listOf(fresh), annBack.stuckOnceItHas(room, annId, fresh), "Ann restarted, old=${old.hex()}")
        coroutineContext.cancelChildren()
    }

    @Test
    fun aStickerOfARemovedMemberDoesNotComeBackWithTheirRejoin() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val bobId = bob.account()
        val old = bob.stick(room, annId, NOTE).id
        ann.stuckOnceItHas(room, annId, old)
        cleo.stuckOnceItHas(room, annId, old)

        ann.kick(room, bobId)
        bob.awaitOutOf(room)
        assertEquals(emptyList(), ann.stuckOnceGone(room, annId, bobId))
        assertEquals(emptyList(), cleo.stuckOnceGone(room, annId, bobId))
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val fresh = bob.stick(room, annId, NOTE).id

        assertEquals(listOf(fresh), ann.stuckOnceItHas(room, annId, fresh), "Ann, old=${old.hex()}")
        assertEquals(listOf(fresh), bob.stuckOnceItHas(room, annId, fresh), "Bob, old=${old.hex()}")
        assertEquals(listOf(fresh), cleo.stuckOnceItHas(room, annId, fresh), "Cleo, old=${old.hex()}")
        coroutineContext.cancelChildren()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
