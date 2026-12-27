package app.fresence.desktop.api

import app.fresence.client.runtime.Logger
import app.fresence.protocol.ApiErrorCode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

private const val MAX_REQUEST_BYTES = 16 * 1024
private const val READ_CHUNK = 4 * 1024
private const val MAX_BLOCKED_THREADS = 128
private val OFF_TIMEOUT = 1.seconds

private fun ownerUid(path: Path): Any = Files.getAttribute(path, "unix:uid")

internal fun processUid(): Any = ownerUid(Path.of("/proc/self"))

internal fun claimPrivateDir(dir: Path, uid: Any): Boolean {
    try {
        Files.createDirectory(dir)
    } catch (_: FileAlreadyExistsException) {
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false
    }
    if (ownerUid(dir) != uid) return false
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
    return true
}

// Null without a runtime directory of this user: the temp directory another user can prepare is no fallback.
internal fun apiSocketPath(app: String, runtimeDir: String? = System.getenv("XDG_RUNTIME_DIR"), uid: () -> Any = ::processUid): Path? = try {
    val runtime = runtimeDir?.takeIf { it.isNotBlank() }?.let(Path::of)?.takeIf { ownerUid(it) == uid() }
    runtime?.resolve(app)?.takeIf { claimPrivateDir(it, uid()) }?.resolve("api.sock")
} catch (_: IOException) {
    null
} catch (_: UnsupportedOperationException) {
    null
}

// The socket exists while the switch is on; turning it off cancels every connection. A connection ended by that, or
// while the account is dropped, is told "off" first.
internal suspend fun serveLocalApi(
    switch: Flow<Boolean>,
    path: () -> Path?,
    requests: ApiRequests,
    log: Logger,
    onOn: () -> Unit = {},
    dropped: () -> Boolean = { false },
    io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(MAX_BLOCKED_THREADS),
) {
    var wanted = false
    switch.distinctUntilChanged().onEach { wanted = it }.collectLatest { on ->
        if (!on) return@collectLatest runInterruptible(io) { requests.switchedOff() }
        runInterruptible(io) { onOn() }
        val socket = runInterruptible(io) { path() }
        if (socket == null) {
            log.warn("local_api_unavailable", "reason" to "no_runtime_directory")
            return@collectLatest
        }
        try {
            listen(socket, requests, io) { !wanted || dropped() }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            log.warn("local_api_failed", cause = e)
        }
    }
}

private suspend fun listen(path: Path, requests: ApiRequests, io: CoroutineDispatcher, sayOff: () -> Boolean) {
    Files.deleteIfExists(path)
    val open = ConcurrentHashMap.newKeySet<Connection>()
    // Not children of the listener: its cancellation would close them before they are told why.
    val connections = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
    try {
        ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
            server.bind(UnixDomainSocketAddress.of(path))
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            while (true) {
                val connection = Connection(runInterruptible(io) { server.accept() }, io)
                open += connection
                connections.launch(io) { serve(connection, requests, io) }.invokeOnCompletion { open -= connection }
            }
        }
    } finally {
        Files.deleteIfExists(path)
        withContext(NonCancellable) {
            if (sayOff()) coroutineScope { open.forEach { launch { it.closeAsOff() } } }
            connections.coroutineContext.job.cancelAndJoin()
        }
    }
}

private suspend fun serve(connection: Connection, requests: ApiRequests, io: CoroutineDispatcher) {
    connection.channel.use { client ->
        try {
            val lines = RequestLines(client)
            while (true) {
                val line = runInterruptible(io) { lines.next() } ?: return
                if (line === RequestLine.TooLong) {
                    connection.send(errorLine(ApiErrorCode.TOO_LONG, "a request line is at most $MAX_REQUEST_BYTES bytes"))
                    return
                }
                when (val answer = requests.answer((line as RequestLine.Text).value)) {
                    is ApiAnswer.Line -> connection.send(answer.json)
                    is ApiAnswer.Watch -> requests.watched(answer.read).collect { connection.send(it) }
                }
            }
        } catch (_: IOException) {
            return
        }
    }
}

private class Connection(val channel: SocketChannel, private val io: CoroutineDispatcher) {
    private val writing = Mutex()

    suspend fun send(line: String) = writing.withLock { write(line) }

    // The lock is held over the close, so no line follows this one. A client that stopped reading is not waited for.
    suspend fun closeAsOff() {
        withTimeoutOrNull(OFF_TIMEOUT) {
            writing.withLock {
                try {
                    write(errorLine(ApiErrorCode.OFF, "the local API is off"))
                    channel.close()
                } catch (_: IOException) {
                    return@withLock
                }
            }
        }
    }

    private suspend fun write(line: String) = runInterruptible(io) {
        val bytes = ByteBuffer.wrap("$line\n".toByteArray())
        while (bytes.hasRemaining()) channel.write(bytes)
    }
}

private sealed interface RequestLine {
    data class Text(val value: String) : RequestLine

    data object TooLong : RequestLine
}

private class RequestLines(private val channel: SocketChannel) {
    private val chunk = ByteBuffer.allocate(READ_CHUNK).limit(0)
    private val line = ByteArrayOutputStream()

    fun next(): RequestLine? {
        while (true) {
            while (chunk.hasRemaining()) {
                val byte = chunk.get()
                if (byte == '\n'.code.toByte()) return take()
                if (line.size() == MAX_REQUEST_BYTES) return RequestLine.TooLong
                line.write(byte.toInt())
            }
            chunk.clear()
            val read = channel.read(chunk)
            chunk.flip()
            if (read < 0) return if (line.size() == 0) null else take()
        }
    }

    private fun take(): RequestLine = RequestLine.Text(line.toString(Charsets.UTF_8)).also { line.reset() }
}
