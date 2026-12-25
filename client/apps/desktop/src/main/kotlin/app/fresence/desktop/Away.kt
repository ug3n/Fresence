package app.fresence.desktop

import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.osCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlin.time.Duration

internal fun systemAway(log: Logger): Flow<Boolean> = osCapabilities.away(log)

internal fun anyAway(vararg sources: Flow<Boolean>): Flow<Boolean> =
    combine(sources.map { it.onStart { emit(false) } }) { away -> away.any { it } }.distinctUntilChanged()

internal fun polledLock(poll: Duration, log: Logger = ProcessLog, read: () -> Boolean?): Flow<Boolean> = flow {
    var answered = false
    var failing = false
    while (true) {
        val reply = runCatching(read)
        if (!failing) reply.onFailure { log.warn("desktop_away_lock_read_failed", cause = it) }
        failing = reply.isFailure
        val locked = reply.getOrNull()
        if (reply.isSuccess && locked == null && !answered) return@flow
        answered = answered || reply.isSuccess
        if (answered) emit(locked == true)
        delay(poll)
    }
}.flowOn(Dispatchers.IO)
