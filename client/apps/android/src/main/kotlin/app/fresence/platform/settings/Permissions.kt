package app.fresence.platform.settings

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import app.fresence.BuildConfig
import app.fresence.platform.collect.MediaNotificationListenerService

data class Permissions(
    val notificationAccess: Boolean,
    val installedFromFile: Boolean,
    val usageAccess: Boolean,
    val activityRecognition: Boolean,
    val postNotifications: Boolean,
) {
    companion object {
        fun check(context: Context) = Permissions(
            notificationAccess = hasNotificationAccess(context),
            installedFromFile = isInstalledFromFile(context),
            usageAccess = hasUsageAccess(context),
            activityRecognition = hasActivityRecognition(context),
            postNotifications = canPostNotifications(context),
        )
    }
}

// Settings.Secure enabled_notification_listeners, behind NotificationManagerCompat, is written after the system has already
// connected the listener, so the grant is asked of the notification manager itself.
fun hasNotificationAccess(context: Context) = context.getSystemService(NotificationManager::class.java)
    .isNotificationListenerAccessGranted(ComponentName(context, MediaNotificationListenerService::class.java))

// Android 13+ marks apps installed from a file with "Restricted settings": notification access stays blocked until the user
// allows it in App info. The flag itself is behind GET_APP_OPS_STATS, so the install source stands in for it.
fun isInstalledFromFile(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    val source = runCatching { context.packageManager.getInstallSourceInfo(context.packageName).packageSource }.getOrNull()
    return source == PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE || source == PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE
}

fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(AppOpsManager::class.java)
    val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    if (mode != AppOpsManager.MODE_DEFAULT) return mode == AppOpsManager.MODE_ALLOWED
    return granted(context, Manifest.permission.PACKAGE_USAGE_STATS)
}

fun hasActivityRecognition(context: Context) = BuildConfig.HEALTH_ACCESS && granted(context, Manifest.permission.ACTIVITY_RECOGNITION)

fun canPostNotifications(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(context, Manifest.permission.POST_NOTIFICATIONS)

fun hasCameraPermission(context: Context) = granted(context, Manifest.permission.CAMERA)

fun hasCameraHardware(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

internal fun granted(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
