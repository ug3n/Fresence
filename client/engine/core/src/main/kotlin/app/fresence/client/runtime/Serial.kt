package app.fresence.client.runtime

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

private class HeldFor(owner: CoroutineContext.Key<HeldFor>, val label: String) : AbstractCoroutineContextElement(owner)

// One section at a time. A section entered from inside another one would wait for itself, so it fails at once and names both.
internal class Serial {
    private val mutex = Mutex()
    private val held = object : CoroutineContext.Key<HeldFor> {}

    suspend fun <T> run(label: String, block: suspend () -> T): T {
        coroutineContext[held]?.let { error("section \"$label\" entered inside the section \"${it.label}\"") }
        return mutex.withLock { withContext(HeldFor(held, label)) { block() } }
    }
}
