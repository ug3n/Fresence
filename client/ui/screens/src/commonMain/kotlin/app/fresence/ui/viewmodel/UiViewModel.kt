package app.fresence.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.fresence.media.Live
import app.fresence.media.LiveCounters
import app.fresence.media.LogError
import app.fresence.model.ClientError
import app.fresence.uikit.Runner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlin.coroutines.ContinuationInterceptor

internal fun <T> Runner.runQuietly(key: String, event: String, log: LogError, action: suspend () -> T) =
    run(key, action, onFailure = { if (it.cause !is ClientError.Offline) log(event, emptyArray(), it.cause) })

abstract class UiViewModel : ViewModel() {
    protected val work: CoroutineScope = viewModelScope
    private val children = mutableListOf<UiViewModel>()
    private var closed = false

    init {
        check(work.coroutineContext[ContinuationInterceptor] != null) {
            "view_model_without_main_dispatcher: a ViewModel runs on Dispatchers.Main; tests set it with runOnMainClock"
        }
        LiveCounters.open(Live.ViewModel)
        LiveCounters.open(Live.Scope)
    }

    protected fun <T : UiViewModel> own(child: T): T = child.also(children::add)

    protected open fun onClose() = Unit

    fun close() {
        if (closed) return
        closed = true
        onClose()
        children.forEach(UiViewModel::close)
        work.cancel()
        LiveCounters.close(Live.ViewModel)
        LiveCounters.close(Live.Scope)
    }

    internal suspend fun awaitWorkEnded() {
        work.coroutineContext.job.join()
        children.forEach { it.awaitWorkEnded() }
    }

    override fun onCleared() = close()
}
