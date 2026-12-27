package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days

private const val ROOMS = 3
private const val WRITES = 3

class RoomRebuildScenarioTest {
    @Test
    fun aWriteInOneRoomRebuildsThatRoomOnly() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val ids = List(ROOMS) { n ->
            ann.createRoom("Room $n").also { bob.joinAndWait(ann.invite(it, maxUses = 1, ttl = 1.days)) }
        }
        val people = listOf(ann, bob).map { checkNotNull(it.awaitModel { m -> m.me != null }.me).account }
        ann.awaitModel { m -> ids.all { m.cards[it]?.keys?.containsAll(people) == true } }
        bob.awaitModel { m -> ids.all { m.cards[it]?.keys?.containsAll(people) == true } }
        ids.forEach { ann.stickText(it, people[1], "first") }
        bob.awaitModel { m -> ids.all { m.notes(it) == 1 } }

        val seen = CopyOnWriteArrayList<AppModel>()
        val watch = launch(start = CoroutineStart.UNDISPATCHED) { bob.model.collect { seen += it } }
        repeat(WRITES) { n ->
            ann.stickText(ids.first(), people[1], "note $n")
            bob.awaitModel { it.notes(ids.first()) == n + 2 }
        }
        watch.cancelAndJoin()

        fun instances(part: (AppModel) -> Any?): Int =
            seen.mapNotNull(part).fold(emptyList<Any>()) { held, next -> if (held.any { it === next }) held else held + next }.size

        fun rebuilt(room: RoomId) = listOf(
            instances { it.rooms.single { view -> view.id == room } },
            instances { it.cards[room] },
            instances { it.feed[room] },
        )

        assertEquals(List(ROOMS - 1) { listOf(1, 1, 1) }, ids.drop(1).map(::rebuilt))
        assertEquals(listOf(1, 1, WRITES + 1), rebuilt(ids.first()))
    }

    private fun AppModel.notes(room: RoomId): Int = feed[room].orEmpty().count { it.content.note != null }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
