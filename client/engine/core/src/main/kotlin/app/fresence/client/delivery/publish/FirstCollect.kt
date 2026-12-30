package app.fresence.client.delivery.publish

import app.fresence.client.runtime.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

private val LONGEST_WAIT = 10.seconds

// Before the first collect of a run "no readings" means "not read yet", and a section made of it takes the readings of the
// last run away from the rooms. A failed collect ends the wait too: the hide rules may have changed since that run.
internal class FirstCollect(private val log: Logger, expected: Boolean) {
    private val over = MutableStateFlow(!expected)
    val isOver: StateFlow<Boolean> = over.asStateFlow()

    fun over() {
        over.value = true
    }

    suspend fun await(changes: Flow<*>, withdraws: () -> Boolean) {
        val ended = withTimeoutOrNull(LONGEST_WAIT) { combine(over, changes) { isOver, _ -> isOver || withdraws() }.first { it } }
        if (ended != null) return
        log.warn("first_collect_overdue")
        over()
    }
}
