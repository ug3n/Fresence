package app.fresence.client

import app.fresence.client.crypto.PackBox
import app.fresence.client.crypto.hkdfSha256
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.SystemClock
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.JoinResult
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.parseInviteLink
import app.fresence.model.stickerStacks
import fresence.catalog.v1.PackServiceClient
import fresence.catalog.v1.PutPackRequest
import fresence.content.v1.Ink
import fresence.content.v1.Pack
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

private const val PACK_NONCE_LABEL = "fresence/pack/nonce/v1"
private const val FAST_PACE = 100.0
private const val FAILURE_TEXT_LIMIT = 600
private const val PROBLEM_LINE_LIMIT = 400
private const val SHORT_ID = 8

val AWAIT_CEILING = 90.seconds
val SCENARIO_CEILING = 5.minutes

val TestEpoch: Instant = Instant.fromEpochSeconds(1_800_000_000)

class TestClock(private val scheduler: TestCoroutineScheduler) : CoreClock {
    override fun now(): Instant = TestEpoch + scheduler.currentTime.milliseconds

    override fun monotonic(): Duration = scheduler.currentTime.milliseconds
}

class TestPace(private val rate: Double = FAST_PACE) : Pace {
    private class Run(val at: Duration, val since: TimeSource.Monotonic.ValueTimeMark?)

    private val run = MutableStateFlow(Run(Duration.ZERO, TimeSource.Monotonic.markNow()))

    override fun now(): Duration = run.value.virtualNow()

    fun hold() = run.update { Run(it.virtualNow(), null) }

    fun release() = run.update { if (it.since == null) Run(it.at, TimeSource.Monotonic.markNow()) else it }

    suspend fun <T> held(block: suspend () -> T): T {
        hold()
        try {
            return block()
        } finally {
            release()
        }
    }

    fun advance(by: Duration) = run.update { Run(it.virtualNow() + by, it.since?.let { TimeSource.Monotonic.markNow() }) }

    override suspend fun <T> race(wait: Duration, block: suspend () -> T): T? = coroutineScope {
        val end = now() + wait
        val result = async { block() }
        val timer = async { passUntil(end) }
        select {
            result.onAwait { it }
            timer.onAwait { null }
        }.also { coroutineContext.cancelChildren() }
    }

    private fun Run.virtualNow(): Duration = at + (since?.elapsedNow()?.times(rate) ?: Duration.ZERO)

    private suspend fun passUntil(end: Duration) {
        while (true) {
            val state = run.value
            val left = end - state.virtualNow()
            if (left <= Duration.ZERO) return
            if (state.since == null) {
                run.first { it !== state }
            } else {
                withTimeoutOrNull(left / rate) { run.first { it !== state } }
            }
        }
    }
}

// The wall clock of a built device moved by `by`; the monotonic clock keeps running, so server time stays true.
class WallJumpClock : CoreClock {
    @Volatile
    var by: Duration = Duration.ZERO

    override fun now(): Instant = SystemClock.now() + by

    // Moves the monotonic clock, and server time with it until the next answer of the server.
    @Volatile
    var ahead: Duration = Duration.ZERO

    override fun monotonic(): Duration = SystemClock.monotonic() + ahead
}

class RecordingLogger : Logger {
    private val recorded = MutableStateFlow<List<Triple<String, Map<String, Any?>, Throwable?>>>(emptyList())

    val events: List<String> get() = recorded.value.map { it.first }

    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("debug:$event", fields, cause)

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("info:$event", fields, cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("warn:$event", fields, cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record("error:$event", fields, cause)

    fun fields(key: String): List<Map<String, Any?>> = recorded.value.filter { it.first == key }.map { it.second }

    fun causes(key: String): List<Throwable?> = recorded.value.filter { it.first == key }.map { it.third }

    fun problems(): List<String> = recorded.value.filter { it.first.startsWith("warn:") || it.first.startsWith("error:") }
        .map { (key, fields, cause) ->
            val causes = generateSequence(cause) { it.cause }.joinToString("") { " <- $it" }
            "$key $fields$causes".take(PROBLEM_LINE_LIMIT)
        }

    suspend fun awaitCount(count: Int, vararg keys: String, timeout: Duration = AWAIT_CEILING) {
        withContext(Dispatchers.Default) { withTimeout(timeout) { recorded.first { all -> all.count { it.first in keys } >= count } } }
    }

    private fun record(key: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) {
        requireNoThrowableFields(key, fields)
        recorded.update { it + Triple(key, fields.toMap(), cause) }
    }
}

fun TestScope.testEnv(log: Logger = RecordingLogger()): CoreEnv {
    val dispatcher = testDispatcher()
    return CoreEnv(
        scope = backgroundScope + dispatcher,
        dispatchers = CoreDispatchers.of(dispatcher),
        clock = TestClock(testScheduler),
        log = log,
    )
}

fun memoryDir(prefix: String): File {
    val root = System.getProperty("fresence.test.memory-dir") ?: System.getProperty("java.io.tmpdir")
    return Files.createTempDirectory(Path.of(root), prefix).toFile()
}

fun tempDir(): File = memoryDir("fresence-client")

fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

class TestHome(val dir: File = tempDir(), val key: SecretKey = aesKey()) {
    val mediaDir: File get() = File(dir, "media")
}

// A device that was killed or restarted keeps its home, so its lives read as one log.
fun List<TestDevice>.problems(last: Int = 20): String = groupBy { it.home }.values.joinToString("\n") { lives ->
    val problems = lives.flatMap { it.log.problems() }.takeLast(last)
    val tail = lives.last().log.events.takeLast(10)
    "${lives.last().name} warn/error:\n${problems.joinToString("\n")}\n${lives.last().name} last events: $tail"
}

class TestDevice(val name: String, val core: Core, val log: RecordingLogger, internal val scope: CoroutineScope, val home: TestHome) : Agent by core {
    val identity get() = core.identity
    val rooms get() = core.rooms
    val delivery get() = core.delivery
    var running = true
        private set

    suspend fun stickText(room: RoomId, target: AccountId, text: String) {
        val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 100, 400, 150))
        core.stick(room, target, Sticker(paper = Paper.PAPER_YELLOW, items = listOf(item)))
    }

    suspend fun publishPack(pack: Pack): String {
        val plaintext = Pack.ADAPTER.encode(pack)
        val box = PackBox.of(plaintext)
        val nonces = RandomSource { size -> hkdfSha256(box.secret.toByteArray(), PACK_NONCE_LABEL, size) }
        val request = PutPackRequest(pack_id = box.id, ciphertext = box.seal(nonces, plaintext).toByteString())
        core.session.call { core.grpc.create(PackServiceClient::class).PutPack().execute(request) }
        return box.code
    }

    suspend fun joinAccountOf(existing: Agent) {
        existing.addDevice(showDeviceCode())
        awaitModel(30.seconds) { it.me != null && it.session == SessionState.Online }
    }

    suspend fun stop() {
        running = false
        core.close()
        scope.cancel()
    }

    // What Android does to a process: everything stops where it is, no close() and no flush.
    suspend fun kill() {
        running = false
        scope.cancel()
        withTimeoutOrNull(5.seconds) { scope.coroutineContext[Job]?.join() }
    }
}

private val codeScreens = CoroutineScope(SupervisorJob() + Dispatchers.Default)

// Shows a code and leaves its screen open: the pairing lives until the device stops or, behind a wrapper, until it ends.
suspend fun Agent.showDeviceCode(): String {
    val code = CompletableDeferred<String>()
    ((this as? TestDevice)?.scope ?: codeScreens).launch {
        runCatching { newDeviceCode().collect(code::complete) }.onFailure(code::completeExceptionally)
    }
    return code.await()
}

suspend fun Agent.awaitModel(timeout: Duration = AWAIT_CEILING, predicate: (AppModel) -> Boolean): AppModel = awaitModel("", timeout, predicate)

suspend fun Agent.awaitModel(what: String, timeout: Duration = AWAIT_CEILING, predicate: (AppModel) -> Boolean): AppModel =
    model.awaitWhere(timeout, what, AppModel::summary, predicate)

private val PASS_PERIOD = 500.milliseconds

suspend fun <T> Agent.awaitPasses(timeout: Duration = 30.seconds, pass: suspend () -> Unit, probe: suspend () -> T, done: (T) -> Boolean): T {
    val start = TimeSource.Monotonic.markNow()
    while (true) {
        pass()
        val seen = probe()
        if (done(seen) || start.elapsedNow() > timeout) return seen
        withTimeoutOrNull(PASS_PERIOD) { model.drop(1).first() }
    }
}

// A join by Welcome is two commits, the host's Add and then the newcomer's path update; `before` is the epoch without either.
suspend fun TestDevice.awaitWelcomeCommits(guest: TestDevice, group: ByteArray, before: ULong) {
    val landed = before + 2uL to before + 2uL
    val seen = awaitPasses(
        pass = { core.rooms.refresh() },
        probe = { identity.crypto.epoch(group) to guest.identity.crypto.epoch(group) },
        done = { it == landed },
    )
    check(seen == landed) { "epochs of host and guest after a join: $seen, expected $landed" }
}

suspend fun Agent.joinAndWait(link: String): JoinResult = join(link).also {
    val room = RoomId(parseInviteLink(link).group_id)
    awaitModel("the joined room") { m -> m.rooms.any { it.id == room && !it.joining } }
}

suspend fun <T> Flow<T>.awaitWhere(timeout: Duration, what: String, describe: (T) -> String, predicate: (T) -> Boolean): T {
    var last: T? = null
    var seen = false
    val start = TimeSource.Monotonic.markNow()
    try {
        return withContext(Dispatchers.Default) {
            withTimeout(timeout) {
                first {
                    last = it
                    seen = true
                    predicate(it)
                }
            }
        }
    } catch (e: TimeoutCancellationException) {
        @Suppress("UNCHECKED_CAST")
        val state = if (seen) describe(last as T) else "no value emitted"
        val label = if (what.isEmpty()) "" else " for $what"
        throw AssertionError("await$label timed out after ${start.elapsedNow()} (limit $timeout), last value: $state".take(FAILURE_TEXT_LIMIT), e)
    }
}

fun AppModel.summary(): String {
    val items = media.items.entries.joinToString { (room, list) -> "${room.bytes.hex().take(SHORT_ID)}=${list.map { it.ref.id.bytes.hex().take(SHORT_ID) }}" }
    return "session=$session connection=$connection me=${me?.account?.bytes?.hex()?.take(SHORT_ID)} rooms=${rooms.size} items={$items} " +
        "uploads=${media.uploads.map { it.status }} files=${media.files.size} pending=${pending.map { "${it.kind}/${it.state}" }} " +
        "syncedAt=$syncedAt feedSyncedAt=${feedSyncedAt.size}"
}

fun AppModel.stickerTexts(room: RoomId, target: AccountId): List<String> =
    stickerStacks(room)[target]?.let { it.shown + it.waiting }.orEmpty().map { stuck -> stuck.sticker.items.single().text?.text.orEmpty() }

fun scenario(timeout: Duration = SCENARIO_CEILING, block: suspend CoroutineScope.() -> Unit) =
    runTest(timeout = timeout) { withContext(Dispatchers.Default) { block() } }
