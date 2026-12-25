package app.fresence.platform.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes

private const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

fun Context.createNotificationChannel(id: String, @StringRes name: Int, importance: Int = NotificationManager.IMPORTANCE_DEFAULT) {
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, getString(name), importance))
}

fun Context.activityPendingIntent(requestCode: Int, intent: Intent): PendingIntent = PendingIntent.getActivity(this, requestCode, intent, PENDING_FLAGS)
