package app.fresence.platform.collect

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.RemoteException
import android.os.ext.SdkExtensions
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.fresence.BuildConfig
import app.fresence.client.collect.SleepReading
import app.fresence.client.collect.SleepSession
import app.fresence.client.collect.SleepStage
import app.fresence.client.collect.StepsReading
import app.fresence.client.collect.healthSteps
import app.fresence.client.collect.midnightsBack
import app.fresence.client.collect.sleepReading
import app.fresence.client.runtime.Logger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val MIN_READ_INTERVAL = 15.minutes
private val STEPS_BUCKET = Duration.ofHours(1)
private val SESSION_LOOKBACK = Duration.ofDays(1)
private const val ON_DEVICE_STEPS_EXTENSION = 20
private val NOT_SLEEPING = setOf(
    SleepSessionRecord.STAGE_TYPE_AWAKE,
    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
)

internal val StepsPermission = HealthPermission.getReadPermission(StepsRecord::class)
internal val SleepPermission = HealthPermission.getReadPermission(SleepSessionRecord::class)

internal fun healthClient(context: Context): HealthConnectClient? =
    if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) HealthConnectClient.getOrCreate(context) else null

internal fun countsStepsOnDevice(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
    SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= ON_DEVICE_STEPS_EXTENSION

internal fun Exception.isHealthFailure() = this is SecurityException || this is IllegalStateException || this is RemoteException || this is IOException

private class Cached<T> {
    var day: LocalDate? = null
    var readAt: TimeMark? = null
    var value: T? = null

    fun startDay(today: LocalDate) {
        if (day == today) return
        day = today
        readAt = null
        value = null
    }

    fun due() = readAt?.let { it.elapsedNow() >= MIN_READ_INTERVAL } ?: true

    fun forget() {
        readAt = null
        value = null
    }
}

class HealthTracker(private val context: Context, private val log: Logger) {
    private val lock = Mutex()
    private val steps = Cached<StepsReading>()
    private val sleep = Cached<SleepReading>()

    @Volatile private var lastGranted = emptySet<String>()

    fun countsSteps(): Boolean = StepsPermission in lastGranted && countsStepsOnDevice()

    suspend fun steps(): StepsReading? = read("steps", StepsPermission, steps) { client, now ->
        val range = TimeRangeFilter.between(now.dayStart().toInstant(), now.toInstant())
        val metrics = setOf(StepsRecord.COUNT_TOTAL)
        val total = client.aggregate(AggregateRequest(metrics, range))[StepsRecord.COUNT_TOTAL]
        val hourly = client.aggregateGroupByDuration(AggregateGroupByDurationRequest(metrics, range, STEPS_BUCKET))
            .groupBy({ it.startTime.atZone(now.zone).hour }, { it.result[StepsRecord.COUNT_TOTAL] ?: 0L })
            .mapValues { it.value.sum() }
        healthSteps(total, hourly, now.hour)
    }

    suspend fun sleep(): SleepReading? = read("sleep", SleepPermission, sleep) { client, now ->
        val midnights = midnightsBack(now.toLocalDate(), now.zone)
        val range = TimeRangeFilter.between(midnights.last().minus(SESSION_LOOKBACK), now.toInstant())
        val sessions = buildList {
            var page: String? = null
            do {
                val response = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, range, pageToken = page))
                response.records.mapTo(this) { it.toSession() }
                page = response.pageToken
            } while (page != null)
        }
        sleepReading(sessions, midnights)
    }

    private suspend fun <T> read(source: String, permission: String, cache: Cached<T>, load: suspend (HealthConnectClient, ZonedDateTime) -> T?): T? {
        if (!BuildConfig.HEALTH_ACCESS) return null
        return lock.withLock {
            val client = healthClient(context)
            if (client == null) {
                lastGranted = emptySet()
                return null
            }
            val now = ZonedDateTime.now()
            cache.startDay(now.toLocalDate())
            try {
                val granted = client.permissionController.getGrantedPermissions().also { lastGranted = it }
                if (permission !in granted) {
                    cache.forget()
                    return null
                }
                val mayRead = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted || inForeground()
                if (mayRead && cache.due()) {
                    cache.readAt = TimeSource.Monotonic.markNow()
                    cache.value = load(client, now)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!e.isHealthFailure()) throw e
                log.warn("health_read_failed", "source" to source, cause = e)
            }
            cache.value
        }
    }

    private fun inForeground(): Boolean {
        val process = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(process)
        return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}

private fun ZonedDateTime.dayStart() = toLocalDate().atStartOfDay(zone)

private fun SleepSessionRecord.toSession() = SleepSession(
    startTime,
    endTime,
    stages.map { SleepStage(it.startTime, it.endTime, asleep = it.stage !in NOT_SLEEPING) },
)
