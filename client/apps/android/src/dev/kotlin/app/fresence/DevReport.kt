package app.fresence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.Window
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.fresence.devcapture.Added
import app.fresence.devcapture.Capture
import app.fresence.devcapture.DevCapture
import app.fresence.devcapture.DevCaptureDispatchers
import app.fresence.devcapture.DevReplay
import app.fresence.devcapture.ReplayPhase
import app.fresence.devcapture.ReplaySnapshot
import app.fresence.devcapture.Sent
import app.fresence.devcapture.Staged
import app.fresence.devcapture.Thumbnail
import app.fresence.devcapture.captureReportJson
import app.fresence.devcapture.thumbnail
import app.fresence.devreport.ConnectTunnel
import app.fresence.devreport.DataKind
import app.fresence.devreport.Delivery
import app.fresence.devreport.DevServer
import app.fresence.devreport.DeviceInfo
import app.fresence.devreport.EventRing
import app.fresence.devreport.FirstReachable
import app.fresence.devreport.HttpReportPost
import app.fresence.devreport.NavMode
import app.fresence.devreport.ReadingTape
import app.fresence.devreport.ReportBundle
import app.fresence.devreport.ReportEvent
import app.fresence.devreport.ReportInfo
import app.fresence.devreport.ReportOutbox
import app.fresence.devreport.ReportPart
import app.fresence.devreport.ReportPost
import app.fresence.devreport.ReportState
import app.fresence.devreport.TouchPhase
import app.fresence.devreport.eventsJsonl
import app.fresence.devreport.logEvents
import app.fresence.devreport.reportId
import app.fresence.devreport.reportJson
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import app.fresence.ui.feedback.lastLines
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.uikit.FRAME_ACTION
import app.fresence.uikit.FRAME_SCREEN
import app.fresence.uikit.FRAME_STATE
import app.fresence.uikit.Haptic
import app.fresence.uikit.InspectedScreen
import app.fresence.uikit.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private const val REPORT_PORT = 18082
private const val REPORT_URL = "http://10.0.2.2:$REPORT_PORT/_report"
private const val OUTBOX_DIR = "dev-report"
private const val LOG_TAIL_LINES = 3000
private const val CONNECT_TIMEOUT_SECONDS = 3L
private const val NAVIGATION_MODE = "navigation_mode"
private const val NAVIGATION_THREE_BUTTON = 0
private const val NAVIGATION_TWO_BUTTON = 1
private const val REJECTED_REASON = "report_rejected"
private const val NANOS_PER_MS = 1_000_000L
private const val ROUTE_TAG = "FresenceRoute"
private const val RESTORE_TAG = "FresenceRestore"
private const val RESTORE_DRAWN = "replay_restore_drawn"
private const val ACTION_REPORT = "app.fresence.dev.REPORT"
private const val SHAKE_SAMPLES = 400
private const val SHAKE_SAMPLE_MS = 2L
private const val SHAKE_ACCELERATION = 30f
private const val CAPTURE_KIND = "capture"

@OptIn(ExperimentalCoroutinesApi::class)
internal object DevReport {
    private val ring = EventRing()
    private val tape = ReadingTape()
    private val tapeDispatcher = Dispatchers.Default.limitedParallelism(1)

    @Volatile
    private var route: String? = null

    @Volatile
    private var action: String? = null

    @Volatile
    private var parts: Map<String, String> = emptyMap()

    @Volatile
    private var demo: () -> String? = { null }

    @Volatile
    private var expected: Map<String, String>? = null

    private val requests = MutableSharedFlow<Unit>(replay = 1)

    val requestedShakes: Flow<AccelerometerSample> = requests.flatMapLatest {
        flow {
            repeat(SHAKE_SAMPLES) {
                emit(AccelerometerSample(SystemClock.elapsedRealtime(), SHAKE_ACCELERATION, 0f, 0f))
                delay(SHAKE_SAMPLE_MS)
            }
            requests.resetReplayCache()
        }
    }

    @Volatile
    private var channel: DevFeedbackChannel? = null

    fun install(activity: ComponentActivity, demo: () -> String?) {
        this.demo = demo
        activity.window.apply { callback = RecordingCallback(callback, ring) }
        DevReplay.install(activity)
        DevCapture.attach(activity) { channel?.sendBatch() }
        tapeReadings(activity)
    }

    private fun tapeReadings(activity: ComponentActivity) {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = ring.record(ReportEvent.Shown(System.nanoTime(), true))

            override fun onStop(owner: LifecycleOwner) = ring.record(ReportEvent.Shown(System.nanoTime(), false))
        })
        val cards = (activity.application as FresenceApplication).runs.flatMapLatest { it.core.model }.map { it.cards }.distinctUntilChanged()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                withContext(tapeDispatcher) {
                    cards.collect { tape.changes(it, System.nanoTime(), System.currentTimeMillis()).forEach(ring::record) }
                }
            }
        }
    }

    @Composable
    fun recordScreen(): (() -> Unit)? {
        val phase by DevReplay.phase.collectAsState()
        return DevReplay::ask.takeIf { phase == ReplayPhase.IDLE }
    }

    @Composable
    fun capturesWait(): Boolean {
        val batch by DevCapture.batch.state.collectAsState()
        return batch.pending.isNotEmpty()
    }

    fun listenForReportRequests(context: Context, enableShake: () -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                enableShake()
                requests.tryEmit(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_REPORT), ContextCompat.RECEIVER_EXPORTED)
    }

    fun expectRestored(state: Map<String, String>) {
        expected = state
    }

    fun frame(startNanos: Long, durationMs: Double, markers: Map<String, String>) = ring.record(ReportEvent.Frame(startNanos, durationMs, markers))

    private fun keyframe(at: Long) {
        val fields = parts + listOfNotNull(route?.let { ReportState.ROUTE to it }, demo()?.let { ReportState.DEMO to it })
        ring.record(ReportEvent.Keyframe(at, fields))
    }

    fun mark(key: String, value: String?) {
        if (key == FRAME_STATE) {
            val next = ReportState.parse(value)
            if (next != parts) {
                parts = next
                keyframe(System.nanoTime())
                if (expected?.all { (key, value) -> next[key] == value } == true) {
                    expected = null
                    Log.i(RESTORE_TAG, RESTORE_DRAWN)
                }
            }
            return
        }
        if (value == null) return
        when (key) {
            FRAME_SCREEN -> if (value != route) {
                route = value
                Log.i(ROUTE_TAG, value)
                val at = System.nanoTime()
                ring.record(ReportEvent.Route(at, value))
                keyframe(at)
            }
            FRAME_ACTION -> if (value != action) {
                action = value
                ring.record(ReportEvent.Action(System.nanoTime(), value))
            }
        }
    }

    fun channel(app: FresenceApplication, logs: suspend () -> String, screenshotJpeg: (ImageBitmap) -> ByteArray): FeedbackChannel =
        DevFeedbackChannel(app, logs, screenshotJpeg, ring, { route }, { demo() != null }).also { channel = it }
}

private class RecordingCallback(private val inner: Window.Callback, private val ring: EventRing) : Window.Callback by inner {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        record(event)
        return inner.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        ring.record(ReportEvent.Focus(System.nanoTime(), hasFocus))
        inner.onWindowFocusChanged(hasFocus)
    }

    private fun record(event: MotionEvent) {
        val at = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.eventTimeNanos else event.eventTime * NANOS_PER_MS
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> touch(at, TouchPhase.DOWN, event, event.actionIndex)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> touch(at, TouchPhase.UP, event, event.actionIndex)
            MotionEvent.ACTION_MOVE -> repeat(event.pointerCount) { touch(at, TouchPhase.MOVE, event, it) }
            MotionEvent.ACTION_CANCEL -> repeat(event.pointerCount) { touch(at, TouchPhase.CANCEL, event, it) }
        }
    }

    private fun touch(at: Long, phase: TouchPhase, event: MotionEvent, index: Int) =
        ring.record(ReportEvent.Touch(at, phase, event.getPointerId(index), event.getX(index), event.getY(index)))
}

private class DevFeedbackChannel(
    private val app: FresenceApplication,
    private val logs: suspend () -> String,
    private val screenshotJpeg: (ImageBitmap) -> ByteArray,
    private val ring: EventRing,
    private val route: () -> String?,
    private val isDemo: () -> Boolean,
) : FeedbackChannel {
    private val outbox = ReportOutbox(
        File(app.noBackupFilesDir, OUTBOX_DIR),
        reportRoutes { app.log.warn("dev_report_unreachable", cause = it) },
    )
    private var retry: Pair<FeedbackReport, ReportBundle>? = null

    override suspend fun send(report: FeedbackReport): String = withContext(Dispatchers.IO) {
        val bundle = retry?.takeIf { it.first === report }?.second ?: bundleOf(report).also { retry = report to it }
        when (val delivery = outbox.submit(bundle)) {
            Delivery.Delivered -> bundle.id.also { retry = null }
            Delivery.Waiting -> throw ClientError.Offline
            is Delivery.Rejected -> {
                app.log.warn("dev_report_rejected", "status" to delivery.status)
                retry = null
                throw ClientError.Failed(REJECTED_REASON)
            }
        }
    }

    override suspend fun capture(request: FeedbackRequest): Boolean {
        val batch = DevCapture.batch
        if (batch.state.value.let { it.full || it.sending }) return refuse()
        val replay = DevReplay.snapshot()
        val staged = withContext(DevCaptureDispatchers.io) { stage(request, replay) }
        if (batch.add(staged) !is Added.Accepted) {
            staged.discard()
            return refuse()
        }
        return true
    }

    suspend fun sendBatch() {
        val sent = withContext(DevCaptureDispatchers.io) { DevCapture.batch.send(::post) }
        if (sent is Sent.Rejected) {
            app.log.warn("dev_capture_rejected", "count" to sent.count)
            Toast.makeText(app, "Report rejected by the PC", Toast.LENGTH_LONG).show()
        }
    }

    private fun refuse(): Boolean {
        app.haptics.play(Haptic.SEND_FAILED)
        return true
    }

    private suspend fun stage(request: FeedbackRequest, replay: ReplaySnapshot?): Staged {
        val shot = request.screenshot
        val screen = shot?.takeIf { request.tiles.isNotEmpty() }?.let { InspectedScreen(it.width, it.height, request.tiles) }
        val bundle = bundleOf(CAPTURE_KIND, "", shot, screen)
        val file = replay?.mux(app.cacheDir)
        return Staged(bundle.id, bundle.wallMs, bundle.parts, replay?.info, file, Thumbnail(shot?.thumbnail(), replay?.duration?.takeIf { file != null }))
    }

    private suspend fun post(batch: String, capture: Capture<Staged>, total: Int): Delivery {
        val staged = capture.payload
        val parts = staged.parts.toMutableMap()
        val base = parts.getValue(ReportPart.REPORT).decodeToString()
        parts[ReportPart.REPORT] = captureReportJson(base, staged.video, batch, capture.number, total).toByteArray()
        staged.videoFile?.let { parts[ReportPart.VIDEO] = it.readBytes() }
        val delivery = outbox.submit(ReportBundle(staged.id, staged.wallMs, parts))
        if (delivery != Delivery.Waiting) staged.discard()
        return delivery
    }

    private suspend fun bundleOf(report: FeedbackReport): ReportBundle =
        bundleOf(report.kind.name.lowercase(), report.message, report.screenshot, report.screen)

    private suspend fun bundleOf(kind: String, text: String, screenshot: ImageBitmap?, screen: InspectedScreen?): ReportBundle {
        val createdAt = OffsetDateTime.now()
        val wallMs = System.currentTimeMillis()
        val monoNs = System.nanoTime()
        val id = reportId(createdAt)
        val log = logs()
        val events = (ring.snapshot(monoNs) + logEvents(log, wallMs, monoNs)).sortedBy { it.tNs }
        val info = ReportInfo(
            id = id,
            createdAt = createdAt,
            kind = kind,
            text = text,
            buildId = BuildConfig.BUILD_ID,
            appVersion = BuildConfig.VERSION_NAME,
            device = device(),
            route = route(),
            data = if (isDemo()) DataKind.DEMO else DataKind.REAL,
            devServer = devServer(),
            wallMs = wallMs,
            monoNs = monoNs,
        )
        val parts = buildMap {
            put(ReportPart.REPORT, reportJson(info).toByteArray())
            put(ReportPart.EVENTS, eventsJsonl(events).toByteArray())
            put(ReportPart.LOG, lastLines(log, LOG_TAIL_LINES).toByteArray())
            screenshot?.let { put(ReportPart.SCREENSHOT, screenshotJpeg(it)) }
            screen?.let { put(ReportPart.SCREEN, it.json().toByteArray()) }
        }
        return ReportBundle(id, wallMs, parts)
    }

    private fun device(): DeviceInfo {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = when (Settings.Secure.getInt(app.contentResolver, NAVIGATION_MODE, NAVIGATION_THREE_BUTTON)) {
            NAVIGATION_THREE_BUTTON -> NavMode.THREE_BUTTON
            NAVIGATION_TWO_BUTTON -> NavMode.TWO_BUTTON
            else -> NavMode.GESTURE
        }
        val metrics = app.resources.displayMetrics
        return DeviceInfo(Build.MODEL, Build.VERSION.SDK_INT, display.refreshRate.roundToInt(), mode, metrics.widthPixels, metrics.heightPixels)
    }

    private fun devServer(): DevServer = when (app.running?.core?.model?.value?.session) {
        SessionState.Online -> DevServer.UP
        is SessionState.Offline -> DevServer.DOWN
        else -> DevServer.UNKNOWN
    }
}

// The tailnet name needs no adb; the relay behind adb reverse serves an emulator and a phone outside the tailnet.
private fun reportRoutes(onUnreachable: (IOException) -> Unit): ReportPost {
    fun post(http: OkHttpClient, url: String) = HttpReportPost(http, url, BuildConfig.DEV_REPORT_TOKEN, onUnreachable)
    val host = BuildConfig.DEV_REPORT_HOST
    val tailnet = if (host.isEmpty()) null else post(direct().build(), "http://$host:$REPORT_PORT/_report")
    return FirstReachable(listOfNotNull(tailnet, post(client(), REPORT_URL)))
}

private fun direct() = OkHttpClient.Builder().connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)

private fun client(): OkHttpClient = direct().apply {
    val relay = BuildConfig.DEV_PROXY
    if (relay.isNotEmpty()) {
        proxy(Proxy.NO_PROXY)
        socketFactory(ConnectTunnel(InetSocketAddress(relay.substringBefore(':'), relay.substringAfter(':').toInt())))
    }
}.build()
