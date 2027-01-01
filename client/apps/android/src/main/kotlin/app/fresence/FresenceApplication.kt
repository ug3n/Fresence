package app.fresence

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import app.fresence.card.tile.CoalescedLoads
import app.fresence.card.tile.SharedAnimations
import app.fresence.client.Core
import app.fresence.client.CoreGraph
import app.fresence.client.CorePlatform
import app.fresence.client.CoreSlot
import app.fresence.client.refresh.RefreshHost
import app.fresence.client.rpc.TracedLogger
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.SystemClock
import app.fresence.client.store.NewerDataException
import app.fresence.client.store.Stores
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import app.fresence.model.Updater
import app.fresence.platform.clip.CLIP_PREFS
import app.fresence.platform.clip.CameraClipRecorder
import app.fresence.platform.clip.GalleryClipMaker
import app.fresence.platform.clip.MediaMetadataFrameExtractor
import app.fresence.platform.collect.ACCESSORY_PREFS
import app.fresence.platform.collect.AndroidCollector
import app.fresence.platform.collect.ForegroundTracker
import app.fresence.platform.collect.androidCollector
import app.fresence.platform.collect.devicePower
import app.fresence.platform.crypto.Argon2ktArgon2id
import app.fresence.platform.haptic.RichHaptics
import app.fresence.platform.log.AndroidLogger
import app.fresence.platform.outgoingDir
import app.fresence.platform.perf.EnergyReports
import app.fresence.platform.photo.BitmapPhotoEncoder
import app.fresence.platform.settings.ACCESS_PREFS
import app.fresence.platform.settings.canPostNotifications
import app.fresence.platform.state.androidStateKey
import app.fresence.service.BackgroundSharingSetting
import app.fresence.service.NoticeSources
import app.fresence.service.Notifier
import app.fresence.service.PresenceService
import app.fresence.service.PushHost
import app.fresence.service.PushRegistration
import app.fresence.service.SERVICE_PREFS
import app.fresence.service.dropWakeRetry
import app.fresence.service.initFirebase
import app.fresence.service.planWakeRetry
import app.fresence.service.registerWithFcm
import app.fresence.service.serviceWanted
import app.fresence.ui.app.AppState
import app.fresence.ui.builtinSources
import app.fresence.ui.feedback.BuildValues
import app.fresence.ui.feedback.ImageFailureListener
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.LogSession
import app.fresence.ui.feedback.ReportConsent
import app.fresence.ui.feedback.SentReportsFile
import app.fresence.ui.feedback.reportCrashesOnly
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.firstCardLayouts
import app.fresence.ui.platform.DeviceToggle
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.report.SentReports
import app.fresence.ui.room.SeenMediaFile
import app.fresence.uikit.attempt
import app.fresence.widget.Glyphs
import app.fresence.widget.WidgetFeed
import app.fresence.widget.publishWidgetPreviews
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import fresence.content.v1.DeviceKind
import fresence.delivery.v1.PushProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.sentry.Sentry
import io.sentry.android.core.SentryAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import app.fresence.client.delivery.Network as LinkNetwork

private const val LOG_DIR = "logs"
private const val SENT_REPORTS_FILE = "feedback.json"
private const val CRASH_REPORTS_SINCE = "crash_reports_since"
private const val AUTOMATIC_UPDATES = "automatic_updates"
private const val SEEN_MEDIA_FILE = "seen-media.json"
private const val MEDIA_DIR = "media"
private const val EMULATOR_HOST = "10.0.2.2"

private val PREFS_FILES = listOf(LOG_PREFS, ACCESS_PREFS, CLIP_PREFS, SERVICE_PREFS, ACCESSORY_PREFS)

// FCM gives a high-priority message's onMessageReceived about 20 seconds before the process may be stopped.
private val WAKE_SYNC_TIMEOUT = 15.seconds

val Context.app: FresenceApplication get() = applicationContext as FresenceApplication

private class StoredToggle(initial: Boolean, private val store: (Boolean) -> Unit) : DeviceToggle {
    private val state = MutableStateFlow(initial)
    override val enabled: StateFlow<Boolean> = state

    override fun set(enabled: Boolean) {
        store(enabled)
        state.value = enabled
    }
}

sealed interface Launched

class Running(val core: Core, val state: AppState, val generation: Int) : Launched

// The data is a newer release's: no core is built and none of it is touched.
data object NewerData : Launched

class FresenceApplication :
    Application(),
    SingletonImageLoader.Factory,
    PushHost {
    val logs: LogFile by lazy {
        val session = LogSession(BuildConfig.VERSION_NAME, "Android ${Build.VERSION.RELEASE}", "${Build.MANUFACTURER} ${Build.MODEL}")
        LogFile(File(noBackupFilesDir, LOG_DIR), session) { Clock.System.now() }
    }
    private val reports = LogReports { Clock.System.now() }
    val log: Logger by lazy { TracedLogger(AndroidLogger(reports, logs)) }
    val sentReports: SentReports by lazy {
        SentReportsFile(File(filesDir, SENT_REPORTS_FILE).toPath()) { log.error("feedback_reports_read_failed", cause = it) }
    }
    val seenMedia: SeenMedia by lazy {
        SeenMediaFile(
            File(filesDir, SEEN_MEDIA_FILE).toPath(),
            { log.error("seen_media_read_failed", cause = it) },
        ) { log.warn("seen_media_write_failed", cause = it) }
    }
    val haptics: RichHaptics by lazy { RichHaptics(this, log) }
    val reportConsent: ReportConsent by lazy {
        val prefs = getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
        ReportConsent(prefs.getLong(CRASH_REPORTS_SINCE, 0)) { prefs.edit().putLong(CRASH_REPORTS_SINCE, it).apply() }
    }
    val automaticUpdates: DeviceToggle by lazy {
        val prefs = getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
        StoredToggle(prefs.getBoolean(AUTOMATIC_UPDATES, true)) { prefs.edit().putBoolean(AUTOMATIC_UPDATES, it).apply() }
    }
    lateinit var foreground: ForegroundTracker
        private set

    val dispatchers = CoreDispatchers.Default

    val canSelfUpdate: Boolean get() = BuildConfig.SELF_UPDATE && BuildConfig.BUILD_TYPE == "release"

    val actions: CoroutineScope = MainScope()

    // A take must survive the activity, so the recorder cannot belong to one.
    val clipRecorder: CameraClipRecorder by lazy { CameraClipRecorder(this, actions, log) }

    val collector: AndroidCollector by lazy {
        androidCollector(this, foreground, HttpClient(OkHttp), log, energy)
    }

    val energy: EnergyReports by lazy {
        EnergyReports(
            this,
            actions,
            dispatchers.io,
            log,
            reports,
            reportConsent,
            sharing = { backgroundSharing.enabled.value },
            rooms = { running?.core?.model?.value?.rooms?.size ?: 0 },
        )
    }

    val widgets: WidgetFeed by lazy {
        val first = checkNotNull(running) { "widgets need a core" }
        val model = runs.flatMapLatest { it.core.model }.stateIn(actions, SharingStarted.Eagerly, first.core.model.value)
        val canvases = runs.flatMapLatest { it.core.customTiles.canvases }.stateIn(actions, SharingStarted.Eagerly, first.core.customTiles.canvases.value)
        WidgetFeed(this, model, canvases)
    }

    private val mediaDir by lazy { File(noBackupFilesDir, MEDIA_DIR) }
    private val stateKey by lazy(::androidStateKey)
    private val link = MutableStateFlow(LinkNetwork(available = true, metered = false))
    private val linkCarry = LinkCarry()
    private val appVisible = MutableStateFlow(false)
    val deviceOnline: Flow<Boolean> = link.map { it.available }.distinctUntilChanged()
    val backgroundSharing: BackgroundSharingSetting by lazy { BackgroundSharingSetting(this) }

    private lateinit var slot: CoreSlot<Launched>
    private lateinit var notifier: Notifier

    // Waits for the first build; null when the data is a newer release's.
    val running: Running? get() = slot.currentBlocking() as? Running
    val runs: Flow<Running> get() = slot.changes.filterIsInstance()

    fun setAppVisible(visible: Boolean) {
        appVisible.value = visible
        energy.appVisible(visible)
    }

    private val push by lazy {
        PushRegistration(
            allowed = { canPostNotifications(this) },
            register = { registerWithFcm(this, log) },
            set = { running?.core?.setPushTarget(PushProvider.PUSH_PROVIDER_FCM, it) },
            clear = { running?.core?.clearPushTarget() },
        )
    }

    // The permission can change outside the app (system settings) or in its dialog, both end in a resume.
    fun refreshPushTarget() {
        actions.launch { push.refresh() }
    }

    override fun pushRegistered(installationId: String) {
        actions.launch { push.registered(installationId) }
    }

    override suspend fun wake(priority: String, originalPriority: String) {
        planWakeRetry(this)
        val core = running?.core
        if (core == null || core.syncOnce(WAKE_SYNC_TIMEOUT)) dropWakeRetry(this)
        log.info("push_wake_synced", "priority" to priority, "original_priority" to originalPriority)
    }

    override suspend fun retryWake(): Boolean {
        val core = withContext(dispatchers.io) { running?.core } ?: return true
        return withContext(dispatchers.default) { core.syncOnce(WAKE_SYNC_TIMEOUT) }.also { log.info(if (it) "wake_retry_done" else "wake_retry_unfinished") }
    }

    override fun onCreate() {
        super.onCreate()
        StrictModeGuard.install()
        actions.launch(Dispatchers.IO) { PREFS_FILES.forEach { getSharedPreferences(it, Context.MODE_PRIVATE).all } }
        if (BuildConfig.DEV_PROXY.isNotEmpty()) routeEmulatorHost(BuildConfig.DEV_PROXY)
        initFirebase(this, BuildValues.load().firebase)
        reportCrashes()
        foreground = ForegroundTracker(this)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        changed(active, active?.let(connectivity::getNetworkCapabilities))
        slot = CoreSlot(
            close = {
                if (it is Running) {
                    it.state.close()
                    it.core.close()
                }
            },
            erase = { Stores.eraseAccount(noBackupFilesDir, mediaDir, outgoingDir(this)) },
            builds = dispatchers.io,
        )
        actions.launch(dispatchers.io) { slot.open(::build) }
        val sources = runs.map { NoticeSources(it.core.model, it.core.stickerArrivals, it.core.postArrivals) }
        notifier = Notifier(this, sources, actions, log).also { it.start() }
        followDefaultNetwork(connectivity)
        actions.launch {
            if (slot.await() is Running) widgets.start()
        }
        publishShortcuts(this)
        actions.launch {
            combine(runs, appVisible, ::Pair).collect { (running, visible) ->
                running.core.setRefreshHost(if (visible) RefreshHost.Foreground else RefreshHost.Background)
            }
        }
        actions.launch {
            serviceWanted(backgroundSharing.enabled, appVisible).collect { wanted ->
                if (!wanted) stopService(Intent(this@FresenceApplication, PresenceService::class.java))
            }
        }
        actions.launch(Dispatchers.Default) {
            if (slot.await() !is Running) return@launch
            attempt { publishWidgetPreviews(this@FresenceApplication) }
                .onSuccess { published -> if (!published) log.warn("widget_previews_rate_limited") }
                .onFailure { log.warn("widget_previews_publish_failed", cause = it) }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        actions.launch { if (slot.await() is Running) widgets.themeChanged() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) Glyphs.trim()
    }

    private val crashedLastRun = AtomicBoolean(false)

    private fun reportCrashes() {
        if (!BuildConfig.REPORT_CRASHES) return
        val dsn = BuildValues.load().sentryDsn ?: return
        SentryAndroid.init(this) { options ->
            options.reportCrashesOnly(dsn, BuildConfig.VERSION_NAME, "android", reportConsent)
            options.isEnableActivityLifecycleBreadcrumbs = false
            options.isEnableAppLifecycleBreadcrumbs = false
            options.isEnableSystemEventBreadcrumbs = false
            options.isEnableAppComponentBreadcrumbs = false
            options.isEnableNetworkEventBreadcrumbs = false
            options.isEnableUserInteractionBreadcrumbs = false
        }
        crashedLastRun.set(Sentry.isCrashedLastRun() == true)
    }

    fun takeCrashedLastRun(): Boolean = crashedLastRun.getAndSet(false)

    private fun followDefaultNetwork(connectivity: ConnectivityManager) {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                changed(network, capabilities)
                running?.core?.setNetwork(link.value)
            }

            override fun onLost(network: Network) {
                changed(network, null)
                running?.core?.setNetwork(link.value)
            }
        })
    }

    private fun changed(network: Network?, capabilities: NetworkCapabilities?) {
        link.value = LinkNetwork(capabilities.reachesInternet(), capabilities.metered(), network?.networkHandle ?: 0)
    }

    private fun build(generation: Int): Launched {
        val env = CoreEnv(CoroutineScope(SupervisorJob()), dispatchers, SystemClock, log)
        val device = DeviceInfo(DeviceName(deviceName()), deviceKind())
        val core = try {
            CoreGraph(argon2 = Argon2ktArgon2id()).core(
                env, noBackupFilesDir, listOf(filesDir, cacheDir), mediaDir, { stateKey },
                platform = { stores ->
                    CorePlatform(
                        "android",
                        BuildConfig.VERSION_NAME,
                        updater(stores),
                        device,
                        BuildConfig.SERVER_ORIGIN,
                        mediaDir,
                        automaticUpdates = { automaticUpdates.enabled.value },
                        power = devicePower(this),
                    )
                },
                collector = collector, thumbnails = MediaMetadataFrameExtractor(),
                trimmer = GalleryClipMaker(this, log), photos = BitmapPhotoEncoder(cacheDir, log),
                copiesDir = outgoingDir(this),
                starterLayouts = { firstCardLayouts(DeviceKind.DEVICE_KIND_PHONE.builtinSources(), it) },
            )
        } catch (_: NewerDataException) {
            return NewerData
        }
        core.setNetwork(link.value)
        core.setPresent(getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        core.start()
        return Running(core, AppState(core, BuildConfig.VERSION_NAME, actions, linkCarry = linkCarry) { startOver(generation) }, generation)
    }

    private fun updater(stores: Stores): Updater? {
        if (!canSelfUpdate) return null
        val mirror = stores.keys.state.value.server.ifEmpty { BuildConfig.SERVER_ORIGIN }
        return releaseUpdater(mirror, dispatchers.io)
    }

    private suspend fun startOver(generation: Int) {
        if (slot.startOver(generation, ::build)) push.refresh()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(CoalescedLoads())
            add(SharedAnimations(AnimatedImageDecoder.Factory()))
        }
        .eventListener(ImageFailureListener(Clock.System::now) { event, fields, cause -> log.warn(event, *fields, cause = cause) })
        .build()
}

// A dev build on a phone reaches the dev server's emulator-only address through a host relay behind adb reverse.
private fun routeEmulatorHost(relay: String) {
    val proxy = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(relay.substringBefore(':'), relay.substringAfter(':').toInt())))
    val system = ProxySelector.getDefault()
    ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = if (uri.host == EMULATOR_HOST) proxy else system.select(uri)

        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = system.connectFailed(uri, address, error)
    })
}

private fun NetworkCapabilities?.reachesInternet() = this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

private fun NetworkCapabilities?.metered() = this != null &&
    !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
    !hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
