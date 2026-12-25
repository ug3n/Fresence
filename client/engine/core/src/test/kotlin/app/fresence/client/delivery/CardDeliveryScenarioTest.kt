package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.problems
import app.fresence.client.scenario
import app.fresence.model.AccountId
import fresence.content.v1.Card
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.rename(name: String) = editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = name)) }

class CardDeliveryScenarioTest {
    @Test
    fun aNewcomerSeesAMembersCardAfterThatMembersNextWrite() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        val annId = ann.account()
        ann.rename("Ann before")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

        ann.rename("Ann after")

        val seen = bob.awaitModel(30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann after" }
        assertEquals("Ann after", seen.cards[room]?.get(annId)?.card?.name)
    }

    @Test
    fun aRemovedMemberCannotOpenContentWrittenAfterTheRemoval() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val room = ann.createRoom("Home")
        val annId = ann.account()
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        cleo.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        ann.rename("Ann one")
        bob.awaitModel(30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann one" }

        ann.kick(room, bob.account())
        bob.awaitModel(30.seconds) { m -> m.rooms.none { it.id == room } }
        ann.rename("Ann two")

        try {
            cleo.awaitModel(30.seconds) { it.cards[room]?.get(annId)?.card?.name == "Ann two" }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message}\n${listOf(ann, cleo).problems(40)}", e)
        }
        val after = bob.model.value
        assertTrue(after.rooms.none { it.id == room })
        assertTrue(after.cards[room]?.get(annId)?.card?.name != "Ann two")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
