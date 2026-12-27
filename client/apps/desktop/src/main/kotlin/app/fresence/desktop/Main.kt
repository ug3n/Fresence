package app.fresence.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.AnimatedDecoder
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.CoalescedLoads
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.awaitPicturesSettled
import app.fresence.card.tile.providesWithMedia
import app.fresence.client.rpc.TracedLogger
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.store.LOCAL_APPS_FILE
import app.fresence.client.store.readLocalApps
import app.fresence.desktop.api.ApiConsentWindow
import app.fresence.desktop.api.serveDemoApi
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.ffmpeg.sweepPhotoScratch
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.restart.AppRestarts
import app.fresence.desktop.start.AOT_TRAINING
import app.fresence.desktop.start.StartReveal
import app.fresence.desktop.start.collectOnceAfterTrayStart
import app.fresence.desktop.start.prepareFirstWindow
import app.fresence.desktop.start.trainPages
import app.fresence.desktop.start.warmPages
import app.fresence.media.LocalWindowVisible
import app.fresence.model.installAppCatalog
import app.fresence.ui.app.AppState
import app.fresence.ui.app.DemoSwitch
import app.fresence.ui.app.IncomingLink
import app.fresence.ui.app.Shell
import app.fresence.ui.app.incomingLinkOf
import app.fresence.ui.feedback.BuildValues
import app.fresence.ui.feedback.ImageFailureListener
import app.fresence.ui.feedback.LogFile
import app.fresence.ui.feedback.LogReports
import app.fresence.ui.feedback.ReportConsent
import app.fresence.ui.feedback.reportCrashesOnly
import app.fresence.ui.input.backOnSideButton
import app.fresence.ui.platform.AppIcon
import app.fresence.ui.platform.Platform
import app.fresence.uikit.LocalZone
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fallbackColorScheme
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import io.sentry.SendCachedEnvelopeFireAndForgetIntegration
import io.sentry.SendFireAndForgetEnvelopeSender
import io.sentry.Sentry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.Path.Companion.toOkioPath
import org.jetbrains.skiko.SystemTheme
import org.jetbrains.skiko.currentSystemTheme
import java.awt.Desktop
import java.awt.Frame
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.UIManager
import javax.swing.plaf.ColorUIResource
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.SystemTheme as ComposeSystemTheme

private val TRAY_WAIT = 15.seconds
private const val UPDATES_DIR = "updates"
private const val IMAGES_DIR = "images"
private const val LOG_DIR = "logs"
private const val WINDOW_FILE = "window.json"
private const val ORIGIN_PROPERTY = "fresence.origin"
private const val PROP_DEMO_API = "fresence.demo-api"
private const val CURSOR_SHAKE_OFF_FILE = "cursor-shake-off"
private const val CRASH_REPORTS_FILE = "crash-reports"
private val WINDOW_SAVE_DELAY = 1.seconds

private fun installProcessWide(log: TracedLogger, instance: SingleInstance) {
    ProcessLog.attach(log)
    instance.logSocketFailure(log)
    installAppCatalog(readLocalApps(configPath().resolveSibling(LOCAL_APPS_FILE).toFile(), log))
}

fun main(args: Array<String>) {
    val launch = Launch.afterReplaced(args)
    val requests = LaunchRequests(launch)
    val instance = requests.claim(instanceLockPath(APP_DIR), instanceSocketPath(APP_DIR)) ?: return
    captureOutput(osCapabilities.outputFile?.invoke())
    val reports = LogReports { Clock.System.now() }
    val logFile = LogFile(stateDir(APP_DIR).resolve(LOG_DIR).toFile(), desktopLogSession()) { Clock.System.now() }
    val coreLog = TracedLogger(DesktopLogger(reports, logFile))
    installProcessWide(coreLog, instance)
    logUncaughtExceptions(coreLog)
    logLifecycle()
    val reportConsent = reportCrashes()
    sweepPhotoScratch().takeIf { it > 0 }?.let { coreLog.info("desktop_photo_scratch_swept", "files" to it) }
    prepareFirstWindow(osCapabilities.windowStartup, logFile, instance::close)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val actions = MainScope()
    scope.launch(Dispatchers.IO) { osCapabilities.launcherEntry.register(coreLog) }
    val updates = DesktopUpdates.of(coreLog, userCacheDir().resolve(APP_DIR).resolve(UPDATES_DIR), stateDir(APP_DIR))
    val autostart = systemAutostart()
    val windowBounds = WindowBoundsFile(stateDir(APP_DIR).resolve(WINDOW_FILE))
    val savedBounds = windowBounds.read()
    val app = AppWindowState(launch.opensWindow, windowStateOf(savedBounds, scale = displayScale), savedBounds?.zoom?.asZoom() ?: DEFAULT_ZOOM)
    val presence = WindowPresence.of(app, scope)
    val core = DesktopCore(
        coreLog, scope, actions, CoreDispatchers.Default,
        origin = System.getProperty(ORIGIN_PROPERTY) ?: DEFAULT_ORIGIN,
        updates = updates,
        awaySignal = systemAway(coreLog), networkSignal = systemNetwork(), windowShown = presence.seen,
    )
    core.start()
    scope.launch { watchMemory(reports) { core.client.value?.core?.model?.value?.me?.device?.bytes?.hex() } }
    val probing = combine(presence.seen, core.away) { shown, away -> shown && !away }
    val slowFrames = SlowFrames(coreLog)

    @Suppress("ktlint:standard:max-line-length")
    val platform =
        DesktopPlatform(
            core::installedApps, updates?.canUpdate == true, updates, autostart, logFile, coreLog,
            stateDir(
                APP_DIR,
            ).resolve(CURSOR_SHAKE_OFF_FILE),
            probing, slowFrames, core.restClient, reportConsent, core.coverLookup,
        )
    val models = core.client.filterNotNull().flatMapLatest { it.core.model }
    autostart?.let { scope.launch { it.start(models) } }
    scope.launch { platform.refreshAccent() }
    scope.launch { if (AOT_TRAINING) trainPages(core.client, platform, coreLog) else warmPages(core.client, presence.seen, platform, coreLog) }
    if (!launch.opensWindow) scope.launch { collectOnceAfterTrayStart({ app.everShown }) }
    installMediaDecoders(
        ImageFailureListener(Clock.System::now) { event, fields, cause -> coreLog.warn(event, *fields, cause = cause) },
        imageCache = userCacheDir().resolve(APP_DIR).resolve(IMAGES_DIR),
    )
    paintUnrenderedWindows()
    val appIcons = platform.appIcon(models.map { it.config.season_off })
    fun shutdown() {
        instance.close()
        core.close()
        scope.cancel()
        actions.cancel()
    }
    application {
        AppWindow(
            launch, requests, core, updates, platform, slowFrames, actions, reports,
            app, presence, savedBounds, windowBounds, appIcons, ::shutdown,
        )
        ApiConsentWindow(requests.consent, core, platform, appIcons, actions, app::open)
    }
}

@Composable
@Suppress("ktlint:compose:mutable-params-check")
private fun ApplicationScope.AppWindow(
    launch: Launch,
    requests: LaunchRequests,
    core: DesktopCore,
    updates: DesktopUpdates?,
    platform: DesktopPlatform,
    slowFrames: SlowFrames,
    actions: CoroutineScope,
    reports: LogReports,
    app: AppWindowState,
    presence: WindowPresence,
    savedBounds: WindowBounds?,
    windowBounds: WindowBoundsFile,
    appIcons: Flow<AppIcon>,
    shutdown: () -> Unit,
) {
    val appIcon by appIcons.collectAsState(AppIcon.RINGS)
    val image = remember(appIcon) { appIconImage(appIcon) }
    val icon = remember(image) { BitmapPainter(image.toComposeImageBitmap()) }
    val windowState = app.frame
    val links = remember { Channel<IncomingLink>(Channel.CONFLATED) }
    val linkFlow = remember { links.receiveAsFlow() }
    val editCards = remember { Channel<Unit>(Channel.CONFLATED) }
    val editCardFlow = remember { editCards.receiveAsFlow() }
    LaunchedEffect(windowState) {
        snapshotFlow { listOf(windowState.isMinimized, windowState.placement, windowState.position, windowState.size, app.zoom) }
            .scan(savedBounds) { bounds, _ -> bounds.next(windowState, app.zoom) }
            .drop(1)
            .distinctUntilChanged()
            .filterNotNull()
            .debounce(WINDOW_SAVE_DELAY)
            .collect { bounds -> withContext(Dispatchers.IO) { windowBounds.write(bounds) } }
    }
    val quit = {
        ProcessLog.info("desktop_quit_requested")
        shutdown()
        exitApplication()
    }
    LaunchedEffect(Unit) {
        for (launch in requests.launches) {
            if (launch.request == LaunchRequest.QUIT) return@LaunchedEffect quit()
            launch.offer?.let(::incomingLinkOf)?.let(links::trySend)
            if (launch.request == LaunchRequest.EDIT_CARD) editCards.trySend(Unit)
            actions.launch { core.client.filterNotNull().first().core.performIncognitoRequest(launch.request) }
            if (!launch.opensWindow) continue
            app.open()
        }
    }
    LaunchedEffect(Unit) {
        if (launch.opensWindow) return@LaunchedEffect
        ProcessLog.info("desktop_started_hidden")
        withTimeoutOrNull(TRAY_WAIT) { snapshotFlow { app.tray }.first { it == TrayPresence.SHOWN } }
        if (app.tray == TrayPresence.MISSING) {
            ProcessLog.warn("desktop_tray_missing")
            app.open()
        }
    }
    val closeWindow = { if (app.tray == TrayPresence.MISSING) quit() else app.hide() }
    val restarts = remember {
        AppRestarts(updates, app, core, requests.consent.asking, actions) {
            shutdown()
            exitApplication()
        }
    }
    val updateReady = updates?.ready?.collectAsState()?.value
    if (updates != null) {
        LaunchedEffect(updateReady, app.visible) {
            if (updateReady != null && !app.visible && updates.restartsUnattended(updateReady)) restarts.restart(true)
        }
        LaunchedEffect(Unit) { restarts.run() }
    }
    LaunchedEffect(app.visible, app.opened) { if (app.visible) core.windowOpened() }
    val zone by rememberSystemZone(active = app.onScreen)
    CompositionLocalProvider(LocalZone provides zone) {
        val client by core.client.collectAsState()
        val mediaIntake = remember { WindowMediaIntake(platform, reports, actions) }
        FresenceTray(
            client, core.notifier, platform, actions, reports,
            image,
            appIcon,
            onTray = { app.tray = it },
            onOpen = app::open,
            onQuit = quit,
            onRestart = { restarts.restart(!app.visible) }.takeIf { updateReady != null },
            onFlyout = { app.flyoutOpen = it },
        )
        if (app.everShown) {
            Window(
                onCloseRequest = closeWindow,
                visible = app.visible,
                state = windowState,
                title = MAIN_WINDOW_TITLE,
                icon = icon,
                onPreviewKeyEvent = { event ->
                    if (closesWindow(event)) {
                        closeWindow()
                        true
                    } else {
                        zoomAfter(event, app.zoom)?.also(app::zoomTo) != null
                    }
                },
                onKeyEvent = mediaIntake::paste,
            ) {
                val dark = FORCED_DARK || isSystemInDarkTheme()
                val back = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
                LaunchedEffect(Unit) {
                    back?.addInput(restarts.layers)
                    osCapabilities.windowDecoration?.useBackdrop(window)
                    osCapabilities.wheel.forward(window)
                    slowFrames.track(window)
                }
                LaunchedEffect(dark) { osCapabilities.windowDecoration?.useDarkTitleBar(window, dark) }
                client?.let { osCapabilities.windowBadge?.UnseenBadge(window, it.core, platform) }
                LaunchedEffect(app.opened) {
                    window.bringToFront()
                    osCapabilities.ownWindows?.focusOwnWindow(window.title)
                }
                val shown by presence.seen.collectAsState()
                LaunchedEffect(Unit) { presence.seen.collect { now -> if (!now) slowFrames.flushWindow() } }
                WhileSeen(shown) {
                    DarkWhenForced {
                        Box(Modifier.backOnSideButton()) {
                            StartReveal(core, platform, actions, window::isShowing, fallbackColorScheme(dark).surface, app.zoom * displayScale) {
                                WindowMediaDrop(window, mediaIntake, enabled = platform.mediaPicker.takesDrops) {
                                    client?.let { MainContent(it.state, platform, actions, shown, linkFlow, editCardFlow) }
                                }
                            }
                            FresenceTheme(platform.dynamicColors) { ZoomIndicator(app.zoom, app.zoomPresses, Modifier.align(Alignment.TopCenter)) }
                        }
                    }
                }
            }
        }
    }
}

internal val FORCED_DARK = System.getProperty("fresence.dark") == "true"

internal fun appIsDark(): Boolean = FORCED_DARK || currentSystemTheme == SystemTheme.DARK

private const val SURFACE_FRAMES = 3

// A new window shows its surface first: home composed before the window had presented a frame left it black for a second.
@Composable
internal fun LaunchReveal(showing: () -> Boolean, ready: Boolean, surface: Color, content: @Composable () -> Unit) {
    val isShowing by rememberUpdatedState(showing)
    val images = SingletonImageLoader.get(LocalPlatformContext.current)
    var mounted by remember { mutableStateOf(false) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        awaitUntil(Duration.INFINITE) { isShowing() }
        awaitDrawn(SURFACE_FRAMES)
        mounted = true
    }
    LaunchedEffect(mounted, ready) {
        if (!mounted || !ready) return@LaunchedEffect
        images.awaitPicturesSettled(Motion.launchPicturesWait)
        alpha.animateTo(1f, Motion.launchReveal)
    }
    Box(Modifier.fillMaxSize().background(surface)) {
        if (mounted) Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { content() }
    }
}

@OptIn(InternalComposeUiApi::class)
@Suppress("DEPRECATION")
@Composable
internal fun DarkWhenForced(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSystemTheme provides if (FORCED_DARK) ComposeSystemTheme.Dark else LocalSystemTheme.current, content)
}

internal fun appIconImage(icon: AppIcon): BufferedImage {
    val resource = if (icon == AppIcon.WREATH) "/fresence-wreath.png" else "/fresence.png"
    return ImageIO.read(object {}.javaClass.getResource(resource))
}

// A new native window shows the frame background until skiko draws the first frame, and JFrame copies it from
// "control" in its constructor, before Compose hands the window out.
private fun paintUnrenderedWindows() {
    val surface = fallbackColorScheme(currentSystemTheme == SystemTheme.DARK).surface
    UIManager.put("control", ColorUIResource(surface.toArgb()))
}

internal fun closesWindow(event: KeyEvent): Boolean = event.type == KeyEventType.KeyDown && closesWindow(event.key, event.isCtrlPressed || event.isMetaPressed)

internal fun closesWindow(key: Key, commandHeld: Boolean): Boolean = commandHeld && key == Key.W

internal fun installMediaDecoders(images: EventListener = EventListener.NONE, imageCache: Path? = null) {
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context).components {
            add(CoalescedLoads())
            add(AnimatedDecoder.Factory())
            add(AvifDecoder.Factory())
        }.eventListener(images)
            .apply { imageCache?.let { dir -> diskCache { DiskCache.Builder().directory(dir.toOkioPath()).build() } } }
            .build()
    }
}

@Composable
internal fun MainContent(
    state: AppState,
    platform: Platform,
    actions: CoroutineScope,
    shown: Boolean,
    links: Flow<IncomingLink> = emptyFlow(),
    editCards: Flow<Unit> = emptyFlow(),
    clock: Clock = Clock.System,
) {
    val cards = remember { CardAmbient(FfmpegClipDecoder) }
    var demo by remember { mutableStateOf(demoStart(actions, state.version)) }
    if (System.getProperty(PROP_DEMO_API) != null) {
        LaunchedEffect(demo) { demo?.let { serveDemoApi(it.agent.model, it.version, ProcessLog) } }
    }
    val shellPlatform = remember(platform) { platform.demoFaulted() }
    val demoPicker = remember(actions, state.version) { demoEntry(actions, state.version) { demo = it } }
    CompositionLocalProvider(
        LocalWindowVisible provides shown,
        LocalTileMotion provides shown,
        LocalUriHandler provides BrowserUriHandler,
        *LocalCardAmbient providesWithMedia cards,
    ) {
        DemoSwitch(platform.dynamicColors, demoPicker) { onDemo ->
            DebugTools(platform.dynamicColors, onDemo, inDemo = demo != null) {
                Shell(demo ?: state, shellPlatform, actions, computer = true, clock = clock, links = links, editCards = editCards, onDemo = onDemo)
            }
        }
    }
}

private fun logLifecycle() {
    val release = System.getProperty("fresence.release") ?: return
    ProcessLog.info("desktop_started", "version" to release, "pid" to ProcessHandle.current().pid())
    Runtime.getRuntime().addShutdownHook(thread(start = false) { ProcessLog.info("desktop_exited") })
}

private fun reportCrashes(): ReportConsent {
    val consent = storedReportConsent(stateDir(APP_DIR).resolve(CRASH_REPORTS_FILE))
    val release = System.getProperty("fresence.release") ?: return consent
    val dsn = BuildValues.load().sentryDsn ?: return consent
    val crashDir = System.getProperty("fresence.crashDir")
        ?.let { writableCrashDir(File(it), System::getenv, System.getProperty("user.home")) }
    Sentry.init { options ->
        options.reportCrashesOnly(dsn, release, HostOs.current.clientName, consent)
        options.isPrintUncaughtStackTrace = true
        if (crashDir != null) {
            options.cacheDirPath = File(crashDir, "sentry").path
            options.addIntegration(SendCachedEnvelopeFireAndForgetIntegration(SendFireAndForgetEnvelopeSender { options.cacheDirPath }))
        }
    }
    if (crashDir != null) {
        thread(isDaemon = true, name = "jvm-crash-reports") {
            reportJvmCrashes(crashDir)
            osCapabilities.systemCrashReports?.invoke(crashDir)
        }
    }
    return consent
}

// Windows keeps a background window behind the foreground one on toFront(); a moment on top lifts it.
// Only on a shown window: on a hidden one setAlwaysOnTop activates it, AWT drops that focus and no key arrives.
internal suspend fun ComposeWindow.bringToFront() {
    awaitUntil(Duration.INFINITE) { isShowing }
    if (extendedState == Frame.ICONIFIED) extendedState = Frame.NORMAL
    isAlwaysOnTop = true
    toFront()
    mostRecentFocusOwner?.requestFocus()
    isAlwaysOnTop = false
}

internal object BrowserUriHandler : UriHandler {
    override fun openUri(uri: String) {
        // AWT supports BROWSE only on Windows, macOS and GNOME, so other Linux desktops go through xdg-open.
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(uri))
        } else {
            ProcessBuilder("xdg-open", uri).start()
        }
    }
}
