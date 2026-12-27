package app.fresence.desktop

import androidx.compose.ui.ImageComposeScene
import app.fresence.client.RecordingLog
import app.fresence.client.delivery.Network
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.Logger
import app.fresence.desktop.keyring.FileKeyring
import app.fresence.desktop.keyring.StateKeyring
import app.fresence.desktop.linux.positionMs
import app.fresence.desktop.tileagent.AgentSearch
import app.fresence.protocol.Rfc3339
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val CORE_AWAIT = 20.seconds
private val CORE_RETRY_FIRST = 10.milliseconds
private val FINISH_WAIT = 10.seconds
private val tempDirs = ConcurrentLinkedQueue<Path>()

private val removeTempDirsAtExit by lazy {
    Runtime.getRuntime().addShutdownHook(Thread { tempDirs.forEach { it.toFile().deleteRecursively() } })
}

/** `setSafe` throws once any earlier class of the fork has made Coil create its singleton, so a test drops it first. */
internal fun installTestMediaDecoders() {
    SingletonImageLoader.reset()
    installMediaDecoders()
}

private const val RECT_LIST_DISPOSE_FAILURE = "not found in RectList"

/**
 * Compose 1.12.2 throws `LayoutNode N not found in RectList` from `RectManager.remove` while disposing an
 * ImageComposeScene on a loaded box, with no thread of ours involved (the effects already run on the test thread).
 * A scene is closed after its checks have read it, so only that one disposal failure is let through.
 */
internal fun ImageComposeScene.closeAfterChecks() {
    try {
        close()
    } catch (e: IllegalArgumentException) {
        if (RECT_LIST_DISPOSE_FAILURE !in e.message.orEmpty()) throw e
    }
}

internal inline fun <T> ImageComposeScene.checked(block: (ImageComposeScene) -> T): T = try {
    block(this)
} finally {
    closeAfterChecks()
}

internal class CheckedScope(context: CoroutineContext = Dispatchers.Default) : CoroutineScope {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    override val coroutineContext = SupervisorJob() + context + CoroutineExceptionHandler { _, e -> uncaught += e }

    fun finish() {
        val job = coroutineContext.job
        runBlocking { withTimeout(FINISH_WAIT) { job.cancelAndJoin() } }
        assertEquals(emptyList(), uncaught)
    }
}

internal fun tempDir(prefix: String = "fresence-test"): Path {
    removeTempDirsAtExit
    return Files.createTempDirectory(prefix).also(tempDirs::add)
}

internal fun testDesktopCore(
    dir: Path,
    scope: CoroutineScope,
    log: Logger = RecordingLog("desktop"),
    retryFirst: Duration = CORE_RETRY_FIRST,
    openKeyring: (keyFile: Path) -> StateKeyring = { FileKeyring(it) },
    origin: String = "http://127.0.0.1:1",
    awaySignal: Flow<Boolean> = emptyFlow(),
    networkSignal: Flow<Network> = emptyFlow(),
    sources: DesktopSources = DesktopSources(),
    agentSearch: AgentSearch = AgentSearch(programs = emptyList()),
): DesktopCore = DesktopCore(
    log,
    scope,
    actions = scope,
    dispatchers = CoreDispatchers.Default,
    origin = origin,
    dir = dir.resolve("state"),
    cacheDir = dir.resolve("cache"),
    configDir = dir.resolve("config"),
    helperCommand = null,
    retryFirst = retryFirst,
    openKeyring = openKeyring,
    awaySignal = awaySignal,
    networkSignal = networkSignal,
    sourcesOf = { _, _, _, _, _ -> sources },
    agentSearch = agentSearch,
)

internal suspend fun DesktopCore.awaitClient(): DesktopClient = withTimeout(CORE_AWAIT) { client.filterNotNull().first() }

@Serializable
internal class MediaVector(
    val kind: String,
    val playing: Boolean,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("art_url") val artUrl: String? = null,
    val url: String? = null,
    val player: String? = null,
    @SerialName("length_ms") val lengthMs: Long? = null,
    @SerialName("position_ms") val positionMs: Long? = null,
    @SerialName("position_at") @Serializable(with = Rfc3339::class) val positionAt: Instant? = null,
)

@Serializable
internal class GameArtVector(val header: String? = null, val cover: String? = null, val hero: String? = null, val logo: String? = null)

@Serializable
internal class GameVector(
    val name: String,
    val source: String? = null,
    val id: String? = null,
    @SerialName("started_at") @Serializable(with = Rfc3339::class) val startedAt: Instant,
    val art: GameArtVector? = null,
)

internal fun MediaVector.forVector() = fresence.content.v1.Media(
    kind = when (kind) {
        "music" -> fresence.content.v1.MediaKind.MEDIA_KIND_MUSIC
        "video" -> fresence.content.v1.MediaKind.MEDIA_KIND_VIDEO
        else -> fresence.content.v1.MediaKind.MEDIA_KIND_UNSPECIFIED
    },
    playing = playing,
    title = title,
    artist = artist.orEmpty(),
    album = album.orEmpty(),
    art_url = artUrl.orEmpty(),
    url = url.orEmpty(),
    player = player.orEmpty(),
    length = lengthMs?.let(java.time.Duration::ofMillis),
    position = positionMs?.let(java.time.Duration::ofMillis),
    position_at = positionAt?.let { java.time.Instant.parse(it.toString()) },
)

internal fun GameVector.forVector() = fresence.content.v1.Game(
    name = name,
    source = when (source) {
        "steam" -> fresence.content.v1.GameSource.GAME_SOURCE_STEAM
        "android" -> fresence.content.v1.GameSource.GAME_SOURCE_ANDROID
        else -> fresence.content.v1.GameSource.GAME_SOURCE_UNSPECIFIED
    },
    id = id.orEmpty(),
    started_at = java.time.Instant.parse(startedAt.toString()),
    art = art?.let {
        fresence.content.v1.GameArt(header_ = it.header.orEmpty(), cover = it.cover.orEmpty(), hero = it.hero.orEmpty(), logo = it.logo.orEmpty())
    },
)
