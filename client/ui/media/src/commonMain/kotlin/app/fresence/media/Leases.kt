@file:OptIn(ExperimentalAtomicApi::class)

package app.fresence.media

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

class Lease<out T : Any> internal constructor(val kind: Live, val value: T, private val onClose: (T) -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean get() = closed.load()

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        try {
            onClose(value)
        } finally {
            LiveCounters.close(kind)
        }
    }
}

object Leases {
    fun <T : Any> acquire(kind: Live, value: T, onClose: (T) -> Unit): Lease<T> {
        LiveCounters.open(kind)
        return Lease(kind, value, onClose)
    }

    fun player(file: String): ClipPlayer = ClipPlayer(file)
}

inline fun <T : Any, R> Lease<T>.useValue(block: (T) -> R): R = use { block(value) }
