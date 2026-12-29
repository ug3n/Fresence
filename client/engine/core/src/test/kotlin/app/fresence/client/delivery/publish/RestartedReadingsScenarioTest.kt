package app.fresence.client.delivery.publish

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import fresence.content.v1.ClockTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emptyFlow
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun offsetIn(model: AppModel, room: RoomId, author: AccountId): Int? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("time_zone")]?.time_zone?.utc_offset_s }

private fun titleIn(model: AppModel, room: RoomId, author: AccountId): String? =
    model.cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("media")]?.media?.title }

private class Reading(val title: String, val gate: CompletableDeferred<Unit>) : Collector {
    override val changes = emptyFlow<Unit>()

    override suspend fun collect(request: CollectRequest): Readings {
        gate.await()
        val zone = Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = 21600)).takeIf { request.present }
        return Readings.of(*listOfNotNull(zone, Element(id = "media", media = Media(title = title, playing = true))).toTypedArray())
    }

    override fun incognitoStarted(at: Instant) = Unit
}

class RestartedReadingsScenarioTest {
    @Test
    fun aRestartInTheBackgroundKeepsTheReadingsUntilTheyAreReadAgain() = scenario {
        val (ann, bob, room) = bobSeeingAnnsTrack()
        val annId = ann.account()
        ann.stop()

        val read = CompletableDeferred<Unit>()
        harness.device("ann", home = ann.home, collector = Reading("two", read))
        val early = bob.awaitPasses(1500.milliseconds, pass = {}, probe = { titleIn(bob.model.value, room, annId) }, done = { it != "one" })
        assertEquals("one", early, "nothing was read yet")

        read.complete(Unit)
        val model = bob.awaitModel("the new track", 20.seconds) { titleIn(it, room, annId) == "two" }
        assertEquals(21600, offsetIn(model, room, annId), "a locked phone does not read the time zone")
    }

    @Test
    fun aRoomHiddenBeforeTheFirstReadingLosesTheOldOnesAtOnce() = scenario {
        val (ann, bob, room) = bobSeeingAnnsTrack()
        val annId = ann.account()
        ann.stop()

        val woken = harness.device("ann", home = ann.home, collector = Reading("two", CompletableDeferred()))
        woken.awaitModel { it.me != null }
        woken.editAccount(null) { it.copy(room_incognito = mapOf(room.bytes.hex() to Incognito())) }

        bob.awaitModel("the track is gone", 7.seconds) { titleIn(it, room, annId) == null }
    }

    private suspend fun bobSeeingAnnsTrack(): Triple<TestDevice, TestDevice, RoomId> {
        val layout = Layout(
            detail = listOf(
                Widget(place = Place(cols = 2, rows = 1), clock = ClockTile(ref = ElementRef(element = "time_zone"))),
                Widget(place = Place(col = 2, cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media"))),
            ),
        )
        val ann = harness.device("ann", collector = Reading("one", CompletableDeferred(Unit)), starterLayout = { layout }, start = false).also {
            it.core.setPresent(true)
            it.core.start()
            it.createAccount("Ann")
        }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout)) }
        val room = ann.createRoom("Friends")
        val annId = ann.account()
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        bob.awaitModel { offsetIn(it, room, annId) != null && titleIn(it, room, annId) == "one" }
        return Triple(ann, bob, room)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
