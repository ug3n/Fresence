package app.fresence.client.collect

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

private const val TIMED_OUT = "timeout"

// Runs one source read under a timeout. A source that keeps failing the same way is logged once, not on every pass.
class SourceGuard(private val log: Logger, private val timeout: Duration = Duration.INFINITE) {
    private val failing = MutableStateFlow<Map<String, String>>(emptyMap())

    fun failing(name: String): Boolean = name in failing.value

    suspend fun <T : Any> read(name: String, read: suspend () -> T?): T? {
        val result = catchNonCancel({ Result.failure(it) }) { withTimeoutOrNull(timeout) { Result.success(read()) } }
        val error = result?.exceptionOrNull()
        when {
            result == null -> settle(name, TIMED_OUT) { log.warn("collect_timeout", "source" to name) }
            error != null -> {
                val kind = error::class.simpleName.orEmpty()
                settle(name, kind) { log.warn("collect_source_failed", "source" to name, cause = error) }
            }
            else -> failing.update { it - name }
        }
        return result?.getOrNull()
    }

    private fun settle(name: String, kind: String, report: () -> Unit) {
        val before = failing.value[name]
        failing.update { it + (name to kind) }
        if (before != kind) report()
    }
}
