package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Writes one file of a store, one write after another. The file is free for the store of the next core once [close]
 * returns: the write under way is done, a later one ends as cancelled.
 */
internal class StoreDisk(env: CoreEnv) {
    private val turns = env.dispatchers.io.limitedParallelism(1)
    private var closed = false

    suspend fun <T> write(block: () -> T): T = withContext(turns) {
        if (closed) throw CancellationException("the store is closed")
        block()
    }

    suspend fun close() = withContext(NonCancellable + turns) { closed = true }
}
