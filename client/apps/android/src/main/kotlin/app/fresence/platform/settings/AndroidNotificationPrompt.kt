package app.fresence.platform.settings

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import app.fresence.runningDemo
import app.fresence.ui.platform.NotificationPrompt

private const val ASKED_KEY = "notifications_asked"

class AndroidNotificationPrompt(private val context: Context, private val rationaleShown: (String) -> Boolean, private val request: suspend (String) -> Unit) :
    NotificationPrompt {
    private val prefs = context.getSharedPreferences(ACCESS_PREFS, Context.MODE_PRIVATE)

    override val due: Boolean
        get() = runningDemo == null && !canPostNotifications(context) && !prefs.getBoolean(ASKED_KEY, false) &&
            !context.refusedBefore(Manifest.permission.POST_NOTIFICATIONS) && !rationaleShown(Manifest.permission.POST_NOTIFICATIONS)

    override suspend fun ask() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        prefs.edit { putBoolean(ASKED_KEY, true) }
        request(Manifest.permission.POST_NOTIFICATIONS)
    }
}
