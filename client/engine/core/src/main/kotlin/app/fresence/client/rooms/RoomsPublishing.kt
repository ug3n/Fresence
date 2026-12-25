package app.fresence.client.rooms

import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.pause
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val FIRST = 1.seconds
private val CAP = 1.minutes

// Publishes for each account, and again each time its device was loaded from disk.
internal class RoomsPublishing(private val env: CoreEnv, private val identity: Identity) {
    suspend fun run(publish: suspend () -> Unit, reopened: suspend () -> Unit) {
        identity.state.filterIsInstance<IdentityState.Ready>().map { it.account }.distinctUntilChanged().collectLatest {
            identity.reloads.collect { reloads ->
                untilLoaded(publish)
                if (reloads > 0) reopened()
            }
        }
    }

    // After a failed state write no other caller may come to load the device again, so this one asks until it can.
    private suspend fun untilLoaded(publish: suspend () -> Unit) {
        val backoff = Backoff(FIRST, CAP)
        while (true) {
            try {
                return publish()
            } catch (e: MlsStateLost) {
                env.log.warn("rooms_publish_failed", cause = e)
                env.pace.pause(backoff.next())
            }
        }
    }
}
