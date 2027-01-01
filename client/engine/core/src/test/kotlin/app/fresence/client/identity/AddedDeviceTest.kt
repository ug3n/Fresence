package app.fresence.client.identity

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.coSignAdd
import app.fresence.client.crypto.linkHash
import app.fresence.client.crypto.signLink
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.mls.Leaf
import app.fresence.mls.WelcomeView
import app.fresence.model.DeviceId
import fresence.content.v1.Content
import fresence.content.v1.RepeatsDone
import fresence.identity.v1.AddDevice
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import fresence.identity.v1.RevokeDevice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val OLD = "old"
private const val OWN = "own"

private class Log : AccountObjects {
    val held = mutableListOf<LoggedObject>()
    override val changedGroups: Flow<ByteString> = emptyFlow()
    override val unsentChanged: Flow<Any> = emptyFlow()

    override fun logged(group: ByteString): List<LoggedObject> = held

    override fun unsent(group: ByteString): Map<String, AccountWrite> = emptyMap()

    override suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit) = queued()
}

private class Tablet {
    private val laptop = SigningKey.generate(SecureRandomSource())
    private val tablet = SigningKey.generate(SecureRandomSource())
    private val genesis = signLink(Link(genesis = Genesis(device = Device(sign_key = laptop.publicKey))), laptop)
    private val account = accountIdOf(genesis)
    private val add = signLink(
        Link(
            seq = 1,
            prev = linkHash(genesis.link),
            add_device = AddDevice(device = Device(sign_key = tablet.publicKey), co_sig = coSignAdd(account, tablet)),
        ),
        laptop,
    )
    private val revoke = signLink(Link(seq = 2, prev = linkHash(add.link), revoke_device = RevokeDevice(device_id = laptop.publicKey)), tablet)
    private val linked = IdentityState.Ready(account, DeviceId(tablet.publicKey), mapOf(account to ChainState.validate(listOf(genesis, add))))
    private val identity = MutableStateFlow<IdentityState>(linked)
    private val key = aesKey()
    private val store = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger())
    private val log = Log()
    val device = AddedDevice(store, log, identity)

    fun joins(group: ByteString = accountGroupId(account).toByteString()) {
        val leaves = listOf(laptop, tablet).mapIndexed { at, key -> Leaf(at.toUInt(), account.bytes.toByteArray(), key.publicKey.toByteArray()) }
        val welcome = WelcomeView(group.toByteArray(), 1uL, leaves[0], leaves[1], leaves, emptyList(), emptyList())
        store.writeRows(earlierDevices(group, welcome, linked))
    }

    fun told(device: ByteString = tablet.publicKey) {
        log.held += LoggedObject("repeats-done/${device.hex()}", 9, Content(repeats_done = RepeatsDone(device = device, added_seq = 5)))
    }

    fun toldOfAnother() = told(laptop.publicKey)

    fun laptopIsRemoved() {
        identity.value = linked.copy(chains = mapOf(account to ChainState.validate(listOf(genesis, add, revoke))))
    }

    fun draws() = listOf(OLD, OWN).filter(device.draws())
}

class AddedDeviceTest {
    @Test
    fun aDeviceThatJoinedBeforeTheUpdateDrawsEveryTile() {
        assertEquals(listOf(OLD, OWN), Tablet().draws())
    }

    @Test
    fun theJoinOfARoomMakesNoDeviceWait() {
        val tablet = Tablet()
        tablet.joins(group = "a room".encodeUtf8())

        assertFalse(tablet.device.waits())
    }

    @Test
    fun anAddedDeviceDrawsOnlyTheTilesMadeOnItUntilTheRepeatsAreDone() {
        val tablet = Tablet()
        tablet.joins()
        tablet.device.made(setOf(OWN))
        tablet.toldOfAnother()
        assertEquals(listOf(OWN), tablet.draws())

        tablet.told()
        assertEquals(listOf(OLD, OWN), tablet.draws())
    }

    @Test
    fun theWaitEndsWithTheLastEarlierDevice() {
        val tablet = Tablet()
        tablet.joins()
        assertTrue(tablet.device.waits())

        tablet.laptopIsRemoved()
        assertFalse(tablet.device.waits())
    }
}
