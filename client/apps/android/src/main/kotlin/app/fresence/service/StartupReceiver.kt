package app.fresence.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.fresence.app

class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (!shouldRunService(context.app.backgroundSharing.enabled.value, appVisible = false)) return
                // ForegroundServiceStartNotAllowedException (API 31) extends IllegalStateException; the service starts on the next app open.
                try {
                    ContextCompat.startForegroundService(context, Intent(context, PresenceService::class.java))
                } catch (e: IllegalStateException) {
                    context.app.log.warn("startup_service_start_denied", "action" to intent.action, cause = e)
                }
            }
        }
    }
}
