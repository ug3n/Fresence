package app.fresence.desktop.keyring

import app.fresence.client.RecordingLog
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.DesktopClient
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.awaitClient
import app.fresence.desktop.tempDir
import app.fresence.desktop.testDesktopCore
import app.fresence.ui.platform.KeyringNotice
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import java.nio.file.Path
import javax.crypto.spec.SecretKeySpec
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SERVICE = "fresence-test"
private const val USER = "state-key-test"

class SealedStateStartTest {
    private val scope = CheckedScope()
    private val dir = tempDir("fresence-sealed")
    private val keyFile = dir.resolve("state").resolve("state.key")
    private val sealedFile = dir.resolve("state").resolve("keys.pb")
    private val bus = startPrivateBus(dir)
    private val host = DBusConnectionBuilder.forAddress(bus.second).build()
    private val secrets = FakeSecretService(host, collection = DEFAULT_COLLECTION, listed = emptyList())
    private val cores = mutableListOf<DesktopCore>()

    @Volatile private var sessionBusDown = false

    @AfterTest
    fun stop() {
        cores.forEach(DesktopCore::close)
        scope.finish()
        host.close()
        bus.first.destroy()
    }

    @Test
    fun aFailingSessionBusAtStartKeepsTheSealedStateAndItsKey(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        sessionBusDown = true

        val desktop = start()

        assertWaits(desktop, sealed)
        sessionBusDown = false
        desktop.awaitClient()
        assertContentEquals(sealed, sealedFile.readBytes())
    }

    @Test
    fun aSecretServiceThatStartsLateGetsNoNewKeyAndOpensTheState(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        host.releaseBusName(SECRETS_NAME)

        val desktop = start()

        assertWaits(desktop, sealed)
        host.requestBusName(SECRETS_NAME)
        desktop.awaitClient()
        assertContentEquals(sealed, sealedFile.readBytes())
    }

    @Test
    fun stateWithNoRecordOfItsKeyringWaitsForALateSecretService(): Unit = runBlocking {
        val key = newStateKey().also(keyring()::set)
        val sealed = seal(key)
        host.releaseBusName(SECRETS_NAME)

        val desktop = start()

        assertWaits(desktop, sealed)
        host.requestBusName(SECRETS_NAME)
        desktop.awaitClient()
        assertContentEquals(sealed, sealedFile.readBytes())
    }

    @Test
    fun stateSealedByTheKeyFileStaysWithItWhenASecretServiceAppears(): Unit = runBlocking {
        host.releaseBusName(SECRETS_NAME)
        runOnce()
        val sealed = seal(checkNotNull(FileKeyring(keyFile).get()))
        host.requestBusName(SECRETS_NAME)

        start().awaitClient()

        assertContentEquals(sealed, sealedFile.readBytes())
        assertTrue(secrets.items.isEmpty())
    }

    @Test
    fun stateOfAKeyFileWithNoRecordIsReadWithASecretServiceOnTheBus(): Unit = runBlocking {
        val key = newStateKey().also(FileKeyring(keyFile)::set)
        val sealed = seal(key)

        start().awaitClient()

        assertContentEquals(sealed, sealedFile.readBytes())
        assertTrue(secrets.items.isEmpty())
    }

    @Test
    fun aKeyringThatLostTheKeyGetsNoNewOneWhileStateIsSealed(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        secrets.items.clear()

        val desktop = start()

        desktop.awaitKeyLost()
        assertSealed(sealed)
        assertTrue(secrets.items.isEmpty())
    }

    @Test
    fun aLostKeyIsNotADeadEndAndStartingOverKeepsTheSealedFiles(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        secrets.items.clear()
        val desktop = start()

        desktop.awaitKeyLost().startOver(false)

        assertFalse(desktop.awaitClient().state.linking)
        assertContentEquals(sealed, sealedFile.resolveSibling("lost-1/keys.pb").readBytes())
        assertNull(desktop.keyringNotice.value)
    }

    @Test
    fun aLostKeyAnsweredWithAnotherDeviceOpensOnTheCodeOfThisOne(): Unit = runBlocking {
        runOnce()
        seal(secretServiceKey())
        secrets.items.clear()
        val desktop = start()

        desktop.awaitKeyLost().startOver(true)

        val client = desktop.awaitClient()
        assertTrue(client.core.model.value.config.linking)
        assertNull(client.core.model.value.me)
    }

    @Test
    fun aNewAccountAfterALostKeyForgetsTheLinkLeftHalfway(): Unit = runBlocking {
        runOnce()
        seal(secretServiceKey())
        secrets.items.clear()
        val halfway = start()
        halfway.awaitKeyLost().startOver(true)
        halfway.awaitClient()
        halfway.close()
        secrets.items.clear()
        val desktop = start()

        desktop.awaitKeyLost().startOver(false)

        assertFalse(desktop.awaitClient().core.model.value.config.linking)
    }

    @Test
    fun startingOverCutShortIsFinishedByTheNextStartWithoutAskingAgain(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        secrets.items.clear()
        sealedFile.resolveSibling("lost.moving").createDirectory()

        start().awaitClient()

        assertContentEquals(sealed, sealedFile.resolveSibling("lost-1/keys.pb").readBytes())
    }

    @Test
    fun startingOverOpensTheStateWhenItsKeyCameBackMeanwhile(): Unit = runBlocking {
        runOnce()
        val sealed = seal(secretServiceKey())
        val kept = secrets.items.toMap()
        secrets.items.clear()
        val desktop = start()
        val lost = desktop.awaitKeyLost()

        secrets.items.putAll(kept)
        lost.startOver(true)

        assertFalse(desktop.awaitClient().state.linking)
        assertContentEquals(sealed, sealedFile.readBytes())
        assertFalse(sealedFile.resolveSibling("lost-1/keys.pb").exists())
    }

    private fun keyring(file: Path = keyFile): StateKeyring = unixKeyring(
        { if (sessionBusDown) error("no session bus") else DBusConnectionBuilder.forAddress(bus.second).build() },
        SERVICE,
        USER,
        file,
    )

    private fun secretServiceKey(): ByteArray {
        val keyring = SecretServiceKeyring({ DBusConnectionBuilder.forAddress(bus.second).build() }, SERVICE, USER)
        return checkNotNull(keyring.get())
    }

    private fun start(): DesktopCore = testDesktopCore(dir, scope, openKeyring = ::keyring).also {
        cores += it
        it.start()
    }

    private suspend fun runOnce() {
        val desktop = start()
        desktop.awaitClient()
        desktop.close()
        cores -= desktop
    }

    private fun seal(key: ByteArray): ByteArray {
        val cipher = AesGcmCipher("fresence/keys/v1".encodeToByteArray()) { SecretKeySpec(key, "AES") }
        FileStateStore(sealedFile.toFile(), cipher, RecordingLog("store")).save(ByteArray(0))
        return sealedFile.readBytes()
    }

    private suspend fun assertWaits(desktop: DesktopCore, sealed: ByteArray) {
        val client: DesktopClient? = withTimeout(20.seconds) {
            combine(desktop.client, desktop.keyringNotice) { client, notice -> client to notice }
                .first { (client, notice) -> client != null || notice == KeyringNotice.Unavailable }
                .first
        }
        assertNull(client, "the app started over sealed state without its key")
        assertSealed(sealed)
    }

    private suspend fun DesktopCore.awaitKeyLost(): KeyringNotice.KeyLost =
        withTimeout(20.seconds) { keyringNotice.filterIsInstance<KeyringNotice.KeyLost>().first() }

    private fun assertSealed(sealed: ByteArray) {
        assertFalse(keyFile.exists(), "a new key file was made over sealed state")
        assertContentEquals(sealed, sealedFile.readBytes())
    }
}
