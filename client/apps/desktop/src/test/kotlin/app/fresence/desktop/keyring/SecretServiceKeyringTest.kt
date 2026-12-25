package app.fresence.desktop.keyring

import app.fresence.desktop.linux.Reply
import app.fresence.desktop.tempDir
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private const val TEST_SERVICE = "fresence-test"
private const val TEST_USER = "state-key-test"

class SecretServiceKeyringTest {
    private val dir = tempDir("fresence-secrets")
    private val bus = startPrivateBus(dir)
    private val host = DBusConnectionBuilder.forAddress(bus.second).build()

    @AfterTest
    fun stopBus() {
        host.close()
        bus.first.destroy()
    }

    @Test
    fun storesTheKeyAsGoKeyringDoes() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        val key = newStateKey()

        keyring.set(key)

        val item = secrets.items.values.single()
        assertEquals("Password for '$TEST_USER' on '$TEST_SERVICE'", item.label)
        assertEquals(mapOf("username" to TEST_USER, "service" to TEST_SERVICE), item.attributes)
        assertEquals(encodeStateKey(key), String(item.secret.value))
        assertEquals("text/plain; charset=utf8", item.secret.contentType)
        assertEquals(listOf("plain"), secrets.algorithms.distinct())
        assertContentEquals(key, keyring.get())
    }

    @Test
    fun replacesAndDeletesTheEntry() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        keyring.set(newStateKey())
        val replacement = newStateKey()

        keyring.set(replacement)

        assertEquals(1, secrets.items.size)
        assertContentEquals(replacement, keyring.get())
        keyring.delete()
        assertNull(keyring.get())
        keyring.delete()
    }

    @Test
    fun prefersTheLoginCollectionWhenListed() {
        val secrets = FakeSecretService(host, collection = LOGIN_COLLECTION, listed = listOf(LOGIN_COLLECTION))
        keyring().set(newStateKey())
        assertEquals(1, secrets.items.size)
    }

    @Test
    fun waitsForTheUserToUnlockAndReportsLockedMeanwhile() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        val key = newStateKey()
        keyring.set(key)
        secrets.locked = true

        val read = CompletableFuture.supplyAsync(keyring::get)

        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))
        assertEquals(KeyringLock.PROMPTING, keyring.locked.value)
        secrets.answer(dismissed = false)
        assertContentEquals(key, read.get(5, TimeUnit.SECONDS))
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun promptsAgainAfterADismissalOnlyWhenAsked() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        val key = newStateKey()
        keyring.set(key)
        secrets.locked = true
        val read = CompletableFuture.supplyAsync(keyring::get)
        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))

        secrets.answer(dismissed = true)

        assertNull(secrets.prompts.poll(500, TimeUnit.MILLISECONDS))
        assertTrue(secrets.lockedChecks.get() > 1)
        assertEquals(KeyringLock.DISMISSED, keyring.locked.value)
        assertFalse(read.isDone)
        keyring.promptUnlock()
        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))
        assertEquals(KeyringLock.PROMPTING, keyring.locked.value)
        secrets.answer(dismissed = false)
        assertContentEquals(key, read.get(5, TimeUnit.SECONDS))
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun readsWithoutAPromptOnceUnlockedElsewhereAfterADismissal() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        val key = newStateKey()
        keyring.set(key)
        secrets.locked = true
        val read = CompletableFuture.supplyAsync(keyring::get)
        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))
        secrets.answer(dismissed = true)

        secrets.locked = false

        assertContentEquals(key, read.get(5, TimeUnit.SECONDS))
        assertTrue(secrets.prompts.isEmpty())
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun anOpenRequestBeforeTheDismissalDoesNotPromptAgain() {
        val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        keyring.set(newStateKey())
        secrets.locked = true
        CompletableFuture.supplyAsync(keyring::get)
        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))
        keyring.promptUnlock()

        secrets.answer(dismissed = true)

        assertNull(secrets.prompts.poll(500, TimeUnit.MILLISECONDS))
        assertEquals(KeyringLock.DISMISSED, keyring.locked.value)
    }

    @Test
    fun aKeyringThatDiesWithItsPromptOpenIsReadAgainInsteadOfWaitedFor() {
        val provider = DBusConnectionBuilder.forAddress(bus.second).withShared(false).build()
        val secrets = FakeSecretService(provider, collection = DEFAULT_COLLECTION, listed = emptyList())
        val keyring = keyring()
        keyring.set(newStateKey())
        secrets.locked = true
        val read = CompletableFuture.supplyAsync(keyring::get)
        assertEquals(DEFAULT_COLLECTION, secrets.prompts.poll(5, TimeUnit.SECONDS))

        secrets.die()

        assertFailsWith<ExecutionException> { read.get(5, TimeUnit.SECONDS) }
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun roundTripsThroughTheSessionSecretService() {
        assumeTrue("set -PkeyringTest to run against the session Secret Service", System.getProperty("fresence.keyringTest") == "true")
        val keyring = systemKeyring(TEST_USER, dir.resolve("state.key"))
        assertIs<SecretServiceKeyring>(keyring)
        try {
            keyring.delete()
            assertNull(keyring.get())
            val key = keyring.stateKey(dir.resolve("state.key"))
            assertContentEquals(key, keyring.get())
            val replacement = newStateKey()
            keyring.set(replacement)
            assertContentEquals(replacement, keyring.stateKey(dir.resolve("state.key")))
            keyring.delete()
            assertNull(keyring.get())
        } finally {
            keyring.delete()
        }
    }

    private fun keyring() = SecretServiceKeyring(
        { DBusConnectionBuilder.forAddress(bus.second).build() },
        TEST_SERVICE,
        TEST_USER,
        lockedCheck = 50.milliseconds,
    )
}

internal fun startPrivateBus(dir: Path, serviceDir: Path? = null): Pair<Process, String> {
    assumeTrue(File("/usr/bin/dbus-daemon").canExecute())
    val config = Files.createTempFile(dir, "bus", ".conf")
    config.writeText(
        """
        <busconfig>
          <type>session</type>
          <listen>unix:path=${Files.createTempDirectory(dir, "bus").resolve("socket")}</listen>
          <auth>EXTERNAL</auth>
          ${serviceDir?.let { "<servicedir>$it</servicedir>" }.orEmpty()}
          <policy context="default">
            <allow send_destination="*" eavesdrop="true"/>
            <allow eavesdrop="true"/>
            <allow own="*"/>
          </policy>
        </busconfig>
        """.trimIndent(),
    )
    val process = ProcessBuilder("dbus-daemon", "--config-file=$config", "--nofork", "--print-address").start()
    return process to process.inputStream.bufferedReader().readLine().trim()
}

internal class FakeItem(val label: String, val attributes: Map<String, String>, val secret: Secret)

internal class FakeSecretService(
    private val bus: DBusConnection,
    private val collection: String,
    listed: List<String>,
    private val defaultAlias: String = collection,
) {
    val items = ConcurrentHashMap<String, FakeItem>()
    val algorithms = mutableListOf<String>()
    val prompts = LinkedBlockingQueue<String>()
    val lockedChecks = AtomicInteger()

    @Volatile var locked = false
    private var itemCount = 0
    private var promptCount = 0
    private var pendingPrompt: String? = null

    private val service = object : SecretService, Properties {
        override fun getObjectPath() = SECRETS_PATH

        override fun OpenSession(algorithm: String, input: Variant<*>): Reply<Variant<*>, DBusPath> {
            algorithms += algorithm
            return Reply(Variant(""), DBusPath(SESSION_PATH))
        }

        override fun Unlock(objects: List<DBusPath>): Reply<List<DBusPath>, DBusPath> {
            if (!locked) return Reply(objects, DBusPath(NO_PROMPT))
            val path = "$SECRETS_PATH/prompt/${++promptCount}"
            bus.exportObject(path, promptFor(path, objects.single().path))
            return Reply(emptyList(), DBusPath(path))
        }

        override fun ReadAlias(name: String) = DBusPath(defaultAlias)

        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            @Suppress("UNCHECKED_CAST")
            return Variant(listed.map(::DBusPath), "ao") as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit
        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = emptyMap()
    }

    private val collectionObject = object : SecretCollection, Properties {
        override fun getObjectPath() = collection

        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            check(interfaceName == "org.freedesktop.Secret.Collection" && propertyName == "Locked")
            lockedChecks.incrementAndGet()
            @Suppress("UNCHECKED_CAST")
            return locked as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit
        override fun GetAll(interfaceName: String): Map<String, Variant<*>> = emptyMap()

        override fun SearchItems(attributes: Map<String, String>): List<DBusPath> = items.filterValues { it.attributes == attributes }.keys.map(::DBusPath)

        override fun CreateItem(properties: Map<String, Variant<*>>, secret: Secret, replace: Boolean): Reply<DBusPath, DBusPath> {
            @Suppress("UNCHECKED_CAST")
            val attributes = properties.getValue("$SECRET_ITEM_INTERFACE.Attributes").value as Map<String, String>
            val existing = items.filterValues { it.attributes == attributes }.keys.firstOrNull()?.takeIf { replace }
            val path = existing ?: "$collection/${++itemCount}".also { bus.exportObject(it, itemObject(it)) }
            items[path] = FakeItem(properties.getValue("$SECRET_ITEM_INTERFACE.Label").value as String, attributes, secret)
            return Reply(DBusPath(path), DBusPath(NO_PROMPT))
        }
    }

    private val session = object : SecretSession {
        override fun getObjectPath() = SESSION_PATH
        override fun Close() = Unit
    }

    init {
        bus.exportObject(SECRETS_PATH, service)
        bus.exportObject(collection, collectionObject)
        bus.exportObject(SESSION_PATH, session)
        bus.requestBusName(SECRETS_NAME)
    }

    fun answer(dismissed: Boolean) {
        if (!dismissed) locked = false
        bus.sendMessage(SecretPrompt.Completed(checkNotNull(pendingPrompt), dismissed, Variant("")))
    }

    fun die() = bus.disconnect()

    private fun promptFor(path: String, target: String) = object : SecretPrompt {
        override fun getObjectPath() = path

        override fun Prompt(windowId: String) {
            pendingPrompt = path
            prompts.put(target)
        }
    }

    private fun itemObject(path: String) = object : SecretItem {
        override fun getObjectPath() = path
        override fun GetSecret(session: DBusPath) = items.getValue(path).secret

        override fun Delete(): DBusPath {
            items.remove(path)
            return DBusPath(NO_PROMPT)
        }
    }

    private companion object {
        const val SESSION_PATH = "$SECRETS_PATH/session/1"
    }
}
