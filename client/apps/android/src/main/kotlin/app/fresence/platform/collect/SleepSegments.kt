package app.fresence.platform.collect

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import app.fresence.app
import app.fresence.client.collect.PAST_NIGHTS
import app.fresence.client.collect.SleepReading
import app.fresence.client.collect.SleepSession
import app.fresence.client.collect.midnightsBack
import app.fresence.client.collect.sleepReading
import app.fresence.client.runtime.Logger
import app.fresence.platform.settings.hasActivityRecognition
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.SleepSegmentEvent
import com.google.android.gms.location.SleepSegmentRequest
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

private const val PREFS = "sleep"
private const val NIGHTS_KEY = "nights"
private const val SUBSCRIBED_KEY = "subscribed"
private val KEPT = Duration.ofDays(PAST_NIGHTS + 2L)

/** The nights the Sleep API of Google Play services reported; without Play services there are none. */
class SleepSegments(private val context: Context, private val log: Logger) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var requested = false

    fun read(now: ZonedDateTime = ZonedDateTime.now()): SleepReading? {
        if (!hasActivityRecognition(context)) return null
        subscribe()
        return sleepReading(nights(), midnightsBack(now.toLocalDate(), now.zone))
    }

    @Synchronized
    fun record(reported: List<SleepSession>, now: Instant = Instant.now()) {
        val kept = (nights() + reported).distinct().filter { it.end >= now.minus(KEPT) }
        prefs.edit { putStringSet(NIGHTS_KEY, kept.map { "${it.start.toEpochMilli()}-${it.end.toEpochMilli()}" }.toSet()) }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!prefs.getBoolean(SUBSCRIBED_KEY, false)) return
        ActivityRecognition.getClient(context).removeSleepSegmentUpdates(updates())
        prefs.edit { putBoolean(SUBSCRIBED_KEY, false) }
        requested = false
    }

    // Play services drops the subscription on reboot and app update, so every new process asks again.
    @SuppressLint("MissingPermission")
    private fun subscribe() {
        if (requested) return
        requested = true
        prefs.edit { putBoolean(SUBSCRIBED_KEY, true) }
        ActivityRecognition.getClient(context)
            .requestSleepSegmentUpdates(updates(), SleepSegmentRequest(SleepSegmentRequest.SEGMENT_EVENTS_ONLY))
            .addOnFailureListener {
                requested = false
                log.warn("sleep_subscribe_failed", cause = it)
            }
    }

    private fun nights(): List<SleepSession> = prefs.getStringSet(NIGHTS_KEY, emptySet()).orEmpty().map {
        val (start, end) = it.split('-').map(String::toLong)
        SleepSession(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end))
    }

    // Mutable, because Play services puts the events into the intent.
    private fun updates(): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, Intent(context, SleepReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }
}

class SleepReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!SleepSegmentEvent.hasEvents(intent)) return
        val nights = SleepSegmentEvent.extractEvents(intent)
            .filter { it.status == SleepSegmentEvent.STATUS_SUCCESSFUL }
            .map { SleepSession(Instant.ofEpochMilli(it.startTimeMillis), Instant.ofEpochMilli(it.endTimeMillis)) }
        context.app.collector.recordSleep(nights)
    }
}
