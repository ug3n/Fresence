package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.StickerId
import app.fresence.model.stickerStacks
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

class PeeledStickerScenarioTest {
    @Test
    fun twoStickersPeeledOfflineStayPeeled() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val annId = ann.account()
        val note = Sticker(paper = Paper.PAPER_YELLOW, items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))))
        val first = bob.stick(room, annId, note)
        val second = bob.stick(room, annId, note)
        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().size == 2 }

        harness.setOffline(true)
        ann.peel(room, StickerId(first.id))
        ann.peel(room, StickerId(second.id))

        ann.awaitModel(30.seconds) { m -> m.stickerStacks(room)[annId]?.shown.orEmpty().isEmpty() }
        harness.setOffline(false)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
