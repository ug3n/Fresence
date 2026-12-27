package app.fresence.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeViewport
import app.fresence.card.cat.CatPace
import app.fresence.card.cat.LocalRoomCat
import app.fresence.card.cat.RoomCat
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.tile.AnimatedDecoder
import app.fresence.card.tile.CoalescedLoads
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.protocol.ProtocolJson
import app.fresence.ui.app.AppState
import app.fresence.ui.app.Shell
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.warmTileStrings
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.bundledFontsLoaded
import app.fresence.uikit.theme.preloadedSymbols
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.configureWebResources
import org.w3c.dom.HTMLElement
import org.w3c.fetch.Response
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import fresence.local.v1.RoomCat as CatConfig

private const val APP_ID = "app"
private const val LOADING_ID = "loading"
private const val GONE_CLASS = "gone"
private const val FILMING_QUERY = "?film"
private val LoadingTimeout = 5.seconds
private val TickEvery = 1.seconds
private const val ComputerWidth = 720
private const val TabletSide = 600

internal val filming: Boolean get() = window.location.search == FILMING_QUERY

private fun asset(path: String): String = "${window.location.origin}${window.location.pathname.substringBeforeLast('/')}/$path"

internal suspend fun fetchText(path: String): String = window.fetch(asset(path)).await<Response>().text().await<JsString>().toString()

internal object ImageLoads : EventListener() {
    private val active = mutableStateSetOf<ImageRequest>()
    val idle: Boolean get() = active.isEmpty()

    override fun onStart(request: ImageRequest) {
        active += request
    }
    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
        active -= request
    }
    override fun onError(request: ImageRequest, result: ErrorResult) {
        active -= request
    }
    override fun onCancel(request: ImageRequest) {
        active -= request
    }
}

private fun computerScreen(): Boolean = window.innerWidth >= ComputerWidth && minOf(window.screen.width, window.screen.height) >= TabletSide

internal suspend fun frame(): Long = withFrameNanos { it }

internal suspend fun hideLoading(rehearse: suspend () -> Unit = {}, settled: () -> Boolean) {
    frame()
    withTimeoutOrNull(LoadingTimeout) { snapshotFlow(settled).first { it } }
    rehearse()
    frame()
    document.getElementById(LOADING_ID)?.classList?.add(GONE_CLASS)
}

@Composable
private fun DemoApp(agent: SampleAgent) {
    val platform = remember { WebPlatform() }
    val fontsLoaded by rememberUpdatedState(bundledFontsLoaded())
    val scope = rememberCoroutineScope()
    val state = remember(agent) { AppState(agent, DEMO_VERSION, scope) { window.location.reload() } }
    val rehearsal = rememberRehearsal()
    val cat = remember { RoomCat(CatPace.Often) }
    var rehearsed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        hideLoading(rehearse = { rehearsal?.openAndCloseEditor() }) { fontsLoaded && ImageLoads.idle }
        rehearsed = true
    }
    LaunchedEffect(agent) {
        while (true) {
            delay(TickEvery)
            agent.advance(TickEvery)
            agent.renewReports()
        }
    }
    if (rehearsed) BrowserBack()
    if (!filming) LeaveWarning()
    CompositionLocalProvider(LocalSymbolFamily provides preloadedSymbols(), LocalAnimationLimit provides null, LocalRoomCat provides cat) {
        Box(Modifier.fillMaxSize()) {
            Shell(state, platform, scope, computer = computerScreen(), editCards = rehearsal?.editCards ?: emptyFlow(), warmUp = ::warmTileStrings)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalResourceApi::class)
@Suppress("ktlint:standard:max-line-length")
suspend fun main() {
    configureWebResources { resourcePathMapping { path -> asset(path) } }
    val art = LocalArt(ProtocolJson.decodeFromString<Map<String, String>>(fetchText("art.json")), ::asset)
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context).components {
            add(CoalescedLoads())
            add(art)
            add(BlobFetcher.Factory())
            add(AnimatedDecoder.Factory())
        }.eventListener(ImageLoads).build()
    }
    val app = document.getElementById(APP_ID) as HTMLElement
    if (isPackHash(window.location.hash)) {
        val shared = packCodeInHash(window.location.hash)?.let { openSharedPack(it) }
        ComposeViewport(app) {
            ReloadOnLostGraphics(app)
            PackPreviewApp(shared)
        }
        return
    }
    val clock = DemoClock(Clock.System.now())
    val home = regularModel(clock.now()).let { if (filming) it else it.copy(config = it.config.copy(room_cat = CatConfig())) }
    val agent = SampleAgent(clock, home, ::readBlob, servesAgent = false, agentConnected = true).apply { placeCoffee() }
    ComposeViewport(app) {
        ReloadOnLostGraphics(app)
        DemoApp(agent)
    }
}
