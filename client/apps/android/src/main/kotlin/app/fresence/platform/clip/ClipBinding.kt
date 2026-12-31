package app.fresence.platform.clip

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

// The camera the session holds, and whether the preview still waits for its frames.
internal class ClipBinding<K : Any, C : Any>(private val release: () -> Unit, private val renewRecorder: () -> Unit) {
    private var bound: Pair<K, C>? = null
    val camera: C? get() = bound?.second
    var switching by mutableStateOf(false)
        private set

    private var frame = CompletableDeferred(Unit)
    val framed: Boolean get() = frame.isCompleted
    private var exposure = CompletableDeferred(Unit)

    private var overdue: CompletableDeferred<Unit>? = null

    // Returns at the first frame of the camera bound last, or once nothing is bound. A camera without a viewfinder never
    // shows one, so only one photo waits the limit out: a second wait would outlast the shots' time before an unbind.
    suspend fun firstFrame(limit: Duration): Boolean {
        val awaited = frame
        if (awaited === overdue && !awaited.isCompleted) return false
        val shown = withTimeoutOrNull(limit) { awaited.await() } != null
        if (!shown) overdue = awaited
        return shown
    }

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

    // Results of the camera before still arrive until the new one shows a frame.
    fun exposed() {
        if (framed) exposure.complete(Unit)
    }

    // Only the first photo of a camera waits, one that never settles included.
    suspend fun exposureSettled(limit: Duration): Boolean {
        val awaited = exposure
        val settled = withTimeoutOrNull(limit) { awaited.await() } != null
        awaited.complete(Unit)
        return settled
    }

    fun unbind() {
        release()
        bound = null
        frame.complete(Unit)
        exposure.complete(Unit)
    }

    private fun replace(key: K, recording: Boolean, open: (K) -> C): C {
        unbind()
        if (!recording) renewRecorder()
        return open(key).also {
            bound = key to it
            frame = CompletableDeferred()
            exposure = CompletableDeferred()
        }
    }
}
