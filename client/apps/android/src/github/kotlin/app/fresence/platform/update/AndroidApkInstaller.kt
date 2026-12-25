package app.fresence.platform.update

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import app.fresence.R
import app.fresence.client.selfupdate.ReleaseInstaller
import app.fresence.platform.fileProviderAuthority
import app.fresence.platform.notify.activityPendingIntent
import app.fresence.platform.notify.createNotificationChannel
import app.fresence.platform.settings.canPostNotifications
import java.io.File

private const val APK_MIME = "application/vnd.android.package-archive"
private const val CHANNEL_ID = "update"
private const val NOTIFICATION_ID = 3

class AndroidApkInstaller(private val context: Context) : ReleaseInstaller {
    override fun install(file: File, version: String) {
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority(context), file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (inForeground()) context.startActivity(intent) else notifyReady(intent, version)
    }

    private fun inForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun notifyReady(install: Intent, version: String) {
        context.createNotificationChannel(CHANNEL_ID, R.string.update_channel)
        val tap = context.activityPendingIntent(0, install)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_presence)
            .setContentTitle(context.getString(R.string.update_ready_title, version))
            .setContentText(context.getString(R.string.update_ready_text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        if (canPostNotifications(context)) NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }
}
