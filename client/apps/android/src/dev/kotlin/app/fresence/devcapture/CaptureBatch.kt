package app.fresence.devcapture

import app.fresence.devreport.Delivery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal const val BATCH_LIMIT = 3

internal class Capture<T>(val number: Int, val payload: T)

internal data class BatchState<T>(
    val id: String,
    val pending: List<Capture<T>> = emptyList(),
    val taken: Int = 0,
    val sealed: Boolean = false,
    val sending: Boolean = false,
    val failed: Boolean = false,
) {
    val full: Boolean get() = sealed || taken >= BATCH_LIMIT
}

internal sealed interface Added {
    data class Accepted(val count: Int) : Added

    data object Full : Added

    data object Busy : Added
}

internal sealed interface Sent {
    data object Nothing : Sent

    data object Delivered : Sent

    data object Offline : Sent

    data class Rejected(val count: Int) : Sent
}

internal typealias BatchPost<T> = suspend (batch: String, capture: Capture<T>, total: Int) -> Delivery

internal class CaptureBatch<T>(private val newId: () -> String) {
    private val mutable = MutableStateFlow(BatchState<T>(newId()))
    val state: StateFlow<BatchState<T>> = mutable.asStateFlow()

    fun add(payload: T): Added {
        var result: Added = Added.Busy
        mutable.update { current ->
            when {
                current.sending -> current.also { result = Added.Busy }
                current.full -> current.also { result = Added.Full }
                else -> {
                    val next = current.copy(pending = current.pending + Capture(current.taken + 1, payload), taken = current.taken + 1)
                    next.also { result = Added.Accepted(next.pending.size) }
                }
            }
        }
        return result
    }

    fun drop(): List<T>? {
        var dropped: List<T>? = null
        mutable.update { current ->
            if (current.sending) {
                dropped = null
                current
            } else {
                dropped = current.pending.map { it.payload }
                BatchState(newId())
            }
        }
        return dropped
    }

    suspend fun send(post: BatchPost<T>): Sent {
        var queue = emptyList<Capture<T>>()
        var batch = ""
        var total = 0
        mutable.update { current ->
            queue = if (current.sending) emptyList() else current.pending
            batch = current.id
            total = current.taken
            if (queue.isEmpty()) current else current.copy(sending = true, sealed = true, failed = false)
        }
        if (queue.isEmpty()) return Sent.Nothing
        var rejected = 0
        try {
            for (capture in queue) {
                when (post(batch, capture, total)) {
                    Delivery.Delivered -> remove(capture)
                    is Delivery.Rejected -> {
                        rejected++
                        remove(capture)
                    }
                    Delivery.Waiting -> return Sent.Offline
                }
            }
        } finally {
            mutable.update { if (it.pending.isEmpty()) BatchState(newId()) else it.copy(sending = false, failed = true) }
        }
        return if (rejected > 0) Sent.Rejected(rejected) else Sent.Delivered
    }

    private fun remove(capture: Capture<T>) = mutable.update { it.copy(pending = it.pending.filterNot { c -> c === capture }) }
}
