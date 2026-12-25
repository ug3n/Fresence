@file:Suppress("FunctionName")

package app.fresence.desktop.keyring

import app.fresence.desktop.ProcessLog
import app.fresence.desktop.linux.Reply
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal const val SECRETS_NAME = "org.freedesktop.secrets"
internal const val SECRETS_PATH = "/org/freedesktop/secrets"
private const val SECRET_SERVICE_INTERFACE = "org.freedesktop.Secret.Service"
private const val SECRET_COLLECTION_INTERFACE = "org.freedesktop.Secret.Collection"
internal const val SECRET_ITEM_INTERFACE = "org.freedesktop.Secret.Item"
private const val SECRET_SESSION_INTERFACE = "org.freedesktop.Secret.Session"
private const val SECRET_PROMPT_INTERFACE = "org.freedesktop.Secret.Prompt"
internal const val LOGIN_COLLECTION = "/org/freedesktop/secrets/collection/login"
internal const val DEFAULT_COLLECTION = "/org/freedesktop/secrets/aliases/default"
internal const val NO_PROMPT = "/"
private const val NO_COLLECTION = "/"
private const val PLAIN_ALGORITHM = "plain"
private const val PLAIN_TEXT = "text/plain; charset=utf8"
private val LOCKED_CHECK = 10.seconds

// Mirrors the Secret Service provider of github.com/zalando/go-keyring (keyring_unix.go,
// secret_service/secret_service.go), so the Go agent and this keyring find each other's entries.
internal class SecretServiceKeyring(
    private val connect: () -> DBusConnection,
    private val service: String,
    private val user: String,
    private val lockedCheck: Duration = LOCKED_CHECK,
    private val waitsAfterDismissal: Boolean = true,
) : StateKeyring {
    override val kind = KeyringKind.SECRET_SERVICE
    private val _locked = MutableStateFlow(KeyringLock.OPEN)
    override val locked: StateFlow<KeyringLock> = _locked
    private val unlockRequests = LinkedBlockingQueue<Unit>(1)
    private val attributes = mapOf("username" to user, "service" to service)

    override fun get(): ByteArray? = connect().use { bus ->
        val item = findItem(bus) ?: return null
        withSession(bus) { session ->
            unlock(bus, item, SECRET_ITEM_INTERFACE)
            decodeStateKey(String(bus.secrets<SecretItem>(item.path).GetSecret(session).value, Charsets.UTF_8))
        }
    }

    override fun set(key: ByteArray) = connect().use { bus ->
        withSession(bus) { session ->
            val collection = loginCollection(bus)
            unlock(bus, collection, SECRET_COLLECTION_INTERFACE)
            val properties = mapOf(
                "$SECRET_ITEM_INTERFACE.Label" to Variant("Password for '$user' on '$service'"),
                "$SECRET_ITEM_INTERFACE.Attributes" to Variant(attributes, "a{ss}"),
            )
            val secret = Secret(session, ByteArray(0), encodeStateKey(key).toByteArray(), PLAIN_TEXT)
            val created = bus.secrets<SecretCollection>(collection.path).CreateItem(properties, secret, true)
            confirm(bus, created.second)
        }
    }

    override fun delete() {
        connect().use { bus ->
            val item = findItem(bus) ?: return
            confirm(bus, bus.secrets<SecretItem>(item.path).Delete())
        }
    }

    override fun promptUnlock() {
        unlockRequests.offer(Unit)
    }

    private fun findItem(bus: DBusConnection): DBusPath? {
        val collection = loginCollection(bus)
        unlock(bus, collection, SECRET_COLLECTION_INTERFACE)
        return bus.secrets<SecretCollection>(collection.path).SearchItems(attributes).firstOrNull()
    }

    private fun loginCollection(bus: DBusConnection): DBusPath {
        val collections = bus.collections()
        return DBusPath(if (collections.any { it.path == LOGIN_COLLECTION }) LOGIN_COLLECTION else DEFAULT_COLLECTION)
    }

    private inline fun <T> withSession(bus: DBusConnection, block: (DBusPath) -> T): T {
        val session = bus.secrets<SecretService>(SECRETS_PATH).OpenSession(PLAIN_ALGORITHM, Variant("")).second
        try {
            return block(session)
        } finally {
            bus.secrets<SecretSession>(session.path).Close()
        }
    }

    private fun unlock(bus: DBusConnection, target: DBusPath, targetInterface: String) {
        try {
            while (true) {
                val reply = bus.secrets<SecretService>(SECRETS_PATH).Unlock(listOf(target))
                if (reply.second.path == NO_PROMPT) {
                    check(reply.first.isNotEmpty()) { "keyring did not unlock ${target.path}" }
                    return
                }
                if (_locked.value == KeyringLock.OPEN) ProcessLog.info("keyring_locked", "path" to target.path)
                _locked.value = KeyringLock.PROMPTING
                if (promptDismissed(bus, reply.second)) {
                    ProcessLog.info("keyring_unlock_dismissed", "path" to target.path)
                    check(waitsAfterDismissal) { "keyring prompt dismissed" }
                    _locked.value = KeyringLock.DISMISSED
                    awaitUnlockOrRequest(bus, target, targetInterface)
                }
            }
        } finally {
            _locked.value = KeyringLock.OPEN
        }
    }

    private fun awaitUnlockOrRequest(bus: DBusConnection, target: DBusPath, targetInterface: String) {
        unlockRequests.clear()
        while (unlockRequests.poll(lockedCheck.inWholeMilliseconds, TimeUnit.MILLISECONDS) == null) {
            if (!bus.secrets<Properties>(target.path).Get<Boolean>(targetInterface, "Locked")) return
        }
    }

    private fun confirm(bus: DBusConnection, prompt: DBusPath) {
        if (prompt.path != NO_PROMPT) check(!promptDismissed(bus, prompt)) { "keyring prompt dismissed" }
    }

    // A service that leaves the bus never sends Completed; libsecret (secret-prompt.c) counts that as dismissed too.
    private fun promptDismissed(bus: DBusConnection, prompt: DBusPath): Boolean {
        val dismissed = CompletableFuture<Boolean>()
        val ownerLost = DBusSigHandler<DBus.NameOwnerChanged> {
            if (it.name == SECRETS_NAME && it.oldOwner.isNotEmpty() && dismissed.complete(true)) ProcessLog.info("keyring_service_lost")
        }
        bus.addSigHandler(SecretPrompt.Completed::class.java) { if (it.path == prompt.path) dismissed.complete(it.dismissed) }.use {
            bus.addSigHandler(DBus.NameOwnerChanged::class.java, ownerLost).use {
                bus.secrets<SecretPrompt>(prompt.path).Prompt("")
                return dismissed.get()
            }
        }
    }
}

private inline fun <reified T : DBusInterface> DBusConnection.secrets(path: String): T = getRemoteObject(SECRETS_NAME, path, T::class.java)

private fun DBusConnection.collections(): List<DBusPath> = secrets<Properties>(SECRETS_PATH).Get(SECRET_SERVICE_INTERFACE, "Collections")

// Why no key can be kept in the Secret Service, or null when one can. Asking activates the service.
internal fun secretServiceRefusal(bus: DBusConnection): String? = when {
    !hasSecretService(bus) -> "no secret service on the session bus"
    bus.collections().any { it.path == LOGIN_COLLECTION } -> null
    bus.secrets<SecretService>(SECRETS_PATH).ReadAlias("default").path == NO_COLLECTION -> "no login or default collection"
    else -> null
}

@DBusInterfaceName(SECRET_SERVICE_INTERFACE)
internal interface SecretService : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): Reply<Variant<*>, DBusPath>
    fun Unlock(objects: List<DBusPath>): Reply<List<DBusPath>, DBusPath>
    fun ReadAlias(name: String): DBusPath
}

@DBusInterfaceName(SECRET_COLLECTION_INTERFACE)
internal interface SecretCollection : DBusInterface {
    fun SearchItems(attributes: Map<String, String>): List<DBusPath>
    fun CreateItem(properties: Map<String, Variant<*>>, secret: Secret, replace: Boolean): Reply<DBusPath, DBusPath>
}

@DBusInterfaceName(SECRET_ITEM_INTERFACE)
internal interface SecretItem : DBusInterface {
    fun GetSecret(session: DBusPath): Secret
    fun Delete(): DBusPath
}

@DBusInterfaceName(SECRET_SESSION_INTERFACE)
internal interface SecretSession : DBusInterface {
    fun Close()
}

@DBusInterfaceName(SECRET_PROMPT_INTERFACE)
internal interface SecretPrompt : DBusInterface {
    fun Prompt(windowId: String)

    class Completed(path: String, val dismissed: Boolean, val result: Variant<*>) : DBusSignal(path, dismissed, result)
}

@JvmSuppressWildcards
internal class Secret(
    @field:Position(0) @JvmField val session: DBusPath,
    @field:Position(1) @JvmField val parameters: ByteArray,
    @field:Position(2) @JvmField val value: ByteArray,
    @field:Position(3) @JvmField val contentType: String,
) : Struct()
