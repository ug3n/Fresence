package app.fresence.desktop.linux

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.WindowSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

// Short enough for a second compositor to answer within the collector's timeout of one reading.
private val DATA_WAIT = 1.seconds

internal fun compositorWindows(compositors: List<Compositor>, scope: CoroutineScope, log: Logger): WindowSource? =
    compositors.mapNotNull { it.windows }.takeIf { it.isNotEmpty() }?.let { FirstAnsweringWindows(it, scope, log) }

private class Opened(val source: WindowSource, private val connection: CoroutineScope) {
    suspend fun read(): ForegroundWindow? =
        checkNotNull(withTimeoutOrNull(DATA_WAIT) { Result.success(source.window()) }) { "${source.label}: no data from the compositor" }
            .getOrThrow()

    fun close() = connection.cancel()
}

private class FirstAnsweringWindows(private var candidates: List<WindowConnection>, private val scope: CoroutineScope, private val log: Logger) :
    WindowSource {
    private val lock = Mutex()
    private var chosen: Opened? = null

    @Volatile override var label: String? = null
        private set

    @Volatile override var supported = true
        private set

    override suspend fun window(): ForegroundWindow? = lock.withLock {
        chosen?.let { current ->
            catchNonCancel({
                log.warn("desktop_window_source_failed", "source" to current.source.label.orEmpty(), cause = it)
                current.close()
                chosen = null
            }) { return@withLock current.read() }
        }
        choose()
    }

    private suspend fun choose(): ForegroundWindow? {
        var failure: Exception? = null
        for (candidate in candidates) {
            val connection = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
            try {
                val opened = Opened(candidate.open(connection), connection)
                val window = catchNonCancel({
                    if (it is WindowsNotOffered) {
                        candidates -= candidate
                    } else {
                        failure = failure ?: it
                        label = label ?: opened.source.label
                    }
                    null
                }) { Result.success(opened.read()) } ?: continue
                chosen = opened
                label = opened.source.label
                failure?.let { log.warn("desktop_window_source_passed_over", "source" to label.orEmpty(), cause = it) }
                return window.getOrThrow()
            } finally {
                if (chosen == null) connection.cancel()
            }
        }
        failure?.let { throw it }
        supported = false
        return null
    }
}
