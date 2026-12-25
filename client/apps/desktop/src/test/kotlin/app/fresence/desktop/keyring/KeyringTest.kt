package app.fresence.desktop.keyring

import app.fresence.desktop.tempDir
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class KeyringTest {
    private val dir = tempDir("fresence-keyring")
    private val keyFile = dir.resolve("state").resolve("state.key")
    private val buses = mutableListOf<Process>()

    @AfterTest
    fun stopBuses() = buses.forEach(Process::destroy)

    @Test
    fun encodesTheKeyAsStandardBase64LikeTheGoAgent() {
        val key = ByteArray(STATE_KEY_SIZE) { it.toByte() }
        assertEquals("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=", encodeStateKey(key))
        assertContentEquals(key, decodeStateKey("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="))
    }

    @Test
    fun refusesKeysOfAnotherSize() {
        assertFailsWith<IllegalArgumentException> { encodeStateKey(ByteArray(16)) }
        assertFailsWith<IllegalStateException> { decodeStateKey("AAECAwQFBgcICQoLDA0ODw==") }
    }

    @Test
    fun fileKeyringCreatesAnOwnerOnlyKeyOnFirstUse() {
        val keyring = FileKeyring(keyFile)
        assertNull(keyring.get())

        val key = keyring.stateKey(keyFile)

        assertEquals(STATE_KEY_SIZE, key.size)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile.parent)))
        assertEquals(encodeStateKey(key), keyFile.readText())
        assertContentEquals(key, FileKeyring(keyFile).stateKey(keyFile))
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun fileKeyringReplacesAndDeletesTheKey() {
        val keyring = FileKeyring(keyFile)
        keyring.stateKey(keyFile)
        val replacement = newStateKey()

        keyring.set(replacement)

        assertContentEquals(replacement, keyring.get())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile)))
        keyring.delete()
        assertFalse(keyFile.exists())
        assertNull(keyring.get())
        keyring.delete()
    }

    @Test
    fun fileKeyringReadsAFileWrittenByTheOldCode() {
        val text = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        Files.createDirectories(keyFile.parent)
        keyFile.writeText(text)

        assertContentEquals(ByteArray(STATE_KEY_SIZE) { it.toByte() }, FileKeyring(keyFile).get())
    }

    @Test
    fun fileKeyringWritesExactlyTheBase64Text() {
        val key = ByteArray(STATE_KEY_SIZE) { (it * 3).toByte() }

        FileKeyring(keyFile).set(key)

        assertContentEquals(encodeStateKey(key).toByteArray(), Files.readAllBytes(keyFile))
    }

    @Test
    fun fileKeyringKeepsTheOldKeyWhenAWriteWasCutShort() {
        val keyring = FileKeyring(keyFile)
        val key = keyring.stateKey(keyFile)
        val cutShort = keyFile.resolveSibling("state.key.new")
        cutShort.writeText("AAEC")

        assertContentEquals(key, keyring.get())
        val replacement = newStateKey()
        keyring.set(replacement)

        assertContentEquals(replacement, keyring.get())
        assertFalse(cutShort.exists())
    }

    @Test
    fun keepsTheKeyInAFileWhenNoSecretServiceIsOnTheBus() {
        val address = startBus()
        assertIs<FileKeyring>(unixKeyring({ DBusConnectionBuilder.forAddress(address).build() }, "fresence-test", "state-key-test", keyFile))
    }

    @Test
    fun keepsTheKeyInAFileWithoutASessionBus() {
        assertIs<FileKeyring>(unixKeyring({ error("no session bus") }, "fresence-test", "state-key-test", keyFile))
    }

    @Test
    fun aSecretServiceThatNeverAnswersDoesNotHoldTheFirstStart() {
        val address = startBus(activatable("/usr/bin/sleep 5"))

        val keyring = firstKeyring(address)

        assertIs<FileKeyring>(keyring)
        assertEquals(STATE_KEY_SIZE, keyring.stateKey(keyFile).size)
        assertEquals("file", record.readText())
    }

    @Test
    fun aSecretServiceThatCannotBeActivatedDoesNotHoldTheFirstStart() {
        assertIs<FileKeyring>(firstKeyring(startBus(activatable("/bin/false"))))
    }

    @Test
    fun aSecretServiceWithNoDefaultCollectionDoesNotHoldTheFirstStart() = withService(listed = emptyList(), defaultAlias = "/") { address, _ ->
        val keyring = firstKeyring(address)

        assertIs<FileKeyring>(keyring)
        assertEquals(STATE_KEY_SIZE, keyring.stateKey(keyFile).size)
    }

    @Test
    fun aLoginCollectionIsEnoughWithoutADefaultAlias() = withService(listed = listOf(LOGIN_COLLECTION), defaultAlias = "/") { address, secrets ->
        firstKeyring(address).stateKey(keyFile)

        assertEquals(1, secrets.items.size)
        assertEquals("secret-service", record.readText())
    }

    @Test
    fun aDismissedPromptOnTheFirstStartDoesNotHoldIt() = withService { address, secrets ->
        secrets.locked = true
        val keyring = firstKeyring(address)
        val key = CompletableFuture.supplyAsync { keyring.stateKey(keyFile) }
        assertNotNull(secrets.prompts.poll(5, TimeUnit.SECONDS))

        secrets.answer(dismissed = true)

        assertContentEquals(key.get(5, TimeUnit.SECONDS), FileKeyring(keyFile).get())
        assertEquals("file", record.readText())
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun aKeyringThatDiesWithItsPromptOpenDoesNotHoldTheFirstStart() = withService { address, secrets ->
        secrets.locked = true
        val keyring = firstKeyring(address)
        val key = CompletableFuture.supplyAsync { keyring.stateKey(keyFile) }
        assertNotNull(secrets.prompts.poll(5, TimeUnit.SECONDS))

        secrets.die()

        assertContentEquals(key.get(5, TimeUnit.SECONDS), FileKeyring(keyFile).get())
        assertEquals("file", record.readText())
        assertEquals(KeyringLock.OPEN, keyring.locked.value)
    }

    @Test
    fun anAnsweredPromptOnTheFirstStartKeepsTheKeyInTheSecretService() = withService { address, secrets ->
        secrets.locked = true
        val keyring = firstKeyring(address)
        val key = CompletableFuture.supplyAsync { keyring.stateKey(keyFile) }
        assertNotNull(secrets.prompts.poll(5, TimeUnit.SECONDS))
        assertEquals(KeyringLock.PROMPTING, keyring.locked.value)

        secrets.answer(dismissed = false)

        assertEquals(STATE_KEY_SIZE, key.get(5, TimeUnit.SECONDS).size)
        assertEquals("secret-service", record.readText())
        assertFalse(keyFile.exists())
    }

    @Test
    fun aKeyFileOnRecordStaysWhenASecretServiceAppearsBeforeAnythingIsSealed() = withService { address, secrets ->
        val key = FileKeyring(keyFile).stateKey(keyFile)

        assertContentEquals(key, firstKeyring(address).stateKey(keyFile))
        assertTrue(secrets.items.isEmpty())
    }

    @Test
    fun sealedStateWithNoSecretServiceAnsweringGetsNoKeyFile() {
        Files.createDirectories(keyFile.parent)
        record.writeText("secret-service")
        keyFile.resolveSibling("keys.pb").writeText("sealed")

        val keyring = firstKeyring(startBus())

        assertIs<SecretServiceKeyring>(keyring)
        val failure = assertFails { keyring.stateKey(keyFile) }
        assertFalse(failure is StateKeyLostException)
        assertFalse(keyFile.exists())
    }

    private val record get() = keyFile.resolveSibling("state.keyring")

    private fun firstKeyring(address: String) =
        unixKeyring({ DBusConnectionBuilder.forAddress(address).build() }, "fresence-test", "state-key-test", keyFile, answerWait = 1.seconds)

    private fun activatable(command: String): Path {
        val services = Files.createDirectories(dir.resolve("services"))
        services.resolve("$SECRETS_NAME.service").writeText("[D-BUS Service]\nName=$SECRETS_NAME\nExec=$command\n")
        return services
    }

    private fun withService(
        listed: List<String> = emptyList(),
        defaultAlias: String = DEFAULT_COLLECTION,
        test: (address: String, secrets: FakeSecretService) -> Unit,
    ) {
        val address = startBus()
        val collection = listed.firstOrNull() ?: DEFAULT_COLLECTION
        DBusConnectionBuilder.forAddress(address).withShared(false).build().use { provider ->
            test(address, FakeSecretService(provider, collection, listed, defaultAlias))
        }
    }

    private fun startBus(serviceDir: Path? = null): String = startPrivateBus(dir, serviceDir).let { (process, address) ->
        buses += process
        address
    }
}
