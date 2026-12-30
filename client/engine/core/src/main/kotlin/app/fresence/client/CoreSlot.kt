package app.fresence.client

import app.fresence.client.runtime.undoneOnFailure
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

class CoreSlot<T : Any>(
    private val close: suspend (T) -> Unit,
    private val erase: () -> Unit,
    private val builds: CoroutineContext = EmptyCoroutineContext,
    first: ((generation: Int) -> T)? = null,
) {
    private enum class Phase { Open, Restarting, Stopping, Stopped }

    private data class Held<T>(val generation: Int, val value: T?, val phase: Phase)

    private val held = MutableStateFlow(Held(first?.let { 1 } ?: 0, first?.invoke(1), Phase.Open))

    val values: StateFlow<T?> = Values()

    val current: T? get() = values.value

    val changes: Flow<T> get() = values.filterNotNull()

    suspend fun await(): T = changes.first()

    fun currentBlocking(): T = current ?: runBlocking { await() }

    suspend fun open(build: (generation: Int) -> T): T? {
        val before = held.getAndUpdate { if (it.phase == Phase.Open && it.value == null) it.copy(phase = Phase.Restarting) else it }
        if (before.phase != Phase.Open || before.value != null) return null
        return finish(before.copy(phase = Phase.Restarting), build)
    }

    // A core that starts with an account already left asks for this from inside its own build.
    suspend fun startOver(generation: Int, build: (generation: Int) -> T): Boolean {
        held.first { it.generation >= generation || it.phase == Phase.Stopped }
        val before = held.getAndUpdate { if (it.claimedBy(generation)) it.copy(phase = Phase.Restarting) else it }
        val old = before.value
        if (!before.claimedBy(generation) || old == null) return false
        undoneOnFailure(::unclaim) {
            close(old)
            withContext(builds) { erase() }
        }
        return finish(before.copy(phase = Phase.Restarting), build) != null
    }

    suspend fun stop() {
        val before = held.getAndUpdate {
            when (it.phase) {
                Phase.Open -> it.copy(phase = Phase.Stopped)
                Phase.Restarting -> it.copy(phase = Phase.Stopping)
                else -> it
            }
        }
        when (before.phase) {
            Phase.Open -> before.value?.let { close(it) }
            Phase.Restarting -> held.first { it.phase == Phase.Stopped }
            else -> Unit
        }
    }

    private suspend fun finish(restarting: Held<T>, build: (generation: Int) -> T): T? {
        val generation = restarting.generation + 1
        val built = undoneOnFailure(::unclaim) {
            if (held.value.phase == Phase.Restarting) withContext(builds + NonCancellable) { build(generation) } else null
        }
        if (built != null && held.compareAndSet(restarting, Held(generation, built, Phase.Open))) return built
        try {
            built?.let { close(it) }
        } finally {
            held.update { it.copy(phase = Phase.Stopped) }
        }
        return null
    }

    private fun unclaim() = held.update {
        it.copy(value = null, phase = if (it.phase == Phase.Restarting) Phase.Open else Phase.Stopped)
    }

    private fun Held<T>.claimedBy(generation: Int) = phase == Phase.Open && this.generation == generation

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private inner class Values : StateFlow<T?> {
        override val value: T? get() = held.value.value

        override val replayCache: List<T?> get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<T?>): Nothing {
            held.map { it.value }.distinctUntilChanged().collect(collector)
            awaitCancellation()
        }
    }
}
