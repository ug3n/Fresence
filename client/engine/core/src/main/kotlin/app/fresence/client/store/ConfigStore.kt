package app.fresence.client.store

import app.fresence.client.runtime.CoreEnv
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.Config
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
    private val disk = StoreDisk(env)
    private val mutableState = MutableStateFlow(load())

    val state: StateFlow<Config> = mutableState.asStateFlow()

    suspend fun edit(transform: (Config) -> Config): Config {
        val next = mutableState.updateAndGet(transform)
        withContext(NonCancellable) { disk.write { atomic.write(Config.ADAPTER.encode(mutableState.value)) } }
        return next
    }

    suspend fun close() = disk.close()

    private fun load(): Config {
        val bytes = atomic.read() ?: return Config()
        return try {
            Config.ADAPTER.decodeUntrusted(bytes)
        } catch (e: IOException) {
            env.log.error("store_config_unreadable", "file" to file.name, cause = e)
            setAside(file, env.log)
            Config()
        }
    }
}
