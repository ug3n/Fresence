package app.fresence.client.delivery

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

val ABSENT_GRACE = 30.seconds

enum class StreamPolicy { Always, WhilePresent }

// Whether the platform wants the stream open. Desktop holds it all the time. Android holds it while the user is
// present and for ABSENT_GRACE after, so a quick lock and unlock does not reconnect.
class StreamHold(private val policy: StreamPolicy, private val grace: Duration = ABSENT_GRACE) {
    private val mutablePresent = MutableStateFlow(false)
    private val mutableHolds = MutableStateFlow(policy == StreamPolicy.Always)

    val present: StateFlow<Boolean> = mutablePresent.asStateFlow()
    val holds: StateFlow<Boolean> = mutableHolds.asStateFlow()

    fun setPresent(present: Boolean) {
        mutablePresent.value = present
    }

    suspend fun run() {
        if (policy == StreamPolicy.Always) return
        mutablePresent.collectLatest { present ->
            if (present) {
                mutableHolds.value = true
            } else {
                delay(grace)
                mutableHolds.value = false
            }
        }
    }
}
