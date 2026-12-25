@file:OptIn(ExperimentalAtomicApi::class)

package app.fresence.media

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch

enum class Live { Player, Decoder, Image, Encoder, ViewModel, Scope }

object LiveCounters {
    private val live = Live.entries.associateWith { AtomicInt(0) }

    fun open(kind: Live) {
        live.getValue(kind).incrementAndFetch()
    }

    fun close(kind: Live) {
        live.getValue(kind).decrementAndFetch()
    }

    fun snapshot(): Map<Live, Int> = live.mapValues { it.value.load() }
}
