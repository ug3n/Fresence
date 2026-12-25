package app.fresence.desktop.steam

import app.fresence.client.RecordingLog
import app.fresence.client.readVectors
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.GameVector
import app.fresence.desktop.bootTime
import app.fresence.desktop.ffmpeg.image
import app.fresence.desktop.forVector
import app.fresence.desktop.tempDir
import app.fresence.protocol.Rfc3339
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Serializable
private class KeyValuesVector(val name: String, val text: String, val fields: Map<String, String>)

@Serializable
private class LibraryVector(val name: String, val text: String, val paths: List<String>? = null)

@Serializable
private class ArgsVector(val name: String, val args: List<String>? = null, @SerialName("app_id") val appId: Int)

@Serializable
private class NumberVector(val name: String, val text: String, val value: Long? = null)

@Serializable
private class NonGameVector(@SerialName("app_id") val appId: Int = 0, val name: String = "", @SerialName("non_game") val nonGame: Boolean)

@Serializable
private class AppInfoVector(val name: String, val file: String, @SerialName("app_id") val appId: Int, val art: SteamArtRecord? = null)

@Serializable
private class StoreVector(val name: String, @SerialName("app_id") val appId: Int, val body: String, val data: SteamStoreApp? = null, val error: Boolean)

@Serializable
private class StaleVector(val name: String, @Serializable(with = Rfc3339::class) val now: Instant, val art: SteamArtRecord, val stale: Boolean)

@Serializable
private class GameCase(
    val name: String,
    @SerialName("app_id") val appId: Int,
    @SerialName("started_at") @Serializable(with = Rfc3339::class) val startedAt: Instant,
    @SerialName("manifest_name") val manifestName: String,
    val art: SteamArtRecord,
    val game: GameVector? = null,
)

@Serializable
private data class VectorSession(
    @SerialName("app_id") val appId: Int,
    val pid: Int = 0,
    @SerialName("started_at") @Serializable(with = Rfc3339::class) val startedAt: Instant,
    @SerialName("via_environ") val viaEnviron: Boolean = false,
)

@Serializable
private class SeenStep(@Serializable(with = Rfc3339::class) val at: Instant, @SerialName("app_id") val appId: Int, val session: VectorSession? = null)

@Serializable
private class FirstSeenVector(val name: String, val steps: List<SeenStep>)

@Serializable
private class VectorProc(val pid: Int, val cmdline: List<String>? = null, val environ: List<String>? = null, val stat: String, val children: List<Int>? = null)

@Serializable
private class ProcVector(
    val name: String,
    @SerialName("boot_time") val bootTime: Long,
    @SerialName("pid_file") val pidFile: String? = null,
    val procs: List<VectorProc>,
    val previous: VectorSession? = null,
    @SerialName("steam_running") val steamRunning: Boolean,
    val session: VectorSession? = null,
    @SerialName("previous_alive") val previousAlive: Boolean,
)

@Serializable
private class SteamVectors(
    val manifests: List<KeyValuesVector>,
    val libraries: List<LibraryVector>,
    val launches: List<ArgsVector>,
    val environs: List<ArgsVector>,
    @SerialName("start_ticks") val startTicks: List<NumberVector>,
    @SerialName("boot_times") val bootTimes: List<NumberVector>,
    @SerialName("non_games") val nonGames: List<NonGameVector>,
    @SerialName("app_info") val appInfo: List<AppInfoVector>,
    val store: List<StoreVector>,
    val stale: List<StaleVector>,
    val games: List<GameCase>,
    @SerialName("first_seen") val firstSeen: List<FirstSeenVector>,
    val procs: List<ProcVector>,
)

private fun nul(args: List<String>?): ByteArray = args.orEmpty().joinToString("") { "$it\u0000" }.toByteArray()

private fun ProcSession.forVector() = VectorSession(appId, pid, checkNotNull(startedAt), signal == LaunchSignal.ENVIRON)

private fun VectorSession.forProc() = ProcSession(appId, pid, startedAt, if (viaEnviron) LaunchSignal.ENVIRON else LaunchSignal.CMDLINE)

private fun SteamArtRecord.urls() = listOf(headerUrl, coverUrl, heroUrl, logoUrl)

private const val APP_ID = 1174180

class SteamGamesTest {
    private val vectors = readVectors<SteamVectors>("collect_steam")
    private val scope = CheckedScope()
    private val log = RecordingLog("steam")
    private val temp = tempDir("steam-test")

    @AfterTest
    fun stop() {
        scope.finish()
        temp.toFile().deleteRecursively()
    }

    private fun <T> differing(cases: List<T>, name: (T) -> String, agrees: (T) -> Boolean) {
        assertEquals(emptyList(), cases.filterNot(agrees).map(name), "vectors where the Kotlin port disagrees with Go")
    }

    @Test
    fun `key values parsing matches Go`() {
        differing(vectors.manifests, { it.name }) { rootScalars(it.text.toByteArray()) == it.fields }
        differing(vectors.libraries, { it.name }) { libraryPaths(it.text.toByteArray()) == it.paths.orEmpty() }
    }

    @Test
    fun `launch signals match Go`() {
        differing(vectors.launches, { it.name }) { steamLaunchAppId(nul(it.args)) == it.appId }
        differing(vectors.environs, { it.name }) { steamAppIdFromEnviron(nul(it.args)) == it.appId }
        differing(vectors.startTicks, { it.name }) { startTicks(it.text) == it.value }
        differing(vectors.bootTimes, { it.name }) { bootTime(it.text)?.epochSeconds == it.value }
        differing(vectors.nonGames, { "${it.appId} ${it.name}" }) { isNonGame(it.appId, it.name) == it.nonGame }
    }

    @Test
    fun `appinfo pictures match Go`() {
        differing(vectors.appInfo, { it.name }) { v ->
            val got = appInfoArt(Base64.getDecoder().decode(v.file), v.appId)
            listOfNotNull(got?.header, got?.capsule, got?.hero, got?.logo).takeIf { got != null } == v.art?.urls()
        }
    }

    @Test
    fun `store answers match Go`() {
        differing(vectors.store, { it.name }) { v ->
            val got = runCatching { decodeSteamStore(v.body, v.appId) }
            got.isFailure == v.error && got.getOrNull() == v.data
        }
    }

    @Test
    fun `store retry schedule matches Go`() {
        differing(vectors.stale, { it.name }) { stale(it.art, it.now) == it.stale }
    }

    @Test
    fun `game choice matches Go`() {
        differing(vectors.games, { it.name }) { gameOf(it.appId, it.startedAt, it.manifestName, it.art) == it.game?.forVector() }
    }

    @Test
    fun `windows session start matches Go`() {
        differing(vectors.firstSeen, { it.name }) { v ->
            val seen = FirstSeen()
            v.steps.all { step -> seen.observe(step.appId, step.at)?.let { VectorSession(it.appId, startedAt = checkNotNull(it.startedAt)) } == step.session }
        }
    }

    @Test
    fun `proc detection matches Go`() {
        differing(vectors.procs, { it.name }) { v ->
            val (proc, home) = fakeProc(v)
            val running = LinuxSteam(proc, home).steamRunning()
            val session = LinuxSteam(proc, home).procSession()?.forVector()
            val previousAlive = v.previous?.let { LinuxSteam(proc, home).alive(it.forProc()) } ?: false
            running == v.steamRunning && session == v.session && previousAlive == v.previousAlive
        }
    }

    private fun fakeProc(v: ProcVector): Pair<Path, Path> {
        val root = Files.createTempDirectory(temp, "case")
        val proc = root.resolve("proc").createDirectories()
        val home = root.resolve("home").createDirectories()
        proc.resolve("stat").writeText("cpu 1 2 3\nbtime ${v.bootTime}\n")
        proc.resolve("uptime").writeText("1 2\n")
        v.pidFile?.let { home.resolve(".steam").createDirectories().resolve("steam.pid").writeText("$it\n") }
        for (p in v.procs) {
            val dir = proc.resolve(p.pid.toString()).createDirectories()
            dir.resolve("cmdline").writeBytes(nul(p.cmdline))
            dir.resolve("environ").writeBytes(nul(p.environ))
            dir.resolve("stat").writeText(p.stat)
            dir.resolve("task").resolve(p.pid.toString()).createDirectories().resolve("children").writeText(p.children.orEmpty().joinToString(" "))
        }
        return proc to home
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun steamRoot(appInfo: Map<Int, String> = emptyMap(), manifests: Map<Int, String> = emptyMap()): Path {
        val root = Files.createTempDirectory(temp, "steam")
        val apps = root.resolve("steamapps").createDirectories()
        manifests.forEach { (id, name) ->
            apps.resolve("appmanifest_$id.acf").writeText("\"AppState\"\n{\n\t\"appid\"\t\t\"$id\"\n\t\"name\"\t\t\"$name\"\n}\n")
        }
        if (appInfo.isNotEmpty()) root.resolve("appcache").createDirectories().resolve("appinfo.vdf").writeBytes(appInfoFile(appInfo))
        return root
    }

    private fun appInfoFile(records: Map<Int, String>): ByteArray {
        val body = records.entries.sumOf { 8 + it.value.length } + 4
        val buf = ByteBuffer.allocate(16 + body).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x07564429).putInt(1).putLong(16L + body)
        records.forEach { (id, payload) -> buf.putInt(id).putInt(payload.length).put(payload.toByteArray()) }
        buf.putInt(0)
        return buf.array()
    }

    private fun art(root: Path, clock: Clock = Clock.System, fetch: suspend (Int) -> SteamStoreApp?) =
        SteamArt(root, temp.resolve("art"), scope, log, fetch, clock, floor = 0.seconds)

    private fun settle(art: SteamArt) = runBlocking { withTimeout(10.seconds) { while (art.busy) delay(10) } }

    @Test
    fun `lookup leaves appinfo and the store to the background`() {
        val root = steamRoot(appInfo = mapOf(APP_ID to "header.jpg"))
        val art = art(root) { throw IOException("network disabled in test") }

        val first = art.lookup(APP_ID)
        assertEquals(listOf("", "", "", ""), first.urls(), "appinfo.vdf must not be read on the collect path")
        settle(art)

        val later = art.lookup(APP_ID)
        assertEquals("https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/$APP_ID/header.jpg", later.headerUrl)
        assertEquals(StoreAnswer.ERROR, later.store)
        assertEquals(1, later.attempts, "one failed lookup is one attempt")
        assertEquals(listOf("collect_steam_lookup_failed"), log.events)
    }

    @Test
    fun `a resolved app is read back from the cache and not asked again`() {
        val root = steamRoot()
        val asked = AtomicInteger()

        @Suppress("ktlint:standard:max-line-length")
        val first =
            art(root) {
                asked.incrementAndGet()
                SteamStoreApp(type = "game", name = "Red Dead Redemption 2", headerImage = "https://example.com/h.jpg?t=1")
            }
        first.lookup(APP_ID)
        settle(first)

        val second = art(root) {
            asked.incrementAndGet()
            null
        }
        val cached = second.lookup(APP_ID)
        settle(second)
        assertEquals("Red Dead Redemption 2", cached.name)
        assertEquals("https://example.com/h.jpg?t=1", cached.headerUrl)
        assertEquals(StoreAnswer.OK, cached.store)
        assertEquals(1, asked.get())
    }

    @Test
    fun `a cache file written by Go is understood`() {
        val dir = temp.resolve("art").createDirectories()
        dir.resolve("$APP_ID.json").writeText(
            """{"v":1,"appid":$APP_ID,"name":"Red Dead Redemption 2","type":"game","hero_url":"https://example.com/hero.jpg","store":"ok","attempts":1,"resolved_at":"2026-09-01T12:00:00.123456789+03:00"}""",
        )
        val got = art(steamRoot()) { error("a resolved app must not be asked again") }.lookup(APP_ID)
        assertEquals("https://example.com/hero.jpg", got.heroUrl)
        assertEquals(StoreAnswer.OK, got.store)
    }

    @Test
    fun `a cache file of another version or app is ignored`() {
        val dir = temp.resolve("art").createDirectories()
        val asked = AtomicInteger()
        dir.resolve("1.json").writeText("""{"v":2,"appid":1,"name":"x","store":"ok","resolved_at":"2026-09-01T12:00:00Z"}""")
        dir.resolve("2.json").writeText("""{"v":1,"appid":3,"name":"x","store":"ok","resolved_at":"2026-09-01T12:00:00Z"}""")
        dir.resolve("4.json").writeText("not json")
        val art = art(steamRoot()) {
            asked.incrementAndGet()
            null
        }
        for (id in listOf(1, 2, 4)) assertEquals("", art.lookup(id).name)
        settle(art)
        assertEquals(3, asked.get())
    }

    @Test
    fun `what the cache writes Go reads`() {
        val art = art(steamRoot()) { SteamStoreApp(type = "game", name = "Celeste") }
        art.lookup(APP_ID)
        settle(art)
        val written = Json.parseToJsonElement(temp.resolve("art").resolve("$APP_ID.json").toFile().readText()).toString()
        listOf("\"v\":1", "\"appid\":$APP_ID", "\"name\":\"Celeste\"", "\"store\":\"ok\"", "\"attempts\":1", "\"resolved_at\":\"").forEach {
            assertTrue(it in written, "$it in $written")
        }
        assertFalse("header_url" in written, "empty fields are omitted like Go's omitempty: $written")
        assertEquals(listOf("$APP_ID.json"), temp.resolve("art").listDirectoryEntries().map { it.name })
    }

    private class FakePlatform(val roots: List<Path>, var session: SteamSession?) : SteamPlatform {
        override fun roots() = roots
        override fun session() = session
    }

    @Test
    fun `a running game reads the manifest name first and the store answer later`() = runBlocking {
        val root = steamRoot(manifests = mapOf(APP_ID to "Red Dead Redemption 2"))
        val started = Instant.parse("2026-09-01T12:00:00Z")
        var answer = SteamStoreApp(type = "game", name = "Red Dead Redemption II")
        val art = art(root) { answer }
        val games = SteamGames(FakePlatform(listOf(temp.resolve("absent"), root), SteamSession(APP_ID, started)), { art })

        assertEquals(GameVector(name = "Red Dead Redemption 2", source = "steam", id = "$APP_ID", startedAt = started).forVector(), games.game())
        settle(art)
        assertEquals("Red Dead Redemption II", games.game()?.name)
        answer = SteamStoreApp(type = "tool", name = "changed")
        assertEquals("Red Dead Redemption II", games.game()?.name, "a resolved answer is kept")
    }

    @Test
    fun `runtimes and unstarted sessions are no game and are not looked up`() = runBlocking {
        val root = steamRoot(manifests = mapOf(42 to "Proton 9.0-4"))
        val asked = AtomicInteger()
        val art = art(root) {
            asked.incrementAndGet()
            null
        }
        val platform = FakePlatform(listOf(root), SteamSession(1070560, Instant.parse("2026-09-01T12:00:00Z")))
        val games = SteamGames(platform, { art })

        assertNull(games.game())
        platform.session = SteamSession(42, Instant.parse("2026-09-01T12:00:00Z"))
        assertNull(games.game())
        platform.session = SteamSession(APP_ID, null)
        assertNull(games.game())
        assertEquals(0, asked.get())
    }

    @Test
    fun `no steam root is looked for again only after a minute`() = runBlocking {
        var now = Instant.parse("2026-09-01T12:00:00Z")
        val clock = object : Clock {
            override fun now() = now
        }
        val root = temp.resolve("late")
        val games = SteamGames(FakePlatform(listOf(root), SteamSession(APP_ID, now)), { art(it) { SteamStoreApp(name = "Doom") } }, clock)

        assertNull(games.game())
        steamRoot(manifests = mapOf(APP_ID to "Doom")).toFile().copyRecursively(root.toFile())
        now += 30.seconds
        assertNull(games.game())
        now += 1.minutes
        assertEquals("$APP_ID", games.game()?.id)
    }

    @Test
    fun `libraries come from libraryfolders vdf`() {
        val root = steamRoot()
        val other = temp.resolve("library")
        root.resolve("steamapps/libraryfolders.vdf").writeText(
            "\"libraryfolders\" { \"0\" { \"path\" \"$root\" } \"1\" { \"path\" \"$other\" } }",
        )
        assertEquals(listOf(root.resolve("steamapps"), other.resolve("steamapps")), libraryRoots(root))
    }

    private fun windows(pid: Int?, image: String?, appId: Int? = null, path: String? = null, clock: Clock = Clock.System) = WindowsSteam(
        dword = { key, name ->
            when {
                key.endsWith("ActiveProcess") && name == "pid" -> pid
                name == "RunningAppID" -> appId
                else -> null
            }
        },
        string = { _, name -> path.takeIf { name == "SteamPath" } },
        processImage = { image },
        clock = clock,
    )

    @Test
    fun `windows trusts the active process pid only when it is steam`() {
        assertTrue(windows(pid = null, image = null).steamRunning(), "no key is an install we do not recognise")
        assertFalse(windows(pid = 0, image = null).steamRunning())
        assertTrue(windows(pid = 77, image = """C:\Program Files (x86)\Steam\Steam.exe""").steamRunning())
        assertFalse(windows(pid = 77, image = """C:\Windows\explorer.exe""").steamRunning(), "a recycled pid")
        assertFalse(windows(pid = 77, image = null).steamRunning(), "a pid with no process")
    }

    @Test
    fun `windows reads the running app and the steam path from the registry`() {
        val now = Instant.parse("2026-09-01T12:00:00Z")
        val clock = object : Clock {
            override fun now() = now
        }
        val steam = windows(pid = 77, image = """C:\Steam\steam.exe""", appId = 620, path = "c:/program files (x86)/steam", clock = clock)
        assertEquals(620, steam.session()?.appId)
        assertEquals(now, steam.session()?.startedAt)
        assertEquals(listOf(Path.of("c:/program files (x86)/steam")), steam.roots())
        assertNull(windows(pid = 0, image = null, appId = 620).session(), "a crashed client leaves RunningAppID behind")
        assertEquals(emptyList(), windows(pid = 0, image = null, path = "").roots())
    }
}
