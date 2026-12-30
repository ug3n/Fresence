package app.fresence.desktop

import androidx.compose.ui.graphics.Color
import app.fresence.client.runtime.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val ACCENT_POLL = 3.seconds

/** One place where a system or a shell keeps the colour it tints itself with. */
internal fun interface AccentSource {
    /** The colour now and after every change, null while the source has none. */
    fun colors(): Flow<Color?>
}

/** The earliest source that has a colour wins; one that fails counts as having none. */
internal fun firstAccent(vararg sources: AccentSource, log: Logger = ProcessLog) = AccentSource {
    val each = sources.map { source ->
        source.colors()
            .catch {
                log.warn("desktop_accent_source_failed", cause = it)
                emit(null)
            }
            .onStart { emit(null) }
    }
    combine(each) { colors -> colors.firstNotNullOfOrNull { it } }.distinctUntilChanged()
}

/** For a place that sends no signal. A [read] that throws keeps the last colour. */
internal fun polledAccent(every: Duration = ACCENT_POLL, log: Logger = ProcessLog, read: () -> Color?) = AccentSource {
    flow {
        var failing = false
        while (true) {
            val reply = runCatching(read)
            if (!failing) reply.onFailure { log.warn("desktop_accent_read_failed", cause = it) }
            failing = reply.isFailure
            reply.onSuccess { emit(it) }
            delay(every)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)
}
