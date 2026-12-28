package app.fresence.platform.settings

import android.content.Context
import android.content.Intent
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import app.fresence.ui.platform.EnergyUsage
import app.fresence.ui.platform.Traffic
import kotlin.time.Duration.Companion.milliseconds

fun isBatteryUnrestricted(context: Context): Boolean = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

fun openBatteryExemptionRequest(context: Context) {
    context.startFirst(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

// Settings answers this action since Android 12, the SDK names it only since API 35.
private const val BATTERY_USAGE_OF_APP = "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL"

fun openAppBatteryUsage(context: Context) {
    val app = Uri.parse("package:${context.packageName}")
    context.startFirst(
        Intent(BATTERY_USAGE_OF_APP, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

internal val ColorOsMakers = setOf("oppo", "oneplus", "realme")

fun readEnergyUsage(context: Context) = EnergyUsage(
    batteryUnrestricted = isBatteryUnrestricted(context),
    traffic = ownTraffic(SystemClock.elapsedRealtime()),
    vendorAutostart = Build.MANUFACTURER.lowercase() in ColorOsMakers,
)

private fun ownTraffic(now: Long): Traffic? {
    val uid = Process.myUid()
    val received = TrafficStats.getUidRxBytes(uid)
    val sent = TrafficStats.getUidTxBytes(uid)
    if (received == TrafficStats.UNSUPPORTED.toLong() || sent == TrafficStats.UNSUPPORTED.toLong()) return null
    return Traffic(received, sent, now.milliseconds)
}
