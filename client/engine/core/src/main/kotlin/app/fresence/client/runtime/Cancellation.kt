package app.fresence.client.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

suspend inline fun <T> catchNonCancel(onFailure: (Exception) -> T, block: () -> T): T = try {
    block()
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    onFailure(e)
}
