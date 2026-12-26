package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.model.AppModel
import app.fresence.model.Connection
import app.fresence.model.DeviceId
import app.fresence.model.DevicePresenceView
import fresence.content.v1.Card
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val STREAM_ENDED = "info:delivery_stream_ended"
private const val REPEATED_REPORTS = 10
private val RETRY_WINDOW = 1.seconds

class ModelAssemblyTest {
    @Test
    fun aConfigEditReachesTheModelAndNoLaterEmissionLosesIt() = scenario {
        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        val wanted = !ann.model.value.config.wake_friends_off
        ann.settles({ it.config.wake_friends_off }, wanted) { ann.editConfig { it.copy(wake_friends_off = wanted) } }
    }

    @Test
    fun aNetworkChangeReachesTheModelAndNoLaterEmissionLosesIt() = scenario {
        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        ann.awaitModel { it.connection == Connection.Connected }
        (harness.pace as TestPace).held {
            harness.setOffline(true)
            try {
                ann.awaitModel { it.connection is Connection.ServerDown }
                ann.settles({ it.connection }, Connection.NoNetwork) { ann.core.setNetwork(Network(available = false, metered = false)) }
            } finally {
                harness.setOffline(false)
            }
        }
    }

    @Test
    fun aRepeatedNetworkReportDoesNotRetryBeforeTheBackoffIsOver() = scenario {
        val ann = harness.device("Ann")
        val online = Network(available = true, metered = false)
        ann.core.setNetwork(online)
        ann.createAccount("Ann")
        ann.awaitModel { it.connection == Connection.Connected }
        val ended = { ann.log.events.count { it == STREAM_ENDED } }

        (harness.pace as TestPace).held {
            harness.setOffline(true)
            try {
                ann.log.awaitCount(1, STREAM_ENDED)
                val first = ended()
                repeat(REPEATED_REPORTS) { ann.core.setNetwork(online) }
                assertNull(withTimeoutOrNull(RETRY_WINDOW) { ann.log.awaitCount(first + 1, STREAM_ENDED) })
                ann.core.setNetwork(Network(available = false, metered = false))
                ann.core.setNetwork(online)
                ann.log.awaitCount(first + 1, STREAM_ENDED)
            } finally {
                harness.setOffline(false)
            }
        }
    }

    @Test
    fun aSiblingsPresenceIsTheServersAndIsNotClaimedWithoutAStream() = scenario {
        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        val tablet = harness.device("Tablet")
        tablet.joinAccountOf(ann)
        val id = checkNotNull(tablet.model.value.me).device
        suspend fun toldOfTablet(predicate: (DevicePresenceView) -> Boolean): DevicePresenceView =
            checkNotNull(ann.awaitModel { m -> m.me?.presence?.get(id)?.let(predicate) == true }.me).presence.getValue(id)

        suspend fun cutOff(check: (Map<DeviceId, DevicePresenceView>) -> Unit) = (harness.pace as TestPace).held {
            harness.setOffline(true)
            try {
                check(checkNotNull(ann.awaitModel { it.connection != Connection.Connected }.me).presence)
            } finally {
                harness.setOffline(false)
            }
        }

        toldOfTablet { it.online }
        cutOff { told -> assertTrue(told.values.none { it.online }) }
        toldOfTablet { it.online }
        tablet.stop()
        val left = toldOfTablet { !it.online && it.lastSeen != null }
        cutOff { told -> assertEquals(left, told[id]) }
    }

    @Test
    fun aRenameEmitsNoModelWhereMeAndItsRoomDisagree() = scenario {
        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        ann.createRoom("Home")
        ann.awaitModel { m -> m.rooms.isNotEmpty() && m.pending.isEmpty() }
        ann.settles({ it.me?.content?.main_card?.name to it.rooms.size }, "Bo" to 1) {
            ann.editAccount(null) { it.copy(main_card = Card(name = "Bo")) }
        }
    }

    @Test
    fun aTimedOutAwaitNamesTheLastValueItSawAndHowLongItWaited() = scenario {
        val failure = assertFailsWith<AssertionError> { MutableStateFlow(7).awaitWhere(200.milliseconds, "eight", { "value $it" }) { it == 8 } }
        val text = failure.message.orEmpty()
        assertTrue("for eight" in text && "last value: value 7" in text && "timed out after" in text, text)
    }

    @Test
    fun aTimedOutModelAwaitCarriesTheModelSummary() = scenario {
        val ann = harness.device("Ann")
        ann.createAccount("Ann")
        val failure = assertFailsWith<AssertionError> { ann.awaitModel("a room", 1.seconds) { it.rooms.isNotEmpty() } }
        val text = failure.message.orEmpty()
        assertTrue("for a room" in text && "session=" in text && "rooms=0" in text, text)
    }

    private suspend fun <T> TestDevice.settles(probe: (AppModel) -> T, wanted: T, change: suspend () -> Unit) {
        val seen = CopyOnWriteArrayList<T>()
        coroutineScope {
            val reached = CompletableDeferred<Unit>()
            val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                model.collect {
                    val value = probe(it)
                    seen += value
                    if (value == wanted) reached.complete(Unit)
                }
            }
            change()
            withContext(Dispatchers.Default) { withTimeout(AWAIT_CEILING) { reached.await() } }
            watch.cancelAndJoin()
        }
        val first = seen.indexOf(wanted)
        assertTrue(first >= 0, seen.toString())
        assertEquals(emptyList(), seen.drop(first).filter { it != wanted })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
