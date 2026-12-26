package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.REASON_ROOM_NOT_FOUND
import com.squareup.wire.GrpcCall
import fresence.content.v1.Card
import fresence.content.v1.HideSettings
import fresence.content.v1.Ink
import fresence.content.v1.Pack
import fresence.content.v1.Paper
import fresence.content.v1.PersonSettings
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.ClassRule
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun note() = Sticker(
    paper = Paper.PAPER_YELLOW,
    items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))),
)

class OfflineAccountEditTest {
    @Test
    fun anEditMadeOfflineIsShownPendingAndReachesTheOtherDeviceWhenTheNetworkReturns() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }

        harness.setOffline(true)
        phone.editAccount(null) { it.copy(main_card = Card(name = "Offline")) }
        assertEquals("Offline", phone.model.value.me?.content?.main_card?.name)
        assertTrue(phone.model.value.pending.any { it.kind == PendingKind.Account })

        harness.setOffline(false)
        phone.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        desktop.awaitModel(60.seconds) { it.me?.content?.main_card?.name == "Offline" }
    }

    @Test
    fun anEditKilledBeforeItWasSentIsSentAfterTheRestart() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }

        harness.setOffline(true)
        phone.editAccount(null) { it.copy(main_card = Card(name = "Kept")) }
        phone.kill()
        val reopened = harness.device("phone", home = phone.home)
        reopened.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Kept" }

        harness.setOffline(false)
        listOf(phone, desktop).forEach { it.core.setNetwork(Network(available = true, metered = false)) }
        desktop.awaitModel(60.seconds) { it.me?.content?.main_card?.name == "Kept" }
    }

    @Test
    fun aQueuedEditOfOneFieldDoesNotUndoANewerEditOfAnotherFieldFromAnotherDevice() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }

        harness.setOffline(true)
        phone.editAccount(null) { it.copy(packs = it.packs + Pack(id = "p1", name = "Pack")) }
        phone.kill()
        harness.setOffline(false)
        desktop.core.setNetwork(Network(available = true, metered = false))
        desktop.editAccount(null) { it.copy(main_card = Card(name = "Offline")) }
        desktop.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }

        val reopened = harness.device("phone", home = phone.home)
        reopened.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } && m.me?.content?.packs?.isNotEmpty() == true }
        desktop.awaitModel(60.seconds) { it.me?.content?.packs?.isNotEmpty() == true }
        assertEquals("Offline", reopened.model.value.me?.content?.main_card?.name)
        assertEquals("Offline", desktop.model.value.me?.content?.main_card?.name)
    }

    @Test
    fun aQueuedEditOfTheSettingsDoesNotUndoANewerEditOfTheHideRulesFromAnotherDevice() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }

        harness.setOffline(true)
        phone.editAccount(null) { it.copy(settings = PersonSettings(chess_user = "ann")) }
        phone.kill()
        harness.setOffline(false)
        desktop.core.setNetwork(Network(available = true, metered = false))
        desktop.editAccount(null) { it.copy(hide = HideSettings(rules = listOf("work"))) }
        desktop.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }

        val reopened = harness.device("phone", home = phone.home)
        reopened.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } && m.me?.content?.settings?.chess_user == "ann" }
        desktop.awaitModel(60.seconds) { it.me?.content?.settings?.chess_user == "ann" }
        assertEquals(listOf("work"), reopened.model.value.me?.content?.hide?.rules)
        assertEquals(listOf("work"), desktop.model.value.me?.content?.hide?.rules)
    }

    @Test
    fun anEditOfSeveralFieldsKilledWhileItsFirstIsSendingLosesNoneOfThem() = scenario {
        val hang = AtomicBoolean(false)
        val sending = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (!hang.get()) return call.execute(request)
                            sending.complete(Unit)
                            awaitCancellation()
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }

        hang.set(true)
        val edit = launch {
            phone.editAccount(null) {
                it.copy(main_card = Card(name = "Anna"), settings = PersonSettings(chess_user = "ann"), hide = HideSettings(rules = listOf("work")))
            }
        }
        sending.await()
        phone.kill()
        edit.cancelAndJoin()
        harness.device("phone", home = phone.home)

        val seen = desktop.awaitModel(60.seconds) {
            it.me?.content?.main_card?.name == "Anna" && it.me?.content?.settings?.chess_user == "ann" && it.me?.content?.hide?.rules == listOf("work")
        }
        assertEquals("Anna", seen.me?.content?.main_card?.name)
    }

    @Test
    fun anEditSurvivingTwoRestartsOfflineIsSentAfterTheThirdStart() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        harness.setOffline(true)
        phone.editAccount(null) { it.copy(main_card = Card(name = "Once")) }
        phone.kill()
        val second = harness.device("phone", home = phone.home)
        second.kill()
        val third = harness.device("phone", home = phone.home)
        assertEquals(1, third.core.stores.outbox.state.value.writes.size, "the row survived both kills")

        harness.setOffline(false)
        third.core.setNetwork(Network(available = true, metered = false))
        third.awaitModel(60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        assertTrue(third.core.stores.outbox.state.value.writes.isEmpty())
    }

    @Test
    fun aStickerWaitingWhenItsAuthorWasKickedShowsNotSentAndIsNotRetried() = scenario {
        val ann = harness.device("ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Work")
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, 1, 1.days))

        harness.setOffline(true)
        bob.stick(room, ann.account(), note())
        assertTrue(bob.core.stores.outbox.state.value.writes.isNotEmpty())
        val account = bob.account()
        bob.kill()
        harness.setOffline(false)
        ann.core.setNetwork(Network(available = true, metered = false))
        ann.kick(room, account)
        val back = harness.device("bob", home = bob.home)
        back.awaitModel(60.seconds) { m -> m.rooms.none { it.id == room } && m.pending.any { it.state is PendingState.Failed } }
        back.joinAndWait(ann.invite(room, 1, 1.days))

        val row = back.awaitModel(60.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }.pending.single()
        assertEquals(PendingKind.Sticker, row.kind)
        assertEquals(ClientError.NotFound(REASON_ROOM_NOT_FOUND), (row.state as PendingState.Failed).error)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
