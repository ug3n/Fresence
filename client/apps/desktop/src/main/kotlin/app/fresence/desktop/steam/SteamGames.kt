package app.fresence.desktop.steam

import app.fresence.client.runtime.Logger
import app.fresence.desktop.GameSource
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import fresence.content.v1.GameSource as GameOrigin

private val ROOT_RECHECK = 1.minutes
private val LIBRARIES_RECHECK = 5.minutes
private const val STEAM_APPS = "steamapps"

private val PLAYABLE_TYPES = setOf("game", "demo", "mod", "episode")

private val NON_GAME_APP_IDS = setOf(
    1070560, // Steam Linux Runtime 1.0 (scout)
    1391110, // Steam Linux Runtime 2.0 (soldier)
    1628350, // Steam Linux Runtime 3.0 (sniper)
    4183110, // Steam Linux Runtime 4.0
    1493710, // Proton Experimental
    2180100, // Proton Hotfix
    228980, // Steamworks Common Redistributables
)

// A new Proton and runtime appid ships most years; the name is what stays put. "Protonwar" is a game.
private val NON_GAME_NAME = Regex("""^(Proton( |\z)|Steam Linux Runtime|Steamworks Common Redistributables|SteamVR|EasyAntiCheat Runtime|BattlEye Runtime)""")

internal fun isNonGame(appId: Int, name: String): Boolean = appId in NON_GAME_APP_IDS || (name.isNotEmpty() && NON_GAME_NAME.containsMatchIn(name))

internal class SteamSession(val appId: Int, val startedAt: Instant?)

internal interface SteamPlatform {
    fun roots(): List<Path>
    fun session(): SteamSession?
}

internal class SteamGames(private val platform: SteamPlatform, private val artFor: (steamRoot: Path) -> SteamArt, private val clock: Clock = Clock.System) :
    GameSource {
    private val lock = Mutex()
    private var root: Path? = null
    private var rootChecked = Instant.DISTANT_PAST
    private var libraries: List<Path>? = null
    private var librariesChecked = Instant.DISTANT_PAST
    private val names = mutableMapOf<Int, String>()
    private var art: SteamArt? = null

    override suspend fun game(): Game? = lock.withLock { withContext(Dispatchers.IO) { read() } }

    private fun read(): Game? {
        val root = steamRoot() ?: return null
        val art = art ?: return null
        val session = platform.session() ?: return null
        val startedAt = session.startedAt ?: return null
        val name = appName(root, session.appId)
        if (isNonGame(session.appId, name)) return null
        // Asked for before returning anything: a tool the name filter missed must
        // not flash up as a game for the tick before the store answers with its type.
        return gameOf(session.appId, startedAt, name, art.lookup(session.appId))
    }

    private fun steamRoot(): Path? {
        root?.let { return it }
        val now = clock.now()
        if (now - rootChecked < ROOT_RECHECK) return null
        rootChecked = now
        return platform.roots().firstOrNull { it.resolve(STEAM_APPS).isDirectory() }?.also {
            root = it
            art = artFor(it)
        }
    }

    private fun appName(root: Path, appId: Int): String = names.getOrPut(appId) {
        val now = clock.now()
        val libraries = libraries?.takeIf { now - librariesChecked < LIBRARIES_RECHECK } ?: libraryRoots(root).also {
            libraries = it
            librariesChecked = now
        }
        manifestName(libraries, appId)
    }
}

internal fun gameOf(appId: Int, startedAt: Instant, manifestName: String, art: SteamArtRecord): Game? {
    if (art.type.isNotEmpty() && art.type !in PLAYABLE_TYPES) return null
    val name = art.name.ifEmpty { manifestName }.ifEmpty { return null }
    return Game(name = name, source = GameOrigin.GAME_SOURCE_STEAM, id = appId.toString(), started_at = startedAt.toJavaInstant(), art = gameArt(art))
}

private fun gameArt(art: SteamArtRecord): GameArt? {
    fun secure(url: String) = url.takeIf { it.startsWith("https://") }.orEmpty()
    val out = GameArt(header_ = secure(art.headerUrl), cover = secure(art.coverUrl), hero = secure(art.heroUrl), logo = secure(art.logoUrl))
    return out.takeUnless { it == GameArt() }
}

internal fun libraryRoots(root: Path): List<Path> {
    val default = root.resolve(STEAM_APPS)
    val data = readOrNull(default.resolve("libraryfolders.vdf")) ?: return listOf(default)
    return listOf(default) + libraryPaths(data).map { Path.of(it).resolve(STEAM_APPS) }.filter { it != default }
}

private fun manifestName(libraries: List<Path>, appId: Int): String = libraries.firstNotNullOfOrNull { readOrNull(it.resolve("appmanifest_$appId.acf")) }
    ?.let { rootScalars(it)["name"] }
    .orEmpty()

internal fun readOrNull(path: Path): ByteArray? = try {
    path.readBytes()
} catch (_: IOException) {
    null
}

internal class FirstSeen {
    private var appId = 0
    private var since = Instant.DISTANT_PAST

    fun observe(appId: Int, now: Instant): SteamSession? {
        if (appId <= 0) {
            this.appId = 0
            return null
        }
        if (appId != this.appId) {
            this.appId = appId
            since = now
        }
        return SteamSession(appId, since)
    }
}

internal fun steamGames(platform: SteamPlatform, http: HttpClient, scope: CoroutineScope, log: Logger, cacheDir: Path): SteamGames = SteamGames(
    platform = platform,
    artFor = { root -> SteamArt(root, cacheDir.resolve("steam").resolve("art"), scope, log, fetch = { fetchSteamStore(http, it) }) },
)
