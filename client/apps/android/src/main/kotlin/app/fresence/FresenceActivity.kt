package app.fresence

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.awaitPicturesSettled
import app.fresence.client.runtime.catchNonCancel
import app.fresence.devreport.ReportState
import app.fresence.model.AccountId
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.scene.knob
import app.fresence.platform.perf.SlowFrames
import app.fresence.platform.photo.takenPhoto
import app.fresence.service.PresenceService
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoSwitch
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.NewerDataScreen
import app.fresence.ui.app.Shell
import app.fresence.ui.app.incomingLinkOf
import app.fresence.ui.media.PostRequest
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.model.TileAskRequest
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.outbox_reason_unreadable
import app.fresence.ui.splash.SplashFlightHost
import app.fresence.ui.splash.SplashLanding
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.warmFonts
import coil3.ImageLoader
import coil3.SingletonImageLoader
import fresence.content.v1.Tap
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.io.IOException

internal const val ACTION_RECORD_CLIP = "app.fresence.action.RECORD_CLIP"
private const val ACTION_WATCH_CLIP = "app.fresence.action.WATCH_CLIP"
private const val ACTION_OPEN_ROOM = "app.fresence.action.OPEN_ROOM"
private const val EXTRA_ROOM = "room"
private const val EXTRA_OWNER = "owner"
private const val EXTRA_MEDIA = "media"
private const val ACTION_ASK_TILE = "app.fresence.action.ASK_TILE"
private const val EXTRA_TILE = "tile"
private const val EXTRA_TAP = "tap"

internal fun tileAskExtras(tile: String, tap: Tap): Map<String, String> =
    mapOf(EXTRA_TILE to tile, EXTRA_TAP to Tap.ADAPTER.encode(tap).toByteString().base64Url())

internal fun tileAskOf(action: String?, flags: Int, extra: (String) -> String?): TileAskRequest? {
    // Reopening from recents repeats the intent the task was started with.
    if (action != ACTION_ASK_TILE || flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val tile = extra(EXTRA_TILE) ?: return null
    val bytes = extra(EXTRA_TAP)?.decodeBase64() ?: return null
    val tap = try {
        Tap.ADAPTER.decode(bytes)
    } catch (_: IOException) {
        return null
    }
    return TileAskRequest(tile, tap.act, tap.knob)
}

internal fun askTileIntent(context: Context, tile: String, tap: Tap): Intent = Intent(context, FresenceActivity::class.java)
    .setAction(ACTION_ASK_TILE)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    .apply { tileAskExtras(tile, tap).forEach { (name, value) -> putExtra(name, value) } }

internal fun MediaTarget.watchExtras(): Map<String, String> =
    mapOf(EXTRA_ROOM to room.bytes.base64Url(), EXTRA_OWNER to owner.bytes.base64Url(), EXTRA_MEDIA to media.bytes.base64Url())

internal fun watchTargetOf(action: String?, extra: (String) -> String?): MediaTarget? {
    if (action != ACTION_WATCH_CLIP) return null
    val room = extra(EXTRA_ROOM)?.decodeBase64() ?: return null
    val owner = extra(EXTRA_OWNER)?.decodeBase64() ?: return null
    val media = extra(EXTRA_MEDIA)?.decodeBase64() ?: return null
    return MediaTarget(RoomId(room), AccountId(owner), MediaId(media))
}

internal fun roomExtras(room: RoomId): Map<String, String> = mapOf(EXTRA_ROOM to room.bytes.base64Url())

internal fun roomOf(action: String?, extra: (String) -> String?): RoomId? =
    if (action == ACTION_OPEN_ROOM) extra(EXTRA_ROOM)?.decodeBase64()?.let(::RoomId) else null

internal fun openRoomIntent(context: Context, room: RoomId): Intent = Intent(context, FresenceActivity::class.java)
    .setAction(ACTION_OPEN_ROOM)
    .apply { roomExtras(room).forEach { (name, value) -> putExtra(name, value) } }

internal fun watchMediaIntent(context: Context, target: MediaTarget): Intent = Intent(context, FresenceActivity::class.java)
    .setAction(ACTION_WATCH_CLIP)
    .apply { target.watchExtras().forEach { (name, value) -> putExtra(name, value) } }

internal fun linkOf(action: String?, data: String?): IncomingLink? = if (action == Intent.ACTION_VIEW) data?.let(::incomingLinkOf) else null

internal fun sharedTextOf(action: String?, type: String?, text: String?): IncomingLink? {
    if (action != Intent.ACTION_SEND || type != "text/plain" || text.isNullOrBlank()) return null
    return incomingLinkOf(text)
}

internal fun captureRequestOf(action: String?): PostRequest? = when (action) {
    ACTION_TAKE_PHOTO -> PostRequest.TakePhoto
    ACTION_RECORD_CLIP -> PostRequest.RecordClip
    else -> null
}

private class LaunchFrame(private val images: ImageLoader) {
    var ready = false
        private set

    suspend fun awaitPictures() {
        images.awaitPicturesSettled(Motion.launchPicturesWait)
        ready = true
    }
}

class FresenceActivity : ComponentActivity() {
    private val watches = Channel<MediaTarget>(Channel.CONFLATED)
    private val rooms = Channel<RoomId>(Channel.CONFLATED)
    private val links = Channel<IncomingLink>(Channel.CONFLATED)
    private val tileAsks = Channel<TileAskRequest>(Channel.CONFLATED)
    private val posts = Channel<PostRequest>(Channel.UNLIMITED)
    private var demo by mutableStateOf<AppState?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        lifecycleScope.launch { warmFonts(applicationContext) }
        super.onCreate(savedInstanceState)
        DevReport.install(this) { runningDemo.takeIf { demo != null } }
        val platform = AndroidPlatform(app, this, SlowFrames(this, app.log)).demoFaulted(intent)
        if (savedInstanceState == null) watch(intent)
        val incoming = links.receiveAsFlow()
        val mediaWatches = watches.receiveAsFlow()
        val roomOpens = rooms.receiveAsFlow()
        val postRequests = posts.receiveAsFlow()
        val askRequests = tileAsks.receiveAsFlow()
        val demoPicker = demoEntry(lifecycleScope) { demo = it }
        // The first core is built on the io dispatcher; waiting for it inside the first composition hands that
        // composition AppState states created after its snapshot was taken, and reading them throws.
        val first = app.running ?: return setContent { NewerDataScreen(BuildConfig.VERSION_NAME, platform.dynamicColors, lifecycleScope) }
        val landing = if (savedInstanceState != null || demo != null) {
            null
        } else {
            firstLaunchLanding(first.state.agent.model.value.config.launch_shown, platform.appIcons?.current?.value)
        }
        val launch = if (savedInstanceState == null) holdLaunchFrame(landing) else null
        setContent {
            launch?.let { LaunchedEffect(it) { it.awaitPictures() } }
            val running by app.runs.collectAsState(first)
            DemoSwitch(platform.dynamicColors, demoPicker) { onDemo ->
                SplashFlightHost(landing, platform.dynamicColors) {
                    CompositionLocalProvider(LocalTileMotion provides !rememberPowerSave()) {
                        DebugTools(platform.dynamicColors, onDemo) {
                            val shown = demo ?: running.state
                            LaunchedEffect(shown) { askRequests.collect(shown::ask) }
                            Shell(
                                shown,
                                platform,
                                app.actions,
                                computer = false,
                                mediaWatches = mediaWatches,
                                roomOpens = roomOpens,
                                links = incoming,
                                postRequests = postRequests,
                                onDemo = onDemo,
                            )
                        }
                    }
                }
            }
        }
        logBackGestures(this)
        window.decorView.post { window.setBackgroundDrawable(null) }
    }

    // The splash stays until the first frame has its pictures, then fades straight into it instead of the system's
    // icon fade over an empty window and a later reveal. The first launch hands the splash over to its landing instead.
    private fun holdLaunchFrame(landing: SplashLanding?): LaunchFrame {
        val launch = LaunchFrame(SingletonImageLoader.get(this))
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (launch.ready) content.viewTreeObserver.removeOnPreDrawListener(this)
                return launch.ready
            }
        })
        splashScreen.setOnExitAnimationListener { splash ->
            val fade = {
                // The animated icon draws on its own surface, which the splash view's alpha does not reach.
                splash.iconView?.animate()?.alpha(0f)?.setDuration(Motion.LaunchRevealMs.toLong())?.start()
                splash.animate().alpha(0f).setDuration(Motion.LaunchRevealMs.toLong()).withEndAction(splash::remove).start()
            }
            if (landing == null) fade() else splash.landOn(landing, fade)
        }
        return launch
    }

    override fun onStart() {
        super.onStart()
        app.setAppVisible(true)
        if (app.running != null) ContextCompat.startForegroundService(this, Intent(this, PresenceService::class.java))
    }

    override fun onResume() {
        super.onResume()
        app.refreshPushTarget()
    }

    override fun onStop() {
        app.setAppVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        watch(intent)
    }

    private fun restore(state: Map<String, String>) {
        if (ReportState.STUDIO in state) return DevReport.expectRestored(state)
        val room = state[ReportState.ROOM]?.decodeHex()?.let(::RoomId) ?: return
        val viewer = ReportState.viewerOf(state)
        DevReport.expectRestored(state)
        lifecycleScope.launch {
            snapshotFlow { demo }.first { it != null }
            if (viewer == null) {
                rooms.send(room)
            } else {
                watches.send(MediaTarget(room, AccountId(viewer.first.decodeHex()), MediaId(viewer.second.decodeHex())))
            }
        }
    }

    private fun watch(intent: Intent?) {
        if (demoFromIntent(lifecycleScope, intent) { demo = it }) {
            restore(demoRestore(intent))
            return
        }
        watchTargetOf(intent?.action) { intent?.getStringExtra(it) }?.let(watches::trySend)
        roomOf(intent?.action) { intent?.getStringExtra(it) }?.let(rooms::trySend)
        linkOf(intent?.action, intent?.dataString)?.let(links::trySend)
        sharedTextOf(intent?.action, intent?.type, intent?.getStringExtra(Intent.EXTRA_TEXT))?.let(links::trySend)
        intent?.let { tileAskOf(it.action, it.flags, it::getStringExtra) }?.let(tileAsks::trySend)
        captureRequestOf(intent?.action)?.let(posts::trySend)
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
            lifecycleScope.launch {
                val media = catchNonCancel({ e ->
                    app.log.warn("media_share_failed", cause = e)
                    TakenMedia.Rejected(Res.string.outbox_reason_unreadable)
                }) { takenPhoto(this@FresenceActivity, uri, app.log) }
                posts.send(PostRequest.Share(media))
            }
        }
    }
}
