package app.fresence.client.crypto

import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.toMe
import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import fresence.identity.v1.AddDevice
import fresence.identity.v1.Close
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import fresence.identity.v1.RevokeDevice
import fresence.identity.v1.SignedLink
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun JsonObject.links(): List<SignedLink> = objects("links").map { SignedLink(it.bytes("link"), it.bytes("signer"), it.bytes("sig")) }

class ChainVectorsTest {
    private val random = SecureRandomSource()

    @Test
    fun validChainsReplayAndAppend() {
        val vectors = vectors("chain/valid")
        assertEquals(7, vectors.size)
        for (v in vectors) {
            val links = v.links()
            val replayed = ChainState.validate(links)
            val appended = links.fold(ChainState.empty()) { s, l -> s.append(l) }
            val expected = v.getValue("active").jsonArray.map { b64(it.jsonPrimitive.content) }
            for ((label, state) in listOf("replay" to replayed, "append" to appended)) {
                assertEquals(expected, state.activeDevices().map { it.sign_key }, "${v.text("name")}: $label")
            }
            assertEquals(accountIdOf(links[0]), replayed.accountId, v.text("name"))
        }
    }

    @Test
    fun invalidLinkBreaksItsRule() {
        for (v in vectors("chain/invalid")) {
            val links = v.links()
            val before = links.dropLast(1).fold(ChainState.empty()) { s, l -> s.append(l) }
            val e = assertFailsWith<ChainViolation>(v.text("name")) { before.append(links.last()) }
            assertEquals(v.text("rule"), e.rule.id, v.text("name"))
        }
    }

    @Test
    fun everyRuleHasInvalidVector() {
        val covered = vectors("chain/invalid").map { it.text("rule") }.toSet()
        assertEquals(ChainRule.entries.map { it.id }.toSet(), covered)
    }

    @Test
    fun failedApplyLeavesStateUnchanged() {
        val a = SigningKey.generate(random)
        val state = ChainState.empty().replay(signLink(genesis(a, 0), a))
        assertFailsWith<ChainViolation> { state.replay(signLink(genesis(a, 1), a)) }
        assertEquals(0, state.seq)
        assertEquals(1, state.activeCount)
    }

    @Test
    fun deviceIsActiveBetweenAddAndRevoke() {
        val a = SigningKey.generate(random)
        val b = SigningKey.generate(random)
        val genesis = signLink(genesis(a, 0), a)
        val account = accountIdOf(genesis)
        val add = signLink(Link(seq = 1, prev = linkHash(genesis.link), add_device = addOf(account, b)), a)
        val revoke = signLink(Link(seq = 2, prev = linkHash(add.link), revoke_device = RevokeDevice(device_id = b.publicKey)), a)
        val state = ChainState.validate(listOf(genesis, add, revoke))
        assertFalse(state.isActiveAt(DeviceId(b.publicKey), 0))
        assertTrue(state.isActiveAt(DeviceId(b.publicKey), 1))
        assertFalse(state.isActiveAt(DeviceId(b.publicKey), 2))
        assertTrue(state.isActiveAt(DeviceId(a.publicKey), 5))
        assertFalse(state.isActive(DeviceId(b.publicKey)))
        assertTrue(state.revoked(DeviceId(b.publicKey)))
    }

    @Test
    fun revokedKeyIsNotAddedAgain() {
        val a = SigningKey.generate(random)
        val b = SigningKey.generate(random)
        val genesis = signLink(genesis(a, 0), a)
        val account = accountIdOf(genesis)
        val add = signLink(Link(seq = 1, prev = linkHash(genesis.link), add_device = addOf(account, b)), a)
        val revoke = signLink(Link(seq = 2, prev = linkHash(add.link), revoke_device = RevokeDevice(device_id = b.publicKey)), a)
        val again = signLink(Link(seq = 3, prev = linkHash(revoke.link), add_device = addOf(account, b)), a)
        val state = ChainState.validate(listOf(genesis, add, revoke))
        assertEquals(ChainRule.DEVICE_KNOWN, assertFailsWith<ChainViolation> { state.replay(again) }.rule)
    }

    @Test
    fun addedKeyMustSignItself() {
        val a = SigningKey.generate(random)
        val b = SigningKey.generate(random)
        val genesis = signLink(genesis(a, 0), a)
        val account = accountIdOf(genesis)
        val foreign = AddDevice(device = Device(sign_key = b.publicKey), co_sig = coSignAdd(account, a))
        val add = signLink(Link(seq = 1, prev = linkHash(genesis.link), add_device = foreign), a)
        assertEquals(ChainRule.CO_SIG, assertFailsWith<ChainViolation> { ChainState.validate(listOf(genesis)).replay(add) }.rule)
    }

    @Test
    fun closedChainTakesNoLinks() {
        val a = SigningKey.generate(random)
        val genesis = signLink(genesis(a, 0), a)
        val close = signLink(Link(seq = 1, prev = linkHash(genesis.link), close = Close()), a)
        val state = ChainState.validate(listOf(genesis, close))
        assertTrue(state.closed)
        val next = signLink(Link(seq = 2, prev = linkHash(close.link), close = Close()), a)
        assertEquals(ChainRule.CLOSED, assertFailsWith<ChainViolation> { state.replay(next) }.rule)
    }

    @Test
    fun theDevicesOfTheAccountComeInTheOrderTheyWereLinked() {
        val keys = List(4) { SigningKey.generate(random) }.sortedWith { a, b -> b.publicKey.compareTo(a.publicKey) }
        val genesis = signLink(genesis(keys[0], 0), keys[0])
        val account = accountIdOf(genesis)
        val links = keys.drop(1).runningFold(genesis) { head, key ->
            val seq = keys.indexOf(key).toLong()
            signLink(Link(seq = seq, prev = linkHash(head.link), add_device = addOf(account, key)), keys[0])
        }
        val own = DeviceId(keys[0].publicKey)

        val me = IdentityState.Ready(account, own, mapOf(account to ChainState.validate(links))).toMe(AccountContent(), Instant.fromEpochSeconds(0))

        assertEquals(keys.map { DeviceId(it.publicKey) }, me.devices.map { it.id })
    }

    private fun genesis(key: SigningKey, seq: Long) = Link(seq = seq, genesis = Genesis(device = Device(sign_key = key.publicKey)))

    private fun addOf(account: app.fresence.model.AccountId, key: SigningKey) =
        AddDevice(device = Device(sign_key = key.publicKey), co_sig = coSignAdd(account, key))
}
