package app.fresence.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import app.fresence.client.Core
import app.fresence.client.CoreGraph
import app.fresence.client.CorePlatform
import app.fresence.client.CoreSlot
import app.fresence.client.catalog.CoverResolver
import app.fresence.client.delivery.Network
import app.fresence.client.integrations.standardKeyProviders
import app.fresence.client.refresh.RefreshHost
import app.fresence.client.refresh.RefreshSetup
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.runtime.SystemClock
import app.fresence.client.runtime.undoneOnFailure
import app.fresence.client.selfupdate.GITHUB
import app.fresence.client.store.NewerDataException
import app.fresence.client.store.Stores
import app.fresence.client.tiles.MAX_PRINTED_BYTES
import app.fresence.desktop.ffmpeg.FfmpegClipFrameExtractor
import app.fresence.desktop.ffmpeg.FfmpegClipMaker
import app.fresence.desktop.ffmpeg.ffmpegAvif
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.ffmpeg.toThumbFrame
import app.fresence.desktop.keyring.KeyringLock
import app.fresence.desktop.keyring.NEVER_LOCKED
import app.fresence.desktop.keyring.StateKeyLostException
import app.fresence.desktop.keyring.StateKeyring
import app.fresence.desktop.keyring.stateKey
import app.fresence.desktop.keyring.systemKeyring
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.shell.DesktopShellHost
import app.fresence.desktop.shell.shellModuleDir
import app.fresence.desktop.tileagent.AgentSearch
import app.fresence.desktop.tileagent.AgentTurn
import app.fresence.desktop.tileagent.RequestPictureStore
import app.fresence.desktop.tileagent.TileAgentServer
import app.fresence.desktop.tileagent.TileRuns
import app.fresence.model.CropRect
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import app.fresence.protocol.HelperApp
import app.fresence.thumbhash.THUMBHASH_MAX_SIDE
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.ui.app.AppState
import app.fresence.ui.builtinSources
import app.fresence.ui.onboarding.LinkCarry
import app.fresence.ui.onboarding.firstCardLayouts
import app.fresence.ui.platform.DeviceToggle
import app.fresence.ui.platform.KeyringNotice
import fresence.local.v1.Config
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val KEYRING_USER = System.getProperty("fresence.keyring-user") ?: "state-key"
private const val STATE_KEY_FILE = "state.key"
private const val DEV_VERSION = "99.0.0-dev"
private val IQAIR_API = System.getProperty("fresence.iqair-api")
private const val MEDIA_DIR = "media"
private const val COVER_LOOKUP_OFF_FILE = "cover-lookup-off"
internal const val DEFAULT_ORIGIN = "https://fresence.ug3n.com"
private val RETRY_FIRST = 1.seconds
private const val TILE_RUN_DIR = "tile-run"
private const val REQUEST_PICTURES_DIR = "request-pictures"
private const val SHELL_DIR = "shell"
private const val SHELL_RUN_DIR = "shell-run"
private const val PLACED_TILES_FILE = "shell.json"
private val STOP_WAIT = 5.seconds
private val RUN_STOP_WAIT = 2.seconds
private val RETRY_CAP = 1.minutes

internal class DesktopClient(val id: Int, val core: Core, val state: AppState, val tileAgent: TileAgentServer)

// The desktop host of the protocol 3 core: the keyring key, the collectors and the helper live as long as the
// process, a Core with its stores and AppState lives until the account is dropped. client is null until the
// key is read.
internal class DesktopCore(
    private val log: Logger,
    private val scope: CoroutineScope,
    private val actions: CoroutineScope,
    private val dispatchers: CoreDispatchers,
    private val origin: String = DEFAULT_ORIGIN,
    private val dir: Path = stateDir(APP_DIR),
    private val cacheDir: Path = userCacheDir().resolve(APP_DIR),
    private val mediaDir: Path = cacheDir.resolve(MEDIA_DIR),
    private val configDir: Path = userConfigDir().resolve(APP_DIR),
    helperCommand: List<String>? = helperCommand(),
    private val updates: DesktopUpdates? = null,
    private val retryFirst: Duration = RETRY_FIRST,
    private val openKeyring: (keyFile: Path) -> StateKeyring = { systemKeyring(KEYRING_USER, it) },
    private val thisDevice: () -> DeviceInfo = ::hostDevice,
    awaySignal: Flow<Boolean> = emptyFlow(),
    private val networkSignal: Flow<Network> = emptyFlow(),
    private val windowShown: Flow<Boolean> = emptyFlow(),
    editorInFront: () -> Boolean = { false },
    openEditor: () -> Unit = {},
    sourcesOf: (HttpClient, CoroutineScope, Logger, Path, Helper?) -> DesktopSources = { http, scope, log, cache, helper ->
        desktopSources(http, scope, log, cache, helper)
    },
    private val agentSearch: AgentSearch = AgentSearch(),
    private val graph: CoreGraph? = null,
) : Closeable {
    val coverLookup: DeviceToggle = OffMarker(dir.resolve(COVER_LOOKUP_OFF_FILE))
    val version = System.getProperty("fresence.release") ?: System.getProperty("fresence.devRelease") ?: DEV_VERSION
    private val requestPicturesDir = dir.resolve(REQUEST_PICTURES_DIR)
    internal val restClient = OkHttpClient()
    private val http = HttpClient(OkHttp) { engine { preconfigured = restClient } }
    private val hostScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + dispatchers.io)
    private val helper = helperCommand?.let { Helper(it, log) }
    private val sources = sourcesOf(http, hostScope, log, cacheDir, helper)
    private val commandPushes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val keyFile = dir.resolve(STATE_KEY_FILE)
    private val slot = CoreSlot<DesktopClient>(
        close = {
            withTimeoutOrNull(RUN_STOP_WAIT) { it.tileAgent.quit() }
            it.tileAgent.close()
            it.state.close()
            it.core.close()
        },
        erase = {
            sources.accessories?.forget()
            Stores.eraseAccount(dir.toFile(), mediaDir.toFile(), requestPicturesDir.toFile())
        },
        builds = dispatchers.io,
    )

    @Volatile private var stateKey: SecretKey? = null

    @Volatile private var keyring: StateKeyring? = null

    @Volatile private var starting: Job? = null
    private val keyringLock = MutableStateFlow(NEVER_LOCKED)
    private val keyringFailure = MutableStateFlow<KeyringNotice?>(null)
    private val startOverRequests = Channel<StartOver>(Channel.CONFLATED)
    private val linkCarry = LinkCarry()
    private val keyLost = KeyringNotice.KeyLost { link -> startOverRequests.trySend(StartOver(link)) }
    private val unlockKeyring: () -> Unit = { keyring?.promptUnlock() }

    val client: StateFlow<DesktopClient?> = slot.values
    private val agentTurn = AgentTurn()
    val shellHost: DesktopShellHost? = shellModuleDir().takeIf { osCapabilities.localApi != null }?.let { module ->
        DesktopShellHost(
            CoreEnv(hostScope, dispatchers, SystemClock, log), module, userConfigDir(), dir.resolve(SHELL_DIR), cacheDir.resolve(SHELL_RUN_DIR),
            placed = dir.resolve(PLACED_TILES_FILE),
            config = { client.value?.core?.model?.value?.config ?: Config() },
            editConfig = { change -> client.filterNotNull().first().core.editConfig(change) },
            turn = agentTurn,
        )
    }
    val notifier = Notifier(
        slot.changes.map { client ->
            val asks = client.core.customTiles.view.map { it.asks }.distinctUntilChanged()
            NoticeSources(client.core.model, client.core.stickerArrivals, client.core.postArrivals, client.tileAgent.run, asks)
        },
        hostScope,
        editorInFront,
        openEditor,
    )
    private val refused = MutableStateFlow(false)

    // True when the data is a newer release's: no client is ever built and the keyring is not asked.
    val newerData: StateFlow<Boolean> = refused.asStateFlow()

    private val failed = MutableStateFlow(false)
    val startFailed: StateFlow<Boolean> = failed.asStateFlow()

    private val startedUpdates = lazy { updates?.start(scope, away) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val keyringNotice: StateFlow<KeyringNotice?> = combine(keyringLock.flatMapLatest { it }, keyringFailure) { lock, failure ->
        when {
            lock != KeyringLock.OPEN -> KeyringNotice.Locked(prompting = lock == KeyringLock.PROMPTING, unlockKeyring)
            else -> failure
        }
    }.stateIn(hostScope, SharingStarted.Eagerly, null)

    val away: StateFlow<Boolean> = awaySignal.stateIn(hostScope, SharingStarted.Eagerly, false)

    suspend fun installedApps(): List<HelperApp> = sources.apps?.let { installedAppsOf(it.installed(icons = true), ownInstallDir()) }.orEmpty()

    fun start(): Job {
        helper?.start(scope)
        notifier.start()
        shellHost?.let { host -> hostScope.launch { host.start() } }
        hostScope.launch {
            client.filterNotNull().collectLatest { current -> away.followPresence(log, current.core::setPresent) }
        }
        hostScope.launch {
            client.filterNotNull().collectLatest { current -> networkSignal.followNetwork(log, current.core::setNetwork) }
        }
        hostScope.launch {
            client.filterNotNull().collectLatest { current -> windowShown.followRefreshHost(current.core::setRefreshHost) }
        }
        return openState()
    }

    fun retryStart() {
        if (failed.compareAndSet(expect = true, update = false)) openState()
    }

    private fun openState(): Job = scope.launch(dispatchers.io) { failingToStart { openStores() } }.also { starting = it }

    private suspend fun failingToStart(open: suspend () -> Unit) {
        try {
            open()
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            log.error("desktop_start_failed", cause = e)
            // A newer release may be what fixes it.
            startedUpdates.value
            failed.value = true
        }
    }

    private suspend fun openStores() {
        try {
            Stores.requireReadable(dir.toFile(), log)
        } catch (_: NewerDataException) {
            startedUpdates.value
            refused.value = true
            return
        }
        val key = SecretKeySpec(readStateKey(), "AES")
        startedUpdates.value
        stateKey = key
        slot.open { build(key, it) }
    }

    private fun build(key: SecretKey, id: Int): DesktopClient {
        Files.createDirectories(dir)
        val env = CoreEnv(CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + dispatchers.default), dispatchers, SystemClock, log)
        return undoneOnFailure({ env.scope.cancel() }) { build(env, key, id) }
    }

    private fun build(env: CoreEnv, key: SecretKey, id: Int): DesktopClient {
        val collector = DesktopCollector(
            sources = sources,
            commands = CommandValues(env.scope, log, onChanged = { commandPushes.tryEmit(Unit) }),
            log = log,
            covers = sources.media?.let { CoverResolver(env, restClient, enabled = coverLookup.enabled::value) },
            pushes = commandPushes,
        )
        val device = thisDevice()
        val core = (graph ?: IQAIR_API?.let { iqairAt(restClient, it) } ?: CoreGraph()).core(
            env, dir.toFile(), listOf(configDir.toFile(), cacheDir.toFile()), mediaDir.toFile(), { key },
            platform = { stores ->
                val server = stores.keys.state.value.server.ifEmpty { origin }
                CorePlatform(
                    name = HostOs.current.clientName,
                    version = version,
                    updater = updates?.updater(restClient, dispatchers.io, listOf(server, GITHUB).distinct()),
                    device = device,
                    origin = origin,
                    mediaDir = mediaDir.toFile(),
                    tileShell = { line, timeout -> printedBy(line, timeout, MAX_PRINTED_BYTES) },
                    automaticUpdates = { updates?.automatic?.enabled?.value != false },
                    power = systemMetrics().power(),
                )
            },
            copiesDir = requestPicturesDir.toFile(), collector = collector,
            thumbnails = FfmpegClipFrameExtractor, trimmer = FfmpegClipMaker, photos = SkiaPhotoEncoder,
            starterLayouts = { firstCardLayouts(device.kind.builtinSources(), it) },
        )
        return undoneOnFailure({ runBlocking { core.close() } }) { host(env, core, collector, id) }
    }

    private fun host(env: CoreEnv, core: Core, collector: DesktopCollector, id: Int): DesktopClient {
        env.scope.startCollectProbeIfEnabled(collector, { core.model.value.config }, log)
        val state = AppState(core, version, actions, linkCarry = linkCarry, decodePhoto = ::decodedImage) { startOver(id) }
        core.start()
        osCapabilities.localApi?.let { serve -> env.scope.launch { serve(core, version, env.scope, log) } }
        val config = { core.model.value.config }
        val runs = TileRuns(env, core.tileBench, config, core::editConfig, cacheDir.resolve(TILE_RUN_DIR), agentSearch, turn = agentTurn)
        val pictures = RequestPictureStore(requestPicturesDir, dispatchers.io, log, core.tileBench::requestIdsNow)
        val tileAgent = TileAgentServer(
            env.scope,
            log,
            core.tileBench,
            config,
            core::editConfig,
            version,
            runs,
            model = { core.model.value },
            pictures = pictures,
            canvases = { core.customTiles.canvases.value },
        )
        core.setTileAgentHost(tileAgent)
        env.scope.launch { tileAgent.start() }
        return DesktopClient(id, core, state, tileAgent)
    }

    internal suspend fun startOver(id: Int) {
        val key = stateKey ?: return
        withContext(dispatchers.io) { failingToStart { slot.startOver(id) { build(key, it) } } }
    }

    // Starting over is asked of the keyring once more first: a key that came back opens the state instead.
    private suspend fun readStateKey(): ByteArray =
        log.retrying("core_state_key_failed", "core_state_key_recovered", retryFirst, startOverRequests) { request ->
            settingAside { Stores.finishSettingAside(dir.toFile(), log, mediaDir.toFile(), requestPicturesDir.toFile()) }
            try {
                watchedKeyring { openedKeyring().stateKey(keyFile) }
            } catch (e: StateKeyLostException) {
                if (request == null) throw e
                settingAside { Stores.setAsideSealed(dir.toFile(), log, request.link, mediaDir.toFile(), requestPicturesDir.toFile()) }
                watchedKeyring { openedKeyring().stateKey(keyFile) }
            }
        }

    private fun settingAside(move: () -> Unit) = try {
        move()
    } catch (e: IOException) {
        keyringFailure.value = keyLost
        throw e
    }

    private fun <T> watchedKeyring(action: () -> T): T = runCatching(action).also { result ->
        keyringFailure.value = when (result.exceptionOrNull()) {
            null -> null
            is StateKeyLostException -> keyLost
            else -> KeyringNotice.Unavailable
        }
    }.getOrThrow()

    private fun openedKeyring(): StateKeyring = keyring ?: openKeyring(keyFile).also {
        keyring = it
        keyringLock.value = it.locked
    }

    fun windowOpened() {
        keyring?.promptUnlock()
    }

    private suspend fun stop() {
        withTimeoutOrNull(RUN_STOP_WAIT) { shellHost?.stop() }
        starting?.cancelAndJoin()
        slot.stop()
    }

    override fun close() {
        val done = runBlocking { withTimeoutOrNull(STOP_WAIT) { stop() } }
        if (done == null) log.error("core_stop_timed_out", "wait_ms" to STOP_WAIT.inWholeMilliseconds)
        helper?.close()
        val hostStopped = runBlocking { withTimeoutOrNull(STOP_WAIT) { hostScope.coroutineContext.job.cancelAndJoin() } }
        if (hostStopped == null) log.error("core_host_stop_timed_out", "wait_ms" to STOP_WAIT.inWholeMilliseconds)
        http.close()
        restClient.dispatcher.executorService.shutdown()
        restClient.connectionPool.evictAll()
    }
}

internal suspend fun Flow<Network>.followNetwork(log: Logger, setNetwork: (Network) -> Unit) {
    collect { network ->
        log.info("desktop_network_changed", "available" to network.available, "metered" to network.metered)
        setNetwork(network)
    }
}

internal suspend fun Flow<Boolean>.followRefreshHost(setHost: (RefreshHost) -> Unit) {
    collect { shown -> setHost(if (shown) RefreshHost.Foreground else RefreshHost.Tray) }
}

internal suspend fun Flow<Boolean>.followPresence(log: Logger, setPresent: (Boolean) -> Unit) {
    collect { away ->
        log.info("desktop_away_changed", "away" to away)
        setPresent(!away)
    }
}

private class StartOver(val link: Boolean)

// A request ends the pause, and the attempt after it gets it.
private suspend fun <T, R : Any> Logger.retrying(failed: String, recovered: String, first: Duration, requests: Channel<R>, action: (request: R?) -> T): T {
    val retry = Backoff(first, RETRY_CAP)
    var failure: String? = null
    var request: R? = null
    while (true) {
        try {
            val asked = request
            val result = runInterruptible { action(asked) }
            if (failure != null) info(recovered)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.toString() != failure) warn(failed, cause = e)
            failure = e.toString()
        }
        request = withTimeoutOrNull(retry.next()) { requests.receive() }
    }
}

internal class SkiaPhotoEncoder(private val avif: (Image) -> ByteArray = ::ffmpegAvif, private val log: Logger = ProcessLog) : PhotoEncoder {
    companion object : PhotoEncoder by SkiaPhotoEncoder()

    private fun avifOrNull(image: Image): ByteArray? = try {
        avif(image)
    } catch (e: Exception) {
        log.warn("photo_avif_encode_failed", cause = e)
        null
    }

    override fun thumbhash(photo: ByteArray): ByteString? = decodedImage(photo)?.let { decoded ->
        val frame = Image.makeFromBitmap(decoded.asSkiaBitmap()).use { it.toThumbFrame(THUMBHASH_MAX_SIDE) }
        argbToThumbHash(frame.width, frame.height, frame.argb).toByteString()
    }

    override fun encode(image: ByteArray, maxSide: Int, quality: Int, crop: CropRect?, format: PhotoEncoding): ByteArray? {
        val codec = try {
            Codec.makeFromData(Data.makeFromBytes(image))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return codec.use {
            val pixels = try {
                codec.readPixels()
            } catch (_: IllegalArgumentException) {
                return null
            }
            pixels.use { Image.makeFromBitmap(it) }.use { decoded ->
                val origin = codec.encodedOrigin
                val (upright, uprightHeight) = if (origin.swapsWidthHeight()) decoded.height to decoded.width else decoded.width to decoded.height
                val turned = crop != null && crop.quarterTurns % 2 == 1
                val (width, height) = if (turned) uprightHeight to upright else upright to uprightHeight
                val sourceCrop = crop?.inSource(width, height)
                if (sourceCrop != null && (sourceCrop.size > width - sourceCrop.left || sourceCrop.size > height - sourceCrop.top)) return null
                decoded.scaledTo(maxSide, origin, sourceCrop).use { surface ->
                    surface.makeImageSnapshot().use { snapshot ->
                        val webp = { snapshot.encodeToData(EncodedImageFormat.WEBP, quality)?.use { data -> data.bytes } }
                        when (format) {
                            PhotoEncoding.WEBP -> webp()
                            PhotoEncoding.AVIF -> avifOrNull(snapshot) ?: webp()
                        }
                    }
                }
            }
        }
    }
}

internal fun hostDevice() = DeviceInfo(DeviceName(ThisDevice.name ?: HostOs.current.label), ThisDevice.kind)

private fun iqairAt(http: OkHttpClient, api: String) = CoreGraph(
    keyProviders = standardKeyProviders(http, api),
    refresh = RefreshSetup(iqairUrl = "$api/v2/nearest_city"),
)

private fun quarterTurns(turns: Int, width: Int, height: Int): Matrix33 {
    val w = width.toFloat()
    val h = height.toFloat()
    return when (turns) {
        1 -> Matrix33(0f, -1f, h, 1f, 0f, 0f, 0f, 0f, 1f)
        2 -> Matrix33(-1f, 0f, w, 0f, -1f, h, 0f, 0f, 1f)
        3 -> Matrix33(0f, 1f, 0f, -1f, 0f, w, 0f, 0f, 1f)
        else -> Matrix33.IDENTITY
    }
}

internal fun Image.scaledTo(maxSide: Int, origin: EncodedOrigin = EncodedOrigin.TOP_LEFT, crop: CropRect? = null): Surface {
    val (width, height) = if (origin.swapsWidthHeight()) height to width else width to height
    val targetWidth = crop?.size ?: width
    val targetHeight = crop?.size ?: height
    val scale = min(1f, maxSide.toFloat() / max(targetWidth, targetHeight))
    val surface = Surface.makeRasterN32Premul(max(1, (targetWidth * scale).roundToInt()), max(1, (targetHeight * scale).roundToInt()))
    surface.canvas.scale(surface.width.toFloat() / targetWidth, surface.height.toFloat() / targetHeight)
    if (crop != null) surface.canvas.translate(-crop.left.toFloat(), -crop.top.toFloat())
    if (crop != null) surface.canvas.concat(quarterTurns(crop.quarterTurns, width, height))
    surface.canvas.concat(origin.toMatrix(width, height))
    val bounds = Rect.makeWH(this.width.toFloat(), this.height.toFloat())
    surface.canvas.drawImageRect(this, bounds, bounds, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
    return surface
}
