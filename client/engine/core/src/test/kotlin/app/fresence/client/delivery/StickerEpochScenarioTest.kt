package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.contract.note
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.stickerStacks
import fresence.content.v1.Card
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.rename(name: String) = editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = name)) }

class StickerEpochScenarioTest {
    @Test
    fun aStickerFromBeforeARejoinIsHiddenOnEveryDevice() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        cleo.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val bobId = bob.account()
        val annId = ann.account()
        val stuck = ann.stick(room, bobId, note("before"))
        cleo.awaitModel(30.seconds) { m -> stuck.id in m.stickerStacks(room)[bobId]?.shown.orEmpty().map { it.sticker.id } }

        bob.leave(room)
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == room }.members.none { it.account == bobId } }
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == room }.members.any { it.account == bobId } }
        ann.rename("Ann after")
        cleo.awaitModel(30.seconds) { m -> m.cards[room]?.get(annId)?.card?.name == "Ann after" }

        for (device in listOf(ann, bob, cleo)) {
            val stack = device.model.value.stickerStacks(room)[bobId]
            val ids = stack?.let { (it.shown + it.waiting).map { s -> s.sticker.id } }.orEmpty()
            assertTrue(stuck.id !in ids, "a sticker from before the rejoin still shows on a device")
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
