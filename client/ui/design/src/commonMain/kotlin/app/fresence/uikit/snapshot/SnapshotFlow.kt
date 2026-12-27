package app.fresence.uikit.snapshot

import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal expect inline fun <T> locked(lock: Any, block: () -> T): T

fun <T> snapshotFlow(block: () -> T): Flow<T> = flow {
    val reader = StateReader()
    try {
        var last = reader.read(block)
        emit(last)
        while (true) {
            reader.changed.receive()
            val next = reader.read(block)
            if (next != last) {
                last = next
                emit(next)
            }
        }
    } finally {
        reader.close()
    }
}

private class StateReader {
    val changed = Channel<Unit>(Channel.CONFLATED)
    private var watched = HashSet<Any>()
    private var seen = HashSet<Any>()
    private val observer: (Any) -> Unit = { seen += it }

    fun <T> read(block: () -> T): T {
        seen.clear()
        val snapshot = Snapshot.takeSnapshot(observer)
        val value = try {
            snapshot.enter(block)
        } finally {
            snapshot.dispose()
        }
        watchSeen()
        return value
    }

    fun close() {
        seen.clear()
        watchSeen()
    }

    private fun watchSeen() {
        if (seen == watched) return
        AllReaders.move(this, watched, seen)
        watched = seen.also { seen = watched }
    }
}

private val AllReaders = StateReaders()

private class StateReaders {
    private val readers = HashMap<Any, MutableList<StateReader>>()
    private var applied: ObserverHandle? = null

    fun move(reader: StateReader, from: Set<Any>, to: Set<Any>) = locked(this) {
        for (state in from) if (state !in to) leave(state, reader)
        for (state in to) if (state !in from) readers.getOrPut(state) { ArrayList(1) } += reader
        if (readers.isEmpty()) {
            applied?.dispose()
            applied = null
        } else if (applied == null) {
            applied = Snapshot.registerApplyObserver { changed, _ -> readersOf(changed).forEach { it.changed.trySend(Unit) } }
        }
    }

    private fun leave(state: Any, reader: StateReader) {
        val left = readers.getValue(state)
        left -= reader
        if (left.isEmpty()) readers -= state
    }

    private fun readersOf(changed: Set<Any>): List<StateReader> = locked(this) { changed.flatMap { readers[it].orEmpty() } }
}
