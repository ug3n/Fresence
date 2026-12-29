package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import fresence.local.v1.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

// config.pb: plain, written atomically; unknown fields survive a rewrite.
class ConfigStore(private val env: CoreEnv, private val file: File) {
    private val atomic = AtomicFile(file)
    private val disk = env.dispatchers.io.limitedParallelism(1)
    private val mutableState = MutableStateFlow(load())
    private var closed = false

    val state: StateFlow<Config> = mutableState.asStateFlow()

    suspend fun edit(transform: (Config) -> Config): Config {
        val next = mutableState.updateAndGet(transform)
        withContext(NonCancellable + disk) {
            if (closed) throw CancellationException("ConfigStore is closed")
            atomic.write(Config.ADAPTER.encode(mutableState.value))
        }
        return next
    }

    /** The file is free for the next store once this returns: the writes under way are done, a later edit ends as cancelled. */
    suspend fun close() = withContext(NonCancellable + disk) { closed = true }

    private fun load(): Config {
        val bytes = atomic.read() ?: return Config()
        return try {
            Config.ADAPTER.decode(bytes)
        } catch (e: IOException) {
            env.log.error("store_config_unreadable", "file" to file.name, cause = e)
            setAside(file, env.log)
            Config()
        }
    }
}
