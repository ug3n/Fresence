package app.fresence.desktop.start

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import app.fresence.client.runtime.Logger
import app.fresence.desktop.DesktopClient
import app.fresence.desktop.displayScale
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.tiles.TileJournal
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorState
import app.fresence.ui.platform.Platform
import app.fresence.ui.settings.SettingsPage
import app.fresence.ui.settings.SettingsState
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.rememberTicker
import app.fresence.uikit.theme.FresenceTheme
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.lang.reflect.Proxy
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val WarmupDelay = 10.seconds
private val FrameStep = 16.milliseconds
internal const val WARMUP_FRAMES = 60
private val ReadMethods = setOf("flightCallsign", "knownAirport")
private val CardReadMethods = setOf("cardDrawings")
private val JournalReadMethods = setOf("records", "spec")

// The first open of a page pays for loading its classes and running its code uncompiled: 280 ms in one frame for the
// card editor. Composing the pages off screen once, a while after launch, moves that cost out of the click. The scene
// takes the size of the screen, so lazy lists reach as far as in a maximized window. It waits for the window to be
// hidden, since it holds the AWT thread for about a second.
internal suspend fun warmPages(clients: StateFlow<DesktopClient?>, windowShown: StateFlow<Boolean>, platform: Platform, log: Logger) {
    val client = hiddenAfterUse(windowShown) {
        clients.filterNotNull().first().also { client -> client.core.model.first { it.me != null } }
    }
    val started = TimeSource.Monotonic.markNow()
    val failed = { e: Throwable -> log.error("desktop_page_warmup_failed", cause = e) }
    warmThenCollect(failed) {
        val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode
        composePages(readOnly(client.core), platform, client.state.version, Dimension(screen.width, screen.height), displayScale, failed)
        log.info("desktop_pages_warmed", "duration_ms" to started.elapsedNow().inWholeMilliseconds)
    }
}

// The warm pages cost a tray that never showed its window about 40 MB, for a click that may not come.
internal suspend fun <T> hiddenAfterUse(windowShown: StateFlow<Boolean>, ready: suspend () -> T): T {
    windowShown.first { it }
    val value = ready()
    delay(WarmupDelay)
    windowShown.first { !it }
    return value
}

// The closed pages leave tens of megabytes of pixels and glyphs that go only with their wrappers, and an idle window
// allocates too little to bring a full collection.
internal suspend fun warmThenCollect(failed: (Throwable) -> Unit, collect: () -> Unit = System::gc, warm: suspend () -> Unit) {
    guarded(failed, warm)
    collect()
}

// Only the caller's own cancellation leaves: the read-only agent refuses writes with one, and it must not pass for it.
internal suspend fun guarded(failed: (Throwable) -> Unit, warm: suspend () -> Unit) {
    try {
        warm()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        failed(e)
    }
}

// A state read by this scene's compositions wakes the recomposer of every scene in the process, and each frame the hidden
// window then draws holds the AWT thread for up to a second: the pages leave it no turn between their own frames.
internal suspend fun composePages(agent: Agent, platform: Platform, version: String, pixels: Dimension, scale: Float, onError: (Throwable) -> Unit) =
    composeOffScreen(pixels, scale, WARMUP_FRAMES, onError) { scope -> PageWarmup(agent, platform, version, scope) }

// Compose UI keeps process-wide caches that are not thread-safe (the node kinds of NodeKind.kt): a scene composed on
// another thread while the window composed its own broke the window's first composition, and the window never mapped.
internal suspend fun composeOffScreen(
    pixels: Dimension,
    scale: Float,
    frames: Int,
    onError: (Throwable) -> Unit,
    betweenFrames: suspend () -> Unit = {},
    content: @Composable (CoroutineScope) -> Unit,
) = withContext(Dispatchers.Main) {
    val pages = CoroutineScope(Dispatchers.Main + SupervisorJob() + CoroutineExceptionHandler { _, e -> onError(e) })
    try {
        val scene = ImageComposeScene(pixels.width, pixels.height, Density(scale), coroutineContext = Dispatchers.Main) { content(pages) }
        try {
            repeat(frames) { frame ->
                Snapshot.sendApplyNotifications()
                scene.render((FrameStep * frame).inWholeNanoseconds).close()
                betweenFrames()
            }
        } finally {
            scene.close()
        }
    } finally {
        pages.cancel()
    }
}

// The card editor and settings as Shell shows them, for an off-screen scene that loads and compiles their code before the
// first real open. The agent must refuse writes: every button here does nothing, but the pages' own effects still run.
@Composable
internal fun PageWarmup(agent: Agent, platform: Platform, version: String, scope: CoroutineScope, modifier: Modifier = Modifier) {
    FresenceTheme(platform.dynamicColors) {
        CompositionLocalProvider(LocalRunner provides rememberRunner(scope), LocalNow provides rememberTicker(running = false)) {
            val editor = remember { EditorState(agent, platform.builtinSources, null) }
            DisposableEffect(editor) { onDispose(editor::close) }
            val settings = remember { SettingsState(agent, version) }
            DisposableEffect(settings) { onDispose(settings::close) }
            Box(modifier) {
                CardEditor(editor, platform, onBack = {})
                SettingsPage(settings, platform, onBack = {}, onRooms = {}, onDevices = {})
            }
        }
    }
}

// Writes end as a cancellation, which the pages treat as a dropped action.
internal fun readOnly(agent: Agent, model: () -> StateFlow<AppModel> = { agent.model }): Agent {
    val tiles by lazy { refusingWrites(agent.customTiles, CustomTiles::class.java, reads = emptySet(), absent = "getTileAgentHost") }
    val cards by lazy { refusingWrites(agent.customCards, CustomCards::class.java, CardReadMethods, absent = "") }
    val journal by lazy { refusingWrites(agent.tileJournal, TileJournal::class.java, JournalReadMethods, absent = "") }
    return refusingWrites(agent, Agent::class.java, ReadMethods, absent = "getUpdater") { name ->
        when (name) {
            "getModel" -> model()
            "getCustomTiles" -> tiles
            "getCustomCards" -> cards
            "getTileJournal" -> journal
            else -> null
        }
    }
}

private fun <T : Any> refusingWrites(target: T, type: Class<T>, reads: Set<String>, absent: String, nested: (String) -> Any? = { null }): T = type.cast(
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
        when {
            method.name == "equals" -> proxy === args[0]
            method.name == "hashCode" -> System.identityHashCode(proxy)
            method.name == "toString" -> "read-only ${type.simpleName}"
            else -> nested(method.name) ?: when {
                (method.parameterCount == 0 && method.returnType == StateFlow::class.java) || method.name in reads ->
                    method.invoke(target, *args.orEmpty())
                method.returnType == Void.TYPE || method.name == absent -> null
                else -> throw CancellationException("page warm-up is read-only")
            }
        }
    },
)
