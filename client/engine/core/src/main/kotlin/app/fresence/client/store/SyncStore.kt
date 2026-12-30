package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.SyncCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

val SYNC_WRITE_DELAY = 5.seconds

// sync.pb: the cursor and the data it stands for in one file. A change is written at most SYNC_WRITE_DELAY
// after the first one not yet written, and by flush() on stop. A missing or unreadable file is an empty cache.
class SyncStore(private val env: CoreEnv, private val file: FileStateStore) {
    private val disk = StoreDisk(env)
    private val mutableState = MutableStateFlow(load())
    private val dirty = MutableStateFlow(false)
    private val edits = Mutex()
    private val writer = env.scope.launch {
        while (true) {
            dirty.first { it }
            delay(SYNC_WRITE_DELAY)
            flush()
        }
    }

    val state: StateFlow<SyncCache> = mutableState.asStateFlow()

    suspend fun update(transform: (SyncCache) -> SyncCache) {
        edits.withLock {
            val old = mutableState.value
            val next = transform(old)
            if (next === old) return
            mutableState.value = next
            dirty.value = true
        }
    }

    suspend fun flush() {
        dirty.value = false
        val snapshot = mutableState.value
        try {
            disk.write { file.save(SyncCache.ADAPTER.encode(snapshot)) }
        } catch (e: CancellationException) {
            dirty.value = true
            throw e
        } catch (e: IOException) {
            env.log.error("store_sync_write_failed", cause = e)
            dirty.value = true
        }
    }

    suspend fun close() {
        writer.cancel()
        disk.close()
    }

    private fun load(): SyncCache {
        val bytes = file.load() ?: return SyncCache()
        return try {
            SyncCache.ADAPTER.decodeUntrusted(bytes)
        } catch (e: IOException) {
            env.log.error("store_sync_unreadable", cause = e)
            file.setAside()
            SyncCache()
        }
    }
}
