package app.fresence.card.tile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class RoomStillnessTest {
    private val stillness = RoomStillness()
    private var moving by mutableStateOf(false)
    private var shown by mutableStateOf(true)

    private fun TestScope.stillAndCalmAfter(time: Duration, change: () -> Unit = {}): Pair<Boolean, Boolean> {
        Snapshot.withMutableSnapshot(change)
        advanceTimeBy(time)
        runCurrent()
        return stillness.still to stillness.calm
    }

    private fun watched(test: TestScope.() -> Unit) = runTest {
        val watching = launch { stillness.watch({ moving }, { shown }) }
        test()
        watching.cancel()
    }

    @Test
    fun aRoomIsCalmAfterASecondStillAfterThreeAndLeftAloneAfterAMinute() = watched {
        assertEquals(false to false, stillAndCalmAfter(500.milliseconds))
        assertEquals(false to true, stillAndCalmAfter(1.seconds))
        assertEquals(true to true, stillAndCalmAfter(2.seconds))
        assertEquals(true to true, stillAndCalmAfter(55.seconds))
        assertTrue(stillness.attended)
        assertEquals(true to false, stillAndCalmAfter(2.seconds))
        assertFalse(stillness.attended)
    }

    @Test
    fun movementStartsTheMinuteAgain() = watched {
        assertEquals(true to false, stillAndCalmAfter(70.seconds))
        assertEquals(false to false, stillAndCalmAfter(2.seconds) { moving = true })
        assertTrue(stillness.attended)
        assertEquals(true to true, stillAndCalmAfter(4.seconds) { moving = false })
    }

    @Test
    fun aRoomThatIsNotShownIsNotCalm() = watched {
        assertEquals(true to true, stillAndCalmAfter(5.seconds))
        assertEquals(false to false, stillAndCalmAfter(5.seconds) { shown = false })
        assertFalse(stillness.attended)
    }
}
