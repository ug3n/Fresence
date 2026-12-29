package app.fresence.service

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

interface PushHost {
    fun pushRegistered(installationId: String)

    suspend fun wake(priority: String, originalPriority: String)

    suspend fun retryWake(): Boolean
}

private fun priorityName(priority: Int) = when (priority) {
    RemoteMessage.PRIORITY_HIGH -> "high"
    RemoteMessage.PRIORITY_NORMAL -> "normal"
    else -> "unknown"
}

// A push only says "connect": onMessageReceived runs on a worker thread and must finish within the window FCM gives a
// high-priority message, so wake() is bounded by the host.
class FresenceMessagingService : FirebaseMessagingService() {
    private val host: PushHost get() = application as PushHost

    override fun onRegistered(installationId: String) = host.pushRegistered(installationId)

    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        host.wake(priorityName(message.priority), priorityName(message.originalPriority))
    }
}
