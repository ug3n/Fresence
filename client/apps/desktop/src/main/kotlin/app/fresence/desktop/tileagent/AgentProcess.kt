package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.desktop.JPACKAGE_LAUNCHER_ENV
import app.fresence.desktop.killTree
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.writeLines
import kotlin.io.path.writeText
import kotlin.math.absoluteValue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaDuration

private const val MAX_SAID_CHARS = 4000
private const val CUT = "..."
private val LAST_WORDS = 1.seconds
private const val SAME_START_MS = 2000L
private val OWNER_ONLY = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
private val TERMINAL_CODES = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")

/** The end of what a program printed, with its errors or without, and without the secret it was given. */
internal class LastWords(private val secret: String? = null, val withErrors: Boolean = true, private val said: ((line: String) -> String?)? = null) {
    private val held = StringBuilder()
    private val line = StringBuilder()
    private var cut = false

    @Synchronized
    fun add(text: String) {
        if (said == null) return hold(text)
        line.append(text)
        var end = line.indexOf("\n")
        while (end >= 0) {
            said(line.substring(0, end))?.let { hold(it + "\n") }
            line.delete(0, end + 1)
            end = line.indexOf("\n")
        }
    }

    private fun hold(text: String) {
        held.append(text)
        val over = held.length - MAX_SAID_CHARS - secret.orEmpty().length
        if (over > 0) {
            held.delete(0, over)
            cut = true
        }
    }

    /** What the cut left at the front may be the rest of a secret, so as much as one secret goes too. */
    @Synchronized
    fun text(): String {
        val printed = held.toString() + said?.invoke(line.toString()).orEmpty()
        val whole = if (secret == null) printed else printed.replace(secret, CUT).drop(if (cut) secret.length else 0)
        return whole.replace(TERMINAL_CODES, "").trim()
    }
}

/** One agent program at work, with everything it starts. */
internal class AgentProcess private constructor(private val process: Process, private val words: LastWords) {
    private val reader = thread(isDaemon = true, name = "tile-agent-output") { read() }

    /** A child whose parent has exited is no longer a descendant, so all that were ever seen are kept. */
    private val seen = ConcurrentHashMap.newKeySet<ProcessHandle>()

    val handle: ProcessHandle get() = process.toHandle()

    fun isAlive(): Boolean {
        process.descendants().forEach(seen::add)
        return process.isAlive
    }

    /** Null while it works. */
    fun exitCode(): Int? = if (process.isAlive) null else process.exitValue()

    fun kill() {
        isAlive()
        killTree(process)
        seen.forEach(::killTree)
        reader.join(LAST_WORDS.toJavaDuration())
    }

    private fun read() {
        val text = CharArray(DEFAULT_BUFFER_SIZE)
        try {
            process.inputStream.reader().use { output ->
                while (true) {
                    val length = output.read(text)
                    if (length < 0) return
                    words.add(String(text, 0, length))
                }
            }
        } catch (_: IOException) {
            return
        }
    }

    companion object {
        /** The secret goes only into the environment and `prompt` only into stdin, which is then closed: nobody is there to answer a question. */
        fun start(command: List<String>, environment: Map<String, String>, directory: Path, prompt: String, words: LastWords): AgentProcess {
            val builder = ProcessBuilder(command).directory(directory.toFile())
            if (words.withErrors) builder.redirectErrorStream(true) else builder.redirectError(ProcessBuilder.Redirect.DISCARD)
            builder.environment().apply {
                remove(JPACKAGE_LAUNCHER_ENV)
                val path = keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
                // An npm install is a script that looks for the node beside it.
                this[path] = listOfNotNull(Path.of(command.first()).parent?.toString(), this[path]).joinToString(File.pathSeparator)
                put("NO_COLOR", "1")
                putAll(environment)
            }
            val process = builder.start()
            val agent = AgentProcess(process, words)
            try {
                process.outputStream.use { it.write(prompt.encodeToByteArray()) }
            } catch (_: IOException) {
                return agent
            }
            return agent
        }
    }
}

/** Held by the one agent the app runs at a time, for a tile or for a shell. */
internal class AgentTurn {
    private val taken = AtomicBoolean()

    fun take(): Boolean = taken.compareAndSet(false, true)

    fun give() = taken.set(false)
}

/** What an app that was killed leaves of its run: which process to stop and which wish to give back. */
internal class RunFiles(private val directory: Path, private val log: Logger) {
    class Left(val tile: String, private val pid: Long, private val startedAt: Long) {
        fun kill() {
            val process = ProcessHandle.of(pid).orElse(null) ?: return
            val started = process.info().startInstant().orElse(null)?.toEpochMilli() ?: return
            if ((started - startedAt).absoluteValue < SAME_START_MS) killTree(process)
        }
    }

    /** A tile run that has not ended by itself or by the user. It lies beside the folder, which every end empties. */
    class Cut(val tile: String, val agent: String, val madeAt: Instant?)

    /** A run of this computer whose request was left at the person: an answer on any device starts the next one. */
    class Waiting(val tile: String, val agent: String, val madeAt: Instant?)

    private val note = directory.resolve("process")
    private val cutNote = directory.resolveSibling("${directory.fileName}-cut")
    private val waitingNote = directory.resolveSibling("${directory.fileName}-waiting")
    val work: Path = directory.resolve("work")

    /** A home that holds a sign-in stays behind, so a later run takes a path of its own. */
    var settings: Path = directory.resolve(RUN_HOME)
        private set

    fun prepare() {
        clear()
        work.createDirectories()
        settings = generateSequence(1) { it + 1 }.map { directory.resolve(if (it == 1) RUN_HOME else "$RUN_HOME-$it") }.first { !it.exists() }
        settings.createDirectories()
    }

    fun write(files: Map<String, String>) = files.forEach { (path, text) ->
        val file = work.resolve(path)
        file.parent.createDirectories()
        if ("posix" in file.fileSystem.supportedFileAttributeViews()) file.createFile(OWNER_ONLY) else file.createFile()
        file.writeText(text)
    }

    fun keep(tile: String, process: ProcessHandle) {
        val started = process.info().startInstant().orElse(null)?.toEpochMilli() ?: 0
        note.writeLines(listOf(tile, process.pid().toString(), started.toString()))
    }

    fun left(): Left? {
        if (!note.exists()) return null
        val (tile, pid, started) = note.readLines().takeIf { it.size == 3 } ?: return null
        return Left(tile, pid.toLongOrNull() ?: return null, started.toLongOrNull() ?: return null)
    }

    fun cutBy(tile: String, agent: String, madeAt: Instant?) {
        cutNote.writeLines(listOf(tile, agent, madeAt?.toString().orEmpty()))
    }

    fun cut(): Cut? {
        if (!cutNote.exists()) return null
        val (tile, agent, madeAt) = cutNote.readLines().takeIf { it.size == 3 } ?: return null
        return Cut(tile, agent, Instant.parseOrNull(madeAt))
    }

    fun forgetCut() {
        cutNote.deleteIfExists()
    }

    fun waiting(): List<Waiting> {
        if (!waitingNote.exists()) return emptyList()
        return waitingNote.readLines().mapNotNull { line ->
            val (tile, agent, madeAt) = line.split('\t').takeIf { it.size == 3 } ?: return@mapNotNull null
            Waiting(tile, agent, Instant.parseOrNull(madeAt))
        }
    }

    fun keepWaiting(runs: List<Waiting>) {
        if (runs.isEmpty()) {
            waitingNote.deleteIfExists()
        } else {
            waitingNote.parent.createDirectories()
            waitingNote.writeLines(runs.map { "${it.tile}\t${it.agent}\t${it.madeAt?.toString().orEmpty()}" })
        }
    }

    fun clear() = deleteRunFolder(directory, log)

    /** What the agent was given and wrote, without the note of the run. */
    fun clearAgent() {
        deleteUnlessSignIn(work, log)
        deleteUnlessSignIn(settings, log)
    }
}
