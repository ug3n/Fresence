package app.fresence.uikit.snapshot

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

private const val CHANGES = 200

class SnapshotFlowTest {
    private fun TestScope.apply(change: () -> Unit) {
        Snapshot.withMutableSnapshot(change)
        runCurrent()
    }

    private fun <T> TestScope.collected(block: () -> T): List<T> {
        val values = mutableListOf<T>()
        backgroundScope.launch { snapshotFlow(block).collect { values += it } }
        runCurrent()
        return values
    }

    @Test
    fun onlyTheReadersOfAChangedStateRunAgain() = runTest {
        var one by mutableIntStateOf(1)
        val other by mutableIntStateOf(10)
        var runs = 0
        val ones = collected { one }
        val others = collected { other.also { runs++ } }
        apply { one = 2 }
        assertEquals(listOf(1, 2), ones)
        assertEquals(listOf(10), others)
        assertEquals(1, runs)
    }

    @Test
    fun anEqualValueIsNotEmittedAgain() = runTest {
        var count by mutableIntStateOf(1)
        val odd = collected { count % 2 == 1 }
        apply { count = 3 }
        apply { count = 4 }
        assertEquals(listOf(true, false), odd)
    }

    @Test
    fun aFlowFollowsTheStatesItReadLast() = runTest {
        var left by mutableStateOf(true)
        var first by mutableIntStateOf(1)
        var second by mutableIntStateOf(100)
        var runs = 0
        val shown = collected {
            runs++
            if (left) first else second
        }
        apply { left = false }
        apply { first = 2 }
        assertEquals(2, runs, "the state is not read any more")
        apply { second = 200 }
        assertEquals(listOf(1, 100, 200), shown)
    }

    @Test
    fun aDerivedStateAndAListWakeTheirReader() = runTest {
        val list = mutableStateListOf(1)
        val size by derivedStateOf { list.size }
        val sizes = collected { size }
        val sums = collected { list.sum() }
        apply { list += 5 }
        assertEquals(listOf(1, 2), sizes)
        assertEquals(listOf(1, 6), sums)
    }

    @Test
    fun aReaderThatStopsInsideAChangeLeavesTheOthers() = runTest {
        var open by mutableStateOf(false)
        val readers = List(5) { backgroundScope.launch { snapshotFlow { open }.first { it } } }
        val seen = collected { open }
        apply { open = true }
        assertEquals(readers.size, readers.count { it.isCompleted })
        apply { open = false }
        assertEquals(listOf(false, true, false), seen)
    }

    @Test
    fun flowsOnOtherThreadsLoseNoChange() = runTest {
        withContext(Dispatchers.Default) {
            repeat(16) {
                launch {
                    var count by mutableIntStateOf(0)
                    val watched = CompletableDeferred<Unit>()
                    launch {
                        watched.await()
                        repeat(CHANGES) { Snapshot.withMutableSnapshot { count++ } }
                    }
                    snapshotFlow { count }.onEach { watched.complete(Unit) }.first { it == CHANGES }
                }
            }
        }
    }
}
