package app.fresence.desktop

import app.fresence.client.runtime.Logger
import app.fresence.model.AccountEditing
import app.fresence.model.ClientError
import app.fresence.model.SessionState
import app.fresence.model.toWire
import app.fresence.ui.app.incomingLinkOf
import app.fresence.ui.model.IncognitoChoice
import fresence.content.v1.Incognito
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import java.io.Closeable
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.time.Clock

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

internal fun instanceSocketPath(app: String): Path = runtimeDir(app).resolve("desktop.sock")

internal class SingleInstance private constructor(private val server: ServerSocketChannel, private val path: Path) : Closeable {
    @Synchronized
    override fun close() {
        // A later instance may own the path by now.
        if (!server.isOpen) return
        server.close()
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

        fun listen(path: Path, onLaunch: (Launch) -> Unit): SingleInstance {
            Files.createDirectories(path.parent)
            Files.deleteIfExists(path)
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(path))
            thread(isDaemon = true, name = "single-instance") {
                while (server.isOpen) {
                    val channel = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    val launch = try {
                        channel.use(::read)
                    } catch (_: IOException) {
                        null
                    }
                    launch?.let(onLaunch)
                }
            }
            val instance = SingleInstance(server, path)
            // `fresence` reads an API connection that drops while this socket accepts as the API turned off,
            // and at a signal the kernel closes the API connections first.
            Runtime.getRuntime().addShutdownHook(thread(start = false) { instance.close() })
            return instance
        }

        private fun read(channel: SocketChannel): Launch? {
            val buffer = ByteBuffer.allocate(MAX_LAUNCH_BYTES)
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) {}
            return Launch.decode(String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8).trim())
        }
    }
}
