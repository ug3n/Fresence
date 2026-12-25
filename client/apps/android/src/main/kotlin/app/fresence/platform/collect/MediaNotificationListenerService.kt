package app.fresence.platform.collect

import android.service.notification.NotificationListenerService
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Registering a notification listener is the only way `MediaSessionManager.getActiveSessions`
 * grants this app access to other apps' media sessions; it does not itself read notifications.
 */
class MediaNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        connectedEvents.tryEmit(Unit)
    }

    companion object {
        private val connectedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        val connected: SharedFlow<Unit> = connectedEvents
    }
}
