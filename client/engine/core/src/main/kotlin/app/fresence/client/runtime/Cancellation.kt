package app.fresence.client.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

suspend inline fun <T> catchNonCancel(onFailure: (Exception) -> T, block: () -> T): T = try {
    block()
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    onFailure(e)
}

inline fun <T> undoneOnFailure(undo: () -> Unit, block: () -> T): T {
    var done = false
    try {
        return block().also { done = true }
    } finally {
        if (!done) undo()
    }
}
