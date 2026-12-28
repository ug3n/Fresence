package app.fresence.client.delivery.publish

import fresence.local.v1.Outbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// The posts whose first publish pass has not ended. In memory only: a post this process knows nothing of is shown as
// not sent.
internal class FirstTries(private val passesRun: () -> Boolean) {
    private val mutablePosts = MutableStateFlow<Set<String>>(emptySet())
    val posts: StateFlow<Set<String>> = mutablePosts.asStateFlow()

    // Asked again after the edit: a pause that began meanwhile may have forgotten the tries before this one entered.
    suspend fun begin(post: String, queueing: suspend () -> Unit) {
        if (passesRun()) mutablePosts.update { it + post }
        queueing()
        if (!passesRun()) mutablePosts.update { it - post }
    }

    fun carriedBy(box: Outbox): Set<String> = posts.value intersect box.media.map { it.key }.toSet()

    fun ended(carried: Set<String>) = mutablePosts.update { it - carried }

    fun forgetAll() {
        mutablePosts.value = emptySet()
    }

    suspend fun forgetOnPause(pausedKeys: Flow<Map<Any, Any>>) = pausedKeys.collect { if (it.isNotEmpty()) forgetAll() }

    suspend fun <T> forgetIfFails(plan: suspend () -> T): T {
        var planned = false
        try {
            return plan().also { planned = true }
        } finally {
            if (!planned) forgetAll()
        }
    }
}
