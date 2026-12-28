package app.fresence.platform.perf

import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.core.content.edit
import app.fresence.BuildConfig
import app.fresence.LOG_PREFS
import app.fresence.client.runtime.Logger
import app.fresence.platform.settings.isBatteryUnrestricted
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.ReportConsent
import io.sentry.SentryLevel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.Date
import kotlin.time.Clock

private const val ENERGY_EVENT = "energy_day"
private const val ENERGY_DAY = "energy_day"

private val EnergyJson = Json { ignoreUnknownKeys = true }

class EnergyReports(
    private val context: Context,
    private val scope: CoroutineScope,
    io: CoroutineDispatcher,
    private val log: Logger,
    private val reports: LogReports,
    private val consent: ReportConsent,
    private val sharing: () -> Boolean,
    private val rooms: () -> Int,
) : SourceMeter {
    private val inOrder = io.limitedParallelism(1)
    private val meter by lazy {
        EnergyMeter(
            BuildConfig.VERSION_NAME,
            PhoneEnergy(context, sharing, rooms),
            PrefsEnergyStore(context),
            Clock.System,
            mayReport = { since -> consent.allows(Date(since.toEpochMilliseconds())) },
            report = ::send,
        )
    }
    private var visible = false
    private var screenOn = context.getSystemService(PowerManager::class.java).isInteractive

    fun appVisible(visible: Boolean) {
        this.visible = visible
        if (visible) screenOn = true
        enter()
    }

    fun screen(on: Boolean) {
        screenOn = on
        enter()
    }

    override fun cpuNanos(): Long = Debug.threadCpuTimeNanos()

    override fun spent(source: String, cpuNanos: Long) = meter.spent(source, cpuNanos)

    private fun enter() {
        val phase = when {
            !screenOn -> EnergyPhase.SCREEN_OFF
            visible -> EnergyPhase.OPEN
            else -> EnergyPhase.SCREEN_ON
        }
        val at = SystemClock.elapsedRealtime()
        scope.launch(inOrder) { meter.enter(phase, at) }
    }

    private fun send(fields: Array<Pair<String, Any?>>) {
        log.info(ENERGY_EVENT, *fields)
        reports.report(ENERGY_EVENT, fields, level = SentryLevel.INFO)
    }
}

private class PhoneEnergy(private val context: Context, private val sharing: () -> Boolean, private val rooms: () -> Int) : EnergyDevice {
    private val power = context.getSystemService(PowerManager::class.java)
    private val uid = Process.myUid()

    override val startedMs: Long get() = Process.getStartElapsedRealtime()
    override val interactive: Boolean get() = power.isInteractive

    override fun elapsedMs(): Long = SystemClock.elapsedRealtime()

    override fun counters(elapsedMs: Long) = EnergyCounters(
        elapsedMs = elapsedMs,
        cpuMs = Process.getElapsedCpuTime(),
        receivedBytes = TrafficStats.getUidRxBytes(uid),
        sentBytes = TrafficStats.getUidTxBytes(uid),
        packets = TrafficStats.getUidRxPackets(uid) + TrafficStats.getUidTxPackets(uid),
    )

    override fun conditions(): Map<String, String> = mapOf(
        "unrestricted" to isBatteryUnrestricted(context).toString(),
        "background_sharing" to sharing().toString(),
        "power_save" to power.isPowerSaveMode.toString(),
        "standby_bucket" to context.getSystemService(UsageStatsManager::class.java).appStandbyBucket.toString(),
        "metered" to context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered.toString(),
        "rooms" to rooms().toString(),
        "widgets" to placedWidgets().toString(),
    )

    private fun placedWidgets(): Int {
        val widgets = AppWidgetManager.getInstance(context) ?: return 0
        return widgets.getInstalledProvidersForPackage(context.packageName, null).sumOf { widgets.getAppWidgetIds(it.provider).size }
    }
}

private class PrefsEnergyStore(context: Context) : EnergyStore {
    private val prefs = context.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)

    override fun load(): EnergyDay? = prefs.getString(ENERGY_DAY, null)?.let { stored ->
        try {
            EnergyJson.decodeFromString<EnergyDay>(stored)
        } catch (_: SerializationException) {
            null
        }
    }

    override fun save(day: EnergyDay) = prefs.edit { putString(ENERGY_DAY, EnergyJson.encodeToString(day)) }
}
