package app.fresence.desktop

import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Logger
import app.fresence.desktop.os.osCapabilities
import app.fresence.protocol.HelperApp
import app.fresence.protocol.HelperEvent
import app.fresence.protocol.HelperEventEvent
import app.fresence.protocol.HelperParams
import app.fresence.protocol.HelperReply
import app.fresence.protocol.HelperRequest
import app.fresence.protocol.HelperRequestMethod
import app.fresence.protocol.HelperResult
import app.fresence.protocol.ProtocolJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val HELPER_CALL_TIMEOUT = 1.minutes
private val HELPER_START_WAIT = 5.seconds
private val RESTART_INITIAL_BACKOFF = 500.milliseconds
private val RESTART_MAX_BACKOFF = 30.seconds
private const val DBG_TERMINATE_PROCESS = 0x40010004
private const val HELPER_EVENT_KEY = "event"

internal fun Logger.helperExited(code: Int) {
    if (code == DBG_TERMINATE_PROCESS) info("helper_terminated_by_system", "code" to code) else error("helper_exited", "code" to code)
}

internal fun interface HelperBinary {
    fun command(override: String?, resourcesDir: String?): List<String>
}

internal fun helperCommand(
    override: String? = System.getProperty("fresence.helper"),
    resourcesDir: String? = System.getProperty("compose.application.resources.dir"),
    binary: HelperBinary? = osCapabilities.helper,
): List<String>? = binary?.command(override, resourcesDir)

private val HELPER_EXIT_WAIT = 5.seconds
private const val STUCK_EXIT_CODE = -1

private fun Process.exitCodeWithin(wait: Duration): Int {
    if (!waitFor(wait.inWholeMilliseconds, TimeUnit.MILLISECONDS)) killTree(this)
    return if (isAlive) STUCK_EXIT_CODE else exitValue()
}

internal fun interface AppsSource {
    suspend fun installed(icons: Boolean): List<HelperApp>
}

internal class Helper(
    private val command: List<String>,
    private val log: Logger,
    private val callTimeout: Duration = HELPER_CALL_TIMEOUT,
    private val restartBackoff: Duration = RESTART_INITIAL_BACKOFF,
    private val exitWait: Duration = HELPER_EXIT_WAIT,
) : AppsSource,
    Closeable {
    private val running = MutableStateFlow<HelperProcess?>(null)
    private val nextId = AtomicLong()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val mediaChanges: Flow<Unit> = changes.asSharedFlow()

    @Volatile private var job: Job? = null

    internal val pid: Long? get() = running.value?.process?.pid()

    fun start(scope: CoroutineScope) {
        job = scope.launch(Dispatchers.IO) { superviseChild() }
    }

    suspend fun mediaSessions(): HelperResult = call(HelperRequestMethod.MEDIA_SESSIONS, null)

    override suspend fun installed(icons: Boolean): List<HelperApp> = call(HelperRequestMethod.INSTALLED_APPS, HelperParams(icons = icons)).apps.orEmpty()

    override fun close() {
        job?.cancel()
        running.value?.process?.destroy()
    }

    private suspend fun call(method: HelperRequestMethod, params: HelperParams?): HelperResult {
        val child = withTimeoutOrNull(HELPER_START_WAIT) { running.filterNotNull().first() }
            ?: throw IOException("helper is not running")
        val reply = child.call(HelperRequest(nextId.incrementAndGet(), method, params), callTimeout)
        reply.error?.let { throw IOException("helper $method: ${it.message ?: it.name.name}") }
        return reply.result ?: throw IOException("helper $method: reply missing result")
    }

    private suspend fun superviseChild() {
        val backoff = Backoff(restartBackoff, RESTART_MAX_BACKOFF, jitter = false)
        while (true) {
            val startedAt = TimeSource.Monotonic.markNow()
            val process = try {
                ProcessBuilder(command).start()
            } catch (e: IOException) {
                log.warn("helper_start_failed", "command" to command.first(), cause = e)
                null
            }
            if (process != null) {
                log.helperExited(serve(process))
                if (startedAt.elapsedNow() > RESTART_MAX_BACKOFF) backoff.reset()
            }
            delay(backoff.next())
        }
    }

    private suspend fun serve(process: Process): Int = coroutineScope {
        launch { process.errorStream.forEachLineUntilClosed(System.err::println) }
        val child = HelperProcess(process, log) { if (it.event == HelperEventEvent.MEDIA_CHANGED) changes.tryEmit(Unit) }
        running.value = child
        try {
            child.readReplies()
        } finally {
            running.value = null
        }
        process.exitCodeWithin(exitWait)
    }
}

private class HelperProcess(val process: Process, private val log: Logger, private val onEvent: (HelperEvent) -> Unit) {
    private val writer = process.outputStream.bufferedWriter()
    private val writes = Mutex()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<HelperReply>>()

    suspend fun call(request: HelperRequest, timeout: Duration): HelperReply {
        val reply = CompletableDeferred<HelperReply>()
        pending[request.id] = reply
        try {
            try {
                writes.withLock {
                    withContext(Dispatchers.IO) {
                        writer.write(ProtocolJson.encodeToString(request) + "\n")
                        writer.flush()
                    }
                }
            } catch (e: IOException) {
                throw IOException("helper is not running", e)
            }
            return withTimeoutOrNull(timeout) { reply.await() } ?: run {
                process.destroy()
                throw IOException("helper ${request.method}: no reply within $timeout")
            }
        } finally {
            pending.remove(request.id)
        }
    }

    private fun reply(message: JsonObject) {
        val reply = ProtocolJson.decodeFromJsonElement<HelperReply>(message)
        pending.remove(reply.id)?.complete(reply)
    }

    fun readReplies() {
        process.inputStream.forEachLineUntilClosed { line ->
            try {
                val message = ProtocolJson.parseToJsonElement(line).jsonObject
                if (HELPER_EVENT_KEY in message) onEvent(ProtocolJson.decodeFromJsonElement<HelperEvent>(message)) else reply(message)
            } catch (e: IllegalArgumentException) {
                log.error("helper_reply_invalid", cause = e)
            }
        }
        val exited = IOException("helper exited")
        pending.values.forEach { it.completeExceptionally(exited) }
    }
}

// The JDK closes a child's pipes when it exits or is destroyed, under a reader still blocked on them.
private fun InputStream.forEachLineUntilClosed(action: (String) -> Unit) {
    try {
        bufferedReader().forEachLine(action)
    } catch (_: IOException) {
    }
}
