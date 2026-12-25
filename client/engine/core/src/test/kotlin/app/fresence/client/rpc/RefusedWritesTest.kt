package app.fresence.client.rpc

import app.fresence.client.SeededRunner
import app.fresence.client.TestPace
import app.fresence.model.ClientError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.hours

@RunWith(SeededRunner::class)
class RefusedWritesTest {
    @Test
    fun aHoldEndsOnTimeWhenTheClockMovesBeforeItsTimerRuns() = runTest {
        val pace = TestPace(rate = 1.0).apply { hold() }
        val refused = RefusedWrites<String>(pace)
        val woken = Channel<Unit>(Channel.UNLIMITED)
        refused.refuse("device", Unit, ClientError.Limit("welcome_quota", null))

        pace.advance(2.hours)
        val timer = launch { refused.wakeWhenDue { woken.trySend(Unit) } }
        testScheduler.runCurrent()

        assertFalse(refused.holds("device", Unit), "the hold counts from the refusal, not from the start of its timer")
        timer.cancel()
    }
}
