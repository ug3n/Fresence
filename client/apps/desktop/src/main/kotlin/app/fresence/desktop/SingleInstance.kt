package app.fresence.desktop

import app.fresence.client.runtime.Logger
import app.fresence.desktop.api.API_CONSENT_REQUEST
import app.fresence.desktop.api.ApiConsent
import app.fresence.desktop.os.osCapabilities
import app.fresence.model.AccountEditing
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import app.fresence.model.toWire
import app.fresence.ui.app.incomingLinkOf
import app.fresence.ui.model.IncognitoChoice
import fresence.content.v1.Incognito
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import java.io.Closeable
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

enum class LaunchRequest(val flag: String?, val opensWindow: Boolean = true) {
    OPEN(null),
    EDIT_CARD("--edit-card"),
    TRAY("--tray", opensWindow = false),
    INCOGNITO_HOUR("--incognito-hour", opensWindow = false),
    INCOGNITO("--incognito", opensWindow = false),
    INCOGNITO_OFF("--incognito-off", opensWindow = false),
    QUIT("--quit", opensWindow = false),
    ;

    val action: String get() = name.lowercase()

    companion object {
        fun of(args: Array<String>): LaunchRequest = entries.firstOrNull { it.flag != null && it.flag in args } ?: OPEN
    }
}

data class Launch(val request: LaunchRequest, val offer: String? = null) {
    val opensWindow: Boolean get() = request.opensWindow || offer != null

    fun encode(): String = if (offer == null) request.name else "${request.name} $offer"

    companion object {
        fun of(args: Array<String>): Launch = Launch(
            LaunchRequest.of(args),
            args.firstOrNull { arg -> incomingLinkOf(arg) != null }?.trim(),
        )

        fun afterReplaced(args: Array<String>): Launch {
            awaitReplaced(args)
            return of(args)
        }

        fun decode(line: String): Launch? {
            val name = line.substringBefore(' ')
            val request = LaunchRequest.entries.firstOrNull { it.name == name } ?: return null
            val offer = line.substringAfter(' ', "").takeIf { it.isNotEmpty() }
            return Launch(request, offer)
        }
    }
}

private val INCOGNITO_CHOICES = mapOf(
    LaunchRequest.INCOGNITO_HOUR to IncognitoChoice.HOUR,
    LaunchRequest.INCOGNITO to IncognitoChoice.UNTIL_TURNED_OFF,
)

internal suspend fun AccountEditing.performIncognitoRequest(request: LaunchRequest, clock: Clock = Clock.System, log: Logger = ProcessLog) {
    if (request != LaunchRequest.INCOGNITO_OFF && request !in INCOGNITO_CHOICES) return
    val me = model.first { it.session != SessionState.Starting }.me ?: return
    val incognito = INCOGNITO_CHOICES[request]?.let { Incognito(until = it.until(clock.now(), TimeZone.currentSystemDefault())?.toWire()) }
    if (incognito == null && me.incognito == null) return
    try {
        editAccount(null) { it.copy(incognito = incognito) }
    } catch (e: ClientError) {
        log.warn("incognito_toggle_failed", cause = e)
    }
}

internal fun instanceSocketPath(app: String): Path = osCapabilities.dirs.launchSocket(app, System::getenv)

internal fun instanceLockPath(app: String): Path = stateDir(app).resolve("desktop.lock")

private val HANDOVER_PATIENCE = 10.seconds
private val HANDOVER_POLL = 50.milliseconds

// Never released by the app: the data folder stays in use after close(), and the OS frees the lock of a process that ended.
private val heldLocks = CopyOnWriteArrayList<FileLock>()

private const val AFTER_EXIT_OPTION = "--after="
private val EXIT_PATIENCE = 30.seconds

internal fun afterExitArg(pid: Long): String = "$AFTER_EXIT_OPTION$pid"

// A restarted app waits for the one it replaces, which would otherwise take its launch and leave no app running.
internal fun awaitReplaced(args: Array<String>, patience: Duration = EXIT_PATIENCE) {
    val pid = args.firstNotNullOfOrNull { it.removePrefix(AFTER_EXIT_OPTION).takeIf { rest -> rest != it }?.toLongOrNull() } ?: return
    val replaced = ProcessHandle.of(pid).orElse(null) ?: return
    try {
        replaced.onExit().get(patience.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
        ProcessLog.warn("desktop_restart_predecessor_alive", "pid" to pid)
    }
}

internal class LaunchRequests(private val first: Launch) {
    private val received = Channel<Launch>(Channel.UNLIMITED).apply { trySend(first) }
    val launches: ReceiveChannel<Launch> = received
    val consent = ApiConsent()

    fun claim(lock: Path, socket: Path): SingleInstance? = SingleInstance.claim(lock, socket, first, onConsentRequest = consent::take) {
        ProcessLog.info("desktop_launch_request", "action" to it.request.action)
        received.trySend(it)
    }

    fun editCard() {
        received.trySend(Launch(LaunchRequest.EDIT_CARD))
    }
}

internal class SingleInstance private constructor(private val server: Result<ServerSocketChannel>, private val path: Path) : Closeable {
    // Not logged by claim(): it runs before the log file is set up.
    fun logSocketFailure(log: Logger) {
        server.onFailure { log.warn("desktop_launch_socket_failed", "bytes" to path.toString().toByteArray().size, cause = it) }
    }

    @Synchronized
    override fun close() {
        // A later instance may own the path by now.
        val open = server.getOrNull()?.takeIf { it.isOpen } ?: return
        open.close()
        Files.deleteIfExists(path)
    }

    companion object {
        private const val MAX_LAUNCH_BYTES = 16 * 1024

        fun forward(path: Path, launch: Launch): Boolean = try {
            SocketChannel.open(UnixDomainSocketAddress.of(path)).use { channel ->
                channel.write(ByteBuffer.wrap("${launch.encode()}\n".toByteArray(StandardCharsets.UTF_8)))
            }
            true
        } catch (_: IOException) {
            false
        }

        // Null when this process has to exit: the running app took the launch, never answered, or there is none to quit.
        fun claim(
            lock: Path,
            socket: Path,
            launch: Launch,
            time: TimeSource = TimeSource.Monotonic,
            pause: () -> Unit = { Thread.sleep(HANDOVER_POLL.inWholeMilliseconds) },
            acquire: (FileChannel) -> FileLock? = FileChannel::tryLock,
            onConsentRequest: (SocketChannel) -> Unit = SocketChannel::close,
            onLaunch: (Launch) -> Unit,
        ): SingleInstance? {
            val started = time.markNow()
            while (!forward(socket, launch)) {
                val held = try {
                    tryLock(lock, acquire)
                } catch (e: IOException) {
                    // A file system without locks: two launches at one instant are rarer than an app that never starts.
                    ProcessLog.warn("desktop_lock_unavailable", cause = e)
                    return if (launch.request == LaunchRequest.QUIT) null else listen(socket, onConsentRequest, onLaunch)
                }
                if (held != null) {
                    if (launch.request == LaunchRequest.QUIT) {
                        held.channel().close()
                        return null
                    }
                    heldLocks.add(held)
                    return listen(socket, onConsentRequest, onLaunch)
                }
                if (started.elapsedNow() >= HANDOVER_PATIENCE) {
                    ProcessLog.warn("desktop_launch_unanswered", "action" to launch.request.action)
                    break
                }
                pause()
            }
            return null
        }

        private fun tryLock(path: Path, acquire: (FileChannel) -> FileLock?): FileLock? {
            Files.createDirectories(path.parent)
            val channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try {
                acquire(channel)
            } catch (_: OverlappingFileLockException) {
                null
            } catch (e: IOException) {
                channel.close()
                throw e
            }
            if (lock == null) channel.close()
            return lock
        }

        private fun listen(path: Path, onConsentRequest: (SocketChannel) -> Unit, onLaunch: (Launch) -> Unit): SingleInstance {
            val server = try {
                bind(path)
            } catch (e: IOException) {
                return SingleInstance(Result.failure(e), path)
            }
            thread(isDaemon = true, name = "single-instance") {
                while (server.isOpen) {
                    val channel = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    val line = try {
                        readLine(channel)
                    } catch (_: IOException) {
                        ""
                    }
                    if (line == API_CONSENT_REQUEST) {
                        onConsentRequest(channel)
                        continue
                    }
                    channel.close()
                    Launch.decode(line)?.let(onLaunch)
                }
            }
            val instance = SingleInstance(Result.success(server), path)
            // `fresence` reads an API connection that drops while this socket accepts as the API turned off,
            // and at a signal the kernel closes the API connections first.
            Runtime.getRuntime().addShutdownHook(thread(start = false) { instance.close() })
            return instance
        }

        private fun bind(path: Path): ServerSocketChannel {
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                Files.createDirectories(path.parent)
                Files.deleteIfExists(path)
                return server.bind(UnixDomainSocketAddress.of(path))
            } catch (e: IOException) {
                server.close()
                throw e
            }
        }

        private fun readLine(channel: SocketChannel): String {
            val buffer = ByteBuffer.allocate(MAX_LAUNCH_BYTES)
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                if (buffer.position() > 0 && buffer.get(buffer.position() - 1) == '\n'.code.toByte()) break
            }
            return String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8).trim()
        }
    }
}
