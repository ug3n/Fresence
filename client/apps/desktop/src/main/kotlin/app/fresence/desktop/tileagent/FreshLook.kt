package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.TileRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeBytes
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val LOOK_LIMIT = 30.seconds
private val CHECKED_EVERY = 100.milliseconds
private const val PICTURE = "picture.png"
private const val MAX_FLAWS_CHARS = 1500
private val FLAWS = Regex("""\bflaws\W*?:[\s*]*""", RegexOption.IGNORE_CASE)
private val NO_FLAWS = Regex("""(none|nothing|no flaws)\b.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

/** Asks for one look and answers with what bothered, null when there was no look or nothing did. */
internal typealias Looker = suspend (Shown) -> String?

internal class Shown(val request: TileRequest, val card: Boolean, val picture: ByteArray)

internal enum class LookEnd { FOUND, NOTHING, FAILED, LATE }

internal class Look(val end: LookEnd, val bothers: String?, val took: Duration)

private fun Shown.prompt(): String {
    val what = if (card) {
        "a card a person shows to friends, made of tiles, in the light and the dark theme"
    } else {
        "a small tile on a card a person shows to friends: the same tile in several sizes and states, in the light and the dark theme"
    }
    return "Look at $PICTURE, read the file when it is not attached. It shows $what. The person asked for: \"${request.text}\". " +
        "You see it for the first time and know nothing else about it. Answer in at most 90 words, in English, three parts. " +
        "Sees: name the thing drawn, as a stranger would, without guessing from the request. First: what reads first. " +
        "Flaws: up to three things that look generic, careless, crooked, crowded or hard to recognise, each with the place in the picture " +
        "and what is wrong with the form; the worst first. Fewer or none is a good answer: write only what a friend would notice within two seconds. " +
        "Two looks are deliberate, do not name them: a shape cropped by the edge of the tile, and overlapping marks that count things. " +
        "No praise, no code, no advice about features.\n"
}

/** Null when the answer has no such part, empty when nothing bothers. */
internal fun flawsIn(answer: String): String? {
    val said = FLAWS.find(answer)?.let { answer.substring(it.range.last + 1).trim() } ?: return null
    return if (NO_FLAWS.matches(said)) "" else said.take(MAX_FLAWS_CHARS)
}

internal fun fixOnce(what: String, bothers: String, with: String, done: String): String =
    "fix the $what once more. It was shown to somebody who had never seen it, picture only. What bothered them:\n$bothers\n" +
        "Look at the picture yourself. Fix in one round what is true, by a simpler or larger form rather than by more things, " +
        "and leave the rest of the $what and what they are wrong about as it is. Call $with with the fix, then $done. " +
        "When none of it is true, $done."

/** Shows a drawing to a new process of an agent that knows only the picture and the words of the request. */
internal class FreshLook(
    private val log: Logger,
    private val io: CoroutineContext,
    private val limit: Duration = LOOK_LIMIT,
    private val told: (Look) -> Unit = {},
) : AutoCloseable {
    private val requests = ConcurrentHashMap.newKeySet<TileRequest>()
    private val working = ConcurrentHashMap.newKeySet<AgentProcess>()

    @Volatile private var closed = false

    /** True once for a request, whatever comes of its look. */
    fun isFirst(request: TileRequest): Boolean = !closed && requests.add(request)

    suspend fun at(shown: Shown, agent: FoundAgent): String? {
        val began = TimeSource.Monotonic.markNow()
        val launch = agent.program.look ?: return null
        val (end, bothers) = try {
            val answer = withTimeoutOrNull(limit) { withContext(io) { Answer(ask(shown, agent.file, launch)) } }
            val flaws = answer?.text?.let(::flawsIn)
            when {
                answer == null -> LookEnd.LATE to null
                flaws == null -> LookEnd.FAILED to null
                flaws.isEmpty() -> LookEnd.NOTHING to null
                else -> LookEnd.FOUND to flaws
            }
        } catch (e: IOException) {
            log.warn("tile_look_not_started", "agent" to agent.program.id, cause = e)
            LookEnd.FAILED to null
        }
        val took = began.elapsedNow()
        log.info("tile_look_ended", "agent" to agent.program.id, "reason" to end.name, "duration_ms" to took.inWholeMilliseconds)
        told(Look(end, bothers, took))
        return bothers
    }

    override fun close() {
        closed = true
        working.forEach(AgentProcess::kill)
    }

    private class Answer(val text: String?)

    @OptIn(ExperimentalPathApi::class)
    private suspend fun ask(shown: Shown, program: Path, launch: LookLaunch): String? {
        val directory = createTempDirectory("fresence-look")
        try {
            val picture = directory.resolve(PICTURE).apply { writeBytes(shown.picture) }
            val words = LastWords(withErrors = false)
            val command = listOf(program.toString()) + launch.arguments(program, picture)
            val process = AgentProcess.start(command, emptyMap(), directory, shown.prompt(), words)
            working += process
            try {
                while (!closed && process.isAlive()) delay(CHECKED_EVERY)
            } finally {
                process.kill()
                working -= process
            }
            return words.text().takeIf { process.exitCode() == 0 }
        } finally {
            directory.deleteRecursively()
        }
    }
}
