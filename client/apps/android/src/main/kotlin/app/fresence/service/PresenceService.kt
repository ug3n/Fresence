package app.fresence.service

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.fresence.FresenceActivity
import app.fresence.R
import app.fresence.app
import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.Elements
import app.fresence.model.AccountContent
import app.fresence.platform.collect.Foreground
import app.fresence.platform.collect.MediaNotificationListenerService
import app.fresence.platform.collect.pairedAudioEvents
import app.fresence.platform.collect.readBatteryIntent
import app.fresence.platform.notify.activityPendingIntent
import app.fresence.platform.notify.createNotificationChannel
import app.fresence.platform.perf.measure
import app.fresence.platform.settings.hasNotificationAccess
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.seconds

private const val CHANNEL_ID = "presence"
private const val NOTIFICATION_ID = 1
private const val LOW_BATTERY_PERCENT = 15
private const val MEDIA = "media"
private const val APP = "app"
private const val APP_POLL = "app_poll"
private const val GAME = "game"
private const val STEPS = "steps"
private const val STEPS_ALARM_TAG = "steps"
private val FOREGROUND_APP_POLL_INTERVAL = 5.seconds
private val ENGAGED_AFTER_SCREEN_ON = 3.seconds

internal fun shouldPublishBattery(previous: BatteryReading?, current: BatteryReading?, interactive: Boolean): Boolean {
    if (current == previous) return false
    if (interactive || previous == null || current == null) return true
    return current.charging != previous.charging || crossedLowThreshold(previous.percent, current.percent)
}

internal fun shouldWatchMediaSessions(content: AccountContent?, notificationAccess: Boolean): Boolean =
    notificationAccess && content != null && Elements.referenced(content, MEDIA)

internal fun readsForegroundApp(content: AccountContent?): Boolean =
    content != null && (Elements.referenced(content, APP) || Elements.referenced(content, GAME))

internal fun countsSteps(content: AccountContent?): Boolean = content != null && Elements.referenced(content, STEPS)

internal fun nextStepsRefresh(now: ZonedDateTime): ZonedDateTime = minOf(
    now.plusHours(1),
    now.toLocalDate().plusDays(1).atStartOfDay(now.zone),
)

private fun crossedLowThreshold(previous: Int, current: Int) = (previous > LOW_BATTERY_PERCENT) != (current > LOW_BATTERY_PERCENT)

class PresenceService : LifecycleService() {
    private val core get() = app.running?.core
    private val collector get() = app.collector
    private val tasks by lazy {
        lifecycleScope + CoroutineExceptionHandler { _, e -> app.log.error("service_task_failed", cause = e) }
    }
    private var lastForeground: Foreground? = null
    private var lastBattery: BatteryReading? = null
    private var foregroundPollJob: Job? = null
    private var engageJob: Job? = null
    private var watchingMediaSessions = false
    private var watchedControllers: List<MediaController> = emptyList()
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val stepsAlarm = AlarmManager.OnAlarmListener {
        scheduleStepsRefresh()
        tasks.launch { collector.refreshSteps() }
    }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private var interactive = false
    private var present = false
    private var engaged = false
    private var content: AccountContent? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> screenOn()
                Intent.ACTION_USER_PRESENT -> {
                    updatePresent(unlocked = true)
                    engage()
                }
                Intent.ACTION_SCREEN_OFF -> screenOff()
                Intent.ACTION_SHUTDOWN -> collector.saveSteps()
                AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> collector.sourceChanged()
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> collector.sourceChanged()
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> updateEngagedWork()
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val reading = readBatteryIntent(intent)
            val publish = shouldPublishBattery(lastBattery, reading, interactive)
            lastBattery = reading
            if (publish) collector.sourceChanged()
        }
    }

    private val pairedAudioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = collector.sourceChanged()
    }

    // The sessions listener fires only when the session list changes, not on a track change inside a session.
    private val mediaControllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = collector.sourceChanged()
        override fun onPlaybackStateChanged(state: PlaybackState?) = collector.sourceChanged()
    }

    private val mediaSessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        watchControllers(controllers.orEmpty())
        collector.sourceChanged()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(), serviceType())
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        if (app.running == null) return stopSelf()
        tasks.launch {
            app.runs.map { it.core }.distinctUntilChanged().collect { it.setPresent(present) }
        }
        tasks.launch {
            app.runs.flatMapLatest { it.core.model }.map { it.me?.content }.distinctUntilChanged().collect {
                content = it
                scheduleStepsRefresh()
                updateEngagedWork()
                syncMediaSessionWatch()
            }
        }
        tasks.launch {
            MediaNotificationListenerService.connected.collect {
                syncMediaSessionWatch()
                collector.sourceChanged()
            }
        }
        interactive = power.isInteractive
        updatePresent()
        val systemEvents = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SHUTDOWN)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        registerReceiver(systemReceiver, systemEvents)
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // Bluetooth sends from its own uid, which a receiver that is not exported never hears.
        ContextCompat.registerReceiver(this, pairedAudioReceiver, pairedAudioEvents(), ContextCompat.RECEIVER_EXPORTED)
        syncMediaSessionWatch()
        engage()
    }

    private fun screenOn() {
        app.widgets.screenOn()
        app.energy.screen(on = true)
        interactive = true
        updatePresent()
        syncMediaSessionWatch()
        collector.sourceChanged()
        engageJob?.cancel()
        engageJob = tasks.launch {
            delay(ENGAGED_AFTER_SCREEN_ON)
            updatePresent()
            engage()
        }
    }

    private fun engage() {
        if (engaged || !present) return
        engaged = true
        engageJob?.cancel()
        updateEngagedWork()
    }

    private fun screenOff() {
        app.widgets.screenOff()
        app.energy.screen(on = false)
        interactive = false
        engaged = false
        engageJob?.cancel()
        updatePresent()
        updateEngagedWork()
    }

    private fun updatePresent(unlocked: Boolean = !keyguard.isKeyguardLocked) {
        present = interactive && unlocked
        core?.setPresent(present)
    }

    private fun updateEngagedWork() {
        val shown = content.takeIf { engaged }
        if (readsForegroundApp(shown) && !power.isPowerSaveMode) startForegroundAppPolling() else stopForegroundAppPolling()
    }

    // Not a wakeup alarm: the hardware counts while the phone sleeps, the read can wait for it to wake.
    private fun scheduleStepsRefresh() {
        alarms.cancel(stepsAlarm)
        if (!countsSteps(content)) return
        val at = nextStepsRefresh(ZonedDateTime.now()).toInstant().toEpochMilli()
        alarms.set(AlarmManager.RTC, at, STEPS_ALARM_TAG, stepsAlarm, null)
    }

    private fun syncMediaSessionWatch() {
        if (shouldWatchMediaSessions(content, hasNotificationAccess(this))) watchMediaSessions() else unwatchMediaSessions()
    }

    private fun watchMediaSessions() {
        if (watchingMediaSessions) return
        val manager = getSystemService(MediaSessionManager::class.java)
        val listener = ComponentName(this, MediaNotificationListenerService::class.java)
        manager.addOnActiveSessionsChangedListener(mediaSessionListener, listener)
        watchingMediaSessions = true
        watchControllers(manager.getActiveSessions(listener))
    }

    private fun unwatchMediaSessions() {
        if (!watchingMediaSessions) return
        getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(mediaSessionListener)
        watchingMediaSessions = false
        watchControllers(emptyList())
    }

    private fun watchControllers(controllers: List<MediaController>) {
        watchedControllers.forEach { it.unregisterCallback(mediaControllerCallback) }
        controllers.forEach { it.registerCallback(mediaControllerCallback) }
        watchedControllers = controllers
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        if (app.running == null) return super.onDestroy()
        stopForegroundAppPolling()
        unregisterReceiver(systemReceiver)
        unregisterReceiver(batteryReceiver)
        alarms.cancel(stepsAlarm)
        unregisterReceiver(pairedAudioReceiver)
        unwatchMediaSessions()
        core?.setPresent(false)
        super.onDestroy()
    }

    private fun startForegroundAppPolling() {
        if (foregroundPollJob?.isActive == true) return
        foregroundPollJob = tasks.launch {
            while (true) {
                val current = withContext(app.dispatchers.io) { app.energy.measure(APP_POLL) { app.foreground.read() } }
                if (current != lastForeground) {
                    lastForeground = current
                    collector.sourceChanged()
                }
                delay(FOREGROUND_APP_POLL_INTERVAL)
            }
        }
    }

    private fun stopForegroundAppPolling() {
        foregroundPollJob?.cancel()
        foregroundPollJob = null
    }

    private fun createNotificationChannel() {
        createNotificationChannel(CHANNEL_ID, R.string.service_channel, NotificationManager.IMPORTANCE_LOW)
    }

    private fun notification(): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_presence)
        .setContentTitle(getString(R.string.service_notification_title))
        .setOngoing(true)
        .setContentIntent(openAppIntent())
        .build()

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, FresenceActivity::class.java)
        return activityPendingIntent(0, intent)
    }

    companion object {
        fun serviceType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
    }
}
