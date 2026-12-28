@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import app.fresence.model.ClientError
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.loadString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

@Stable
class Runner internal constructor(val actions: CoroutineScope, clipboard: Clipboard) : RetainObserver {
    var clipboard: Clipboard = clipboard
        internal set
    internal var send: ((String) -> Unit)? = null
    val notices = Notices()
    private val running = mutableStateMapOf<String, Int>()
    private val shows = CoroutineScope(actions.coroutineContext + SupervisorJob(actions.coroutineContext[Job]))
    private val receivers = mutableMapOf<String, suspend (Any?) -> Unit>()
    private val undelivered = mutableMapOf<String, Any?>()

    fun busy(key: String): Boolean = key in running

    fun <T> run(key: String, action: suspend () -> T, onFailure: ((Failure) -> Unit)? = null, onResult: suspend (T) -> Unit = {}) {
        running[key] = (running[key] ?: 0) + 1
        actions.launch {
            val result = try {
                attempt(action)
            } finally {
                release(key)
            }
            result.onSuccess { onResult(it) }.onFailure { e ->
                when {
                    onFailure != null -> onFailure(failureOf(e))
                    e is ClientError.Offline -> offerRetry(describe(e)) { run(key, action, onFailure, onResult) }
                    else -> fail(e)
                }
            }
        }
    }

    fun <T> runOnce(key: String, action: suspend () -> T, onFailure: ((Failure) -> Unit)? = null, onResult: suspend (T) -> Unit = {}) {
        if (!busy(key)) run(key, action, onFailure, onResult)
    }

    fun <T> runToReceiver(key: String, action: suspend () -> T) {
        run(key, action) { result -> receivers[key]?.invoke(result) ?: undelivered.put(key, result) }
    }

    @Composable
    fun <T> Receiver(key: String, onResult: suspend (T) -> Unit) {
        val latest by rememberUpdatedState(onResult)
        DisposableEffect(key) {
            @Suppress("UNCHECKED_CAST")
            val receiver: suspend (Any?) -> Unit = { latest(it as T) }
            receivers[key] = receiver
            if (key in undelivered) {
                val result = undelivered.remove(key)
                actions.launch { receiver(result) }
            }
            onDispose { if (receivers[key] === receiver) receivers.remove(key) }
        }
    }

    private fun release(key: String) {
        val left = (running[key] ?: 1) - 1
        if (left > 0) running[key] = left else running.remove(key)
    }

    private fun fail(e: Throwable) {
        shows.launch {
            offer(describe(e), loadString(Res.string.action_copy), NoticeKind.ERROR) { copy(errorDetails(e)) }
        }
    }

    fun copy(text: String, onCopied: (() -> Unit)? = null) {
        shows.launch {
            clipboard.setClipEntry(clipEntryOf(text))
            if (onCopied != null) onCopied() else tell(loadString(Res.string.action_copied))
        }
    }

    fun share(text: String) = send?.invoke(text) ?: copy(text)

    private fun offerRetry(text: String, retry: () -> Unit) {
        shows.launch { offer(text, loadString(Res.string.action_retry), NoticeKind.ERROR, onAction = retry) }
    }

    @Suppress("ktlint:standard:max-line-length")
    fun offer(
        text: String,
        action: String,
        kind: NoticeKind = NoticeKind.DONE,
        within: Duration = Duration.INFINITE,
        code: String? = null,
        onDismiss: () -> Unit = {},
        onAction: () -> Unit,
    ) {
        shows.launch {
            val result = withTimeoutOrNull(within) { notices.show(Notice(text, action, kind, window = within.takeIf { it.isFinite() }, code = code)) }
            when (result) {
                NoticeResult.ACTION -> onAction()
                NoticeResult.DISMISSED -> onDismiss()
                NoticeResult.LAPSED, null -> Unit
            }
        }
    }

    fun tell(text: String, kind: NoticeKind = NoticeKind.DONE, window: Duration? = null, mustBeRead: Boolean = false) {
        shows.launch { notices.show(Notice(text, kind = kind, window = window, mustBeRead = mustBeRead)) }
    }

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = shows.cancel()
    override fun onUnused() = shows.cancel()
}

suspend fun <T> attempt(action: suspend () -> T): Result<T> = try {
    Result.success(action())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    // A browser's JsException is a Throwable but not an Exception.
    if (e is Error) throw e
    Result.failure(e)
}

val LocalRunner = staticCompositionLocalOf<Runner> { error("no Runner") }

@Composable
fun rememberRunner(actions: CoroutineScope, send: ((String) -> Unit)? = null): Runner {
    val clipboard = LocalClipboard.current
    val runner = retain(actions) { Runner(actions, clipboard) }
    SideEffect {
        runner.clipboard = clipboard
        runner.send = send
    }
    return runner
}
