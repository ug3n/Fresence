package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.Keys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException

private const val SLOT_KEY_BYTES = 32

// keys.pb: every key of this device, sealed, on disk before an edit returns. Losing it means a new account.
class KeyStore(env: CoreEnv, private val file: FileStateStore) {
    private val log = env.log
    private val disk = StoreDisk(env)
    private val mutableState = MutableStateFlow(load())

    val state: StateFlow<Keys> = mutableState.asStateFlow()

    suspend fun slotKey(random: RandomSource): ByteString {
        state.value.slot_key.takeIf { it.size > 0 }?.let { return it }
        val fresh = random.bytes(SLOT_KEY_BYTES).toByteString()
        return edit { if (it.slot_key.size > 0) it else it.copy(slot_key = fresh) }.slot_key
    }

    suspend fun edit(transform: (Keys) -> Keys): Keys {
        val next = mutableState.updateAndGet(transform)
        disk.write { file.save(Keys.ADAPTER.encode(mutableState.value)) }
        return next
    }

    suspend fun close() = disk.close()

    private fun load(): Keys {
        val bytes = file.load() ?: return Keys()
        return try {
            Keys.ADAPTER.decodeUntrusted(bytes)
        } catch (e: IOException) {
            log.error("store_keys_unreadable", cause = e)
            file.setAside()
            Keys()
        }
    }
}
