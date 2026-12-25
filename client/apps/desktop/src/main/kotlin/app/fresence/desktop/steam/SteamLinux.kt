package app.fresence.desktop.steam

import app.fresence.desktop.bootTime
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val ENVIRON_RECHECK = 1.minutes

// USER_HZ: the JVM has no sysconf, and it is 100 on every Linux port this runs on.
private const val CLOCK_TICKS_PER_SECOND = 100

internal enum class LaunchSignal(val file: String, val probe: Int, val appId: (ByteArray) -> Int) {
    CMDLINE("cmdline", 512, ::steamLaunchAppId),
    ENVIRON("environ", 8192, ::steamAppIdFromEnviron),
}

internal data class ProcSession(val appId: Int, val pid: Int, val startedAt: Instant?, val signal: LaunchSignal)

private fun nulSeparated(data: ByteArray) = String(data, Charsets.ISO_8859_1).split('\u0000')

private fun positiveAppId(text: String) = text.toIntOrNull()?.takeIf { it > 0 } ?: 0

// Steam's argv is "reaper SteamLaunch AppId=<id> -- <the game>"; past the "--" it is the game's own.
internal fun steamLaunchAppId(cmdline: ByteArray): Int {
    var launch = false
    for (arg in nulSeparated(cmdline)) {
        when {
            arg.isEmpty() -> {}
            arg == "SteamLaunch" -> launch = true
            !launch -> {}
            arg == "--" -> return 0
            arg.startsWith("AppId=") -> return positiveAppId(arg.removePrefix("AppId="))
        }
    }
    return 0
}

// Steam's own helpers carry SteamAppId=0.
internal fun steamAppIdFromEnviron(environ: ByteArray): Int =
    nulSeparated(environ).firstOrNull { it.startsWith("SteamAppId=") }?.let { positiveAppId(it.removePrefix("SteamAppId=")) } ?: 0

// Field 22 of /proc/<pid>/stat. comm is field 2 and may hold spaces and parentheses, so fields count from the last ')'.
internal fun startTicks(stat: String): Long? {
    val comm = stat.lastIndexOf(')')
    if (comm < 0) return null
    return stat.substring(comm + 1).trim().split(Regex("\\s+")).getOrNull(22 - 3)?.toLongOrNull()
}

internal class LinuxSteam(
    private val procRoot: Path = Path.of("/proc"),
    private val home: Path = Path.of(System.getProperty("user.home")),
    private val clock: Clock = Clock.System,
) : SteamPlatform {
    private var boot: Instant? = null
    private var current: ProcSession? = null
    private var lastEnviron = Instant.DISTANT_PAST

    override fun roots(): List<Path> = listOf(
        home.resolve(".local/share/Steam"),
        home.resolve(".steam/steam"),
        home.resolve(".var/app/com.valvesoftware.Steam/data/Steam"),
    )

    override fun session(): SteamSession? = procSession()?.let { SteamSession(it.appId, it.startedAt) }

    internal fun procSession(): ProcSession? {
        // Before the client check, so a game outliving a crashed client is followed until it exits.
        current?.takeIf(::alive)?.let { return it }
        current = null
        if (!steamRunning()) return null
        val pids = scanTargets()
        current = scan(pids, LaunchSignal.CMDLINE) ?: run {
            val now = clock.now()
            if (now - lastEnviron < ENVIRON_RECHECK) return@run null
            lastEnviron = now
            scan(pids, LaunchSignal.ENVIRON)
        }
        return current
    }

    // The pid file outlives the client, so the pid is checked. Anything this cannot answer
    // reads as running: a missing file is an install we do not recognise.
    internal fun steamRunning(): Boolean {
        val pid = steamPid() ?: return true
        val cmdline = probe(pid, LaunchSignal.CMDLINE.file, LaunchSignal.CMDLINE.probe) ?: return false
        return String(cmdline, Charsets.ISO_8859_1).contains("/steam")
    }

    // A recycled pid has to still name the same app by the same signal.
    internal fun alive(session: ProcSession): Boolean =
        probe(session.pid, session.signal.file, session.signal.probe)?.let(session.signal.appId) == session.appId

    // Games start through Steam's reaper, so they are inside its process tree.
    private fun scanTargets(): List<Int> {
        val pid = steamPid() ?: return allPids()
        return listOf(pid) + descendants(pid)
    }

    private fun scan(pids: List<Int>, signal: LaunchSignal): ProcSession? {
        var best: ProcSession? = null
        for (pid in pids) {
            val data = probe(pid, signal.file, signal.probe)?.takeIf { it.isNotEmpty() } ?: continue
            val appId = signal.appId(data).takeIf { it != 0 } ?: continue
            val found = ProcSession(appId, pid, startedAt(pid), signal)
            if (best == null || found.startedAt.isAfter(best.startedAt)) best = found
        }
        return best
    }

    private fun Instant?.isAfter(other: Instant?) = (this ?: Instant.DISTANT_PAST) > (other ?: Instant.DISTANT_PAST)

    private fun probe(pid: Int, file: String, limit: Int): ByteArray? = try {
        Files.newInputStream(procRoot.resolve(pid.toString()).resolve(file)).use { it.readNBytes(limit) }
    } catch (_: IOException) {
        null
    }

    private fun bootInstant(): Instant? {
        boot?.let { return it }
        return readOrNull(procRoot.resolve("stat"))?.let { bootTime(String(it, Charsets.ISO_8859_1)) }?.also { boot = it }
    }

    private fun startedAt(pid: Int): Instant? {
        val ticks = readOrNull(procRoot.resolve(pid.toString()).resolve("stat"))?.let { startTicks(String(it, Charsets.ISO_8859_1)) } ?: return null
        return bootInstant()?.plus((ticks * 1000 / CLOCK_TICKS_PER_SECOND).milliseconds)
    }

    private fun allPids(): List<Int> = try {
        procRoot.listDirectoryEntries().mapNotNull { it.name.toIntOrNull() }
    } catch (_: IOException) {
        emptyList()
    }

    private fun descendants(pid: Int): List<Int> {
        val out = mutableListOf<Int>()
        val queue = ArrayDeque(listOf(pid))
        while (queue.isNotEmpty()) {
            val children = children(queue.removeFirst())
            out += children
            queue += children
        }
        return out
    }

    private fun children(pid: Int): List<Int> {
        val tasks = try {
            procRoot.resolve(pid.toString()).resolve("task").listDirectoryEntries()
        } catch (_: IOException) {
            return emptyList()
        }
        return tasks.flatMap { task ->
            readOrNull(task.resolve("children"))?.let { String(it, Charsets.ISO_8859_1).trim().split(Regex("\\s+")).mapNotNull(String::toIntOrNull) }.orEmpty()
        }
    }

    private fun steamPid(): Int? = readOrNull(home.resolve(".steam/steam.pid"))?.let { String(it, Charsets.ISO_8859_1).trim().toIntOrNull() }?.takeIf { it > 0 }
}
