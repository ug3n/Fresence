package app.fresence.desktop.keyring

import app.fresence.client.store.AtomicFile
import app.fresence.client.store.Stores
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.os.osCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal const val KEYRING_SERVICE = "fresence"
internal const val STATE_KEY_SIZE = 32
private const val KEYRING_RECORD = "state.keyring"
private val ANSWER_WAIT = 10.seconds

internal enum class KeyringKind(val id: String) {
    SECRET_SERVICE("secret-service"),
    FILE("file"),
    CREDENTIAL_MANAGER("credential-manager"),
}

internal interface StateKeyring {
    val kind: KeyringKind
    val locked: StateFlow<KeyringLock>
    fun get(): ByteArray?
    fun set(key: ByteArray)
    fun delete()
    fun promptUnlock() = Unit
}

// The keyring answered and has no key for the sealed state.
internal class StateKeyLostException(kind: KeyringKind) : Exception("the ${kind.id} keyring has no key for the sealed state")

// The key of the state next to keyFile. A new one is made only while nothing there is sealed.
internal fun StateKeyring.stateKey(keyFile: Path): ByteArray {
    val key = get() ?: run {
        if (holdsSealedState(keyFile)) throw StateKeyLostException(kind)
        newStateKey().also(::set)
    }
    keyringRecord(keyFile).write(kind.id.encodeToByteArray())
    return key
}

private fun holdsSealedState(keyFile: Path): Boolean = Stores.holdsSealedState(keyFile.parent.toFile())

private fun keyringRecord(keyFile: Path) = AtomicFile(keyFile.resolveSibling(KEYRING_RECORD).toFile())

internal fun newStateKey(): ByteArray = ByteArray(STATE_KEY_SIZE).also(SecureRandom()::nextBytes)

internal fun systemKeyring(user: String, keyFile: Path, service: String = KEYRING_SERVICE): StateKeyring = osCapabilities.keyring(service, user, keyFile)

// The keyring on record stays, whatever answers on the bus at this start. A Secret Service record with nothing sealed holds no
// key worth waiting for.
internal fun unixKeyring(connect: () -> DBusConnection, service: String, user: String, keyFile: Path, answerWait: Duration = ANSWER_WAIT): StateKeyring {
    val file = FileKeyring(keyFile)
    val record = keyringRecord(keyFile).read()?.decodeToString()
    if (record == KeyringKind.FILE.id) return file
    if (!holdsSealedState(keyFile)) return firstKeyring(connect, service, user, keyFile, answerWait)
    val secretService = SecretServiceKeyring(connect, service, user)
    if (record == KeyringKind.SECRET_SERVICE.id) return secretService
    // State sealed with no record took the Secret Service whenever one answered, and the key file otherwise.
    if (!keyFile.exists()) return secretService
    val serving = runCatching { connect().use(::hasSecretService) }
        .onFailure { ProcessLog.warn("keyring_session_bus_unavailable", cause = it) }
        .getOrDefault(false)
    return if (serving && secretService.get() != null) secretService else file
}

private fun firstKeyring(connect: () -> DBusConnection, service: String, user: String, keyFile: Path, answerWait: Duration): StateKeyring {
    val file = FileKeyring(keyFile)
    val refusal = refusalWithin(answerWait) { connect().use(::secretServiceRefusal) }
    if (refusal == null) return FirstKeyring(SecretServiceKeyring(connect, service, user, waitsAfterDismissal = false), file)
    ProcessLog.info("keyring_file_fallback", "path" to keyFile, "reason" to refusal)
    return file
}

private fun refusalWithin(wait: Duration, ask: () -> String?): String? {
    val answer = CompletableFuture.supplyAsync({ ask() }) { thread(name = "fresence-keyring-probe", isDaemon = true, block = it::run) }
    return try {
        answer.get(wait.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
        "no answer in $wait"
    } catch (e: ExecutionException) {
        e.cause.toString()
    }
}

// Until a first key is kept, a Secret Service that fails or whose prompt is dismissed gives way to the key file.
private class FirstKeyring(private val secretService: SecretServiceKeyring, private val file: FileKeyring) : StateKeyring {
    @Volatile private var chosen: StateKeyring = secretService
    override val kind get() = chosen.kind
    override val locked = secretService.locked

    override fun get(): ByteArray? = orFile { it.get() }

    override fun set(key: ByteArray) = orFile { it.set(key) }

    override fun delete() = chosen.delete()

    override fun promptUnlock() = chosen.promptUnlock()

    private fun <T> orFile(action: (StateKeyring) -> T): T = try {
        action(chosen)
    } catch (e: Exception) {
        if (chosen === file || e is InterruptedException) throw e
        ProcessLog.warn("keyring_file_fallback", cause = e)
        chosen = file
        action(file)
    }
}

internal fun hasSecretService(bus: DBusConnection): Boolean {
    val dbus = bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
    return dbus.NameHasOwner(SECRETS_NAME) || SECRETS_NAME in dbus.ListActivatableNames()
}

// Installed apps keep the key as standard base64 text.
internal fun encodeStateKey(key: ByteArray): String {
    require(key.size == STATE_KEY_SIZE) { "state key is ${key.size} bytes, want $STATE_KEY_SIZE" }
    return Base64.getEncoder().encodeToString(key)
}

internal fun decodeStateKey(text: String): ByteArray = Base64.getDecoder().decode(text).also {
    check(it.size == STATE_KEY_SIZE) { "stored state key is ${it.size} bytes, want $STATE_KEY_SIZE" }
}

internal enum class KeyringLock { OPEN, PROMPTING, DISMISSED }

internal val NEVER_LOCKED: StateFlow<KeyringLock> = MutableStateFlow(KeyringLock.OPEN)

internal class FileKeyring(private val file: Path) : StateKeyring {
    override val kind = KeyringKind.FILE
    override val locked = NEVER_LOCKED

    override fun get(): ByteArray? = if (file.exists()) decodeStateKey(file.readText()) else null

    override fun set(key: ByteArray) = AtomicFile(file.toFile()).write(encodeStateKey(key).toByteArray())

    override fun delete() {
        file.deleteIfExists()
    }
}
