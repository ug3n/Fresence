package app.fresence.platform.clip

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred

// The camera the session holds, and whether the preview still waits for its frames.
internal class ClipBinding<K : Any, C : Any>(private val release: () -> Unit, private val renewRecorder: () -> Unit) {
    private var bound: Pair<K, C>? = null
    val camera: C? get() = bound?.second
    var switching by mutableStateOf(false)
        private set

    private var frame = CompletableDeferred(Unit)
    val framed: Boolean get() = frame.isCompleted

    // Returns at the first frame of the camera bound last, or once nothing is bound.
    suspend fun firstFrame() = frame.await()

    // A failed open goes back to the previous camera; without one nothing stays bound.
    fun bind(key: K, cover: () -> Unit, recording: Boolean = false, open: (K) -> C): C {
        val previous = bound
        if (previous != null) cover()
        if (previous != null || recording) switching = true
        return try {
            replace(key, recording, open)
        } catch (e: Exception) {
            if (previous == null || !restore(previous.first, recording, open, e)) switching = false
            throw e
        }
    }

    private fun restore(key: K, recording: Boolean, open: (K) -> C, cause: Exception): Boolean = try {
        replace(key, recording, open)
        true
    } catch (e: Exception) {
        if (e !== cause) cause.addSuppressed(e)
        false
    }

    fun streaming() {
        switching = false
        frame.complete(Unit)
    }

    fun unbind() {
        release()
        bound = null
        frame.complete(Unit)
    }

    private fun replace(key: K, recording: Boolean, open: (K) -> C): C {
        unbind()
        if (!recording) renewRecorder()
        return open(key).also {
            bound = key to it
            frame = CompletableDeferred()
        }
    }
}
