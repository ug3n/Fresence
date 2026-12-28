package app.fresence.mls

import java.security.KeyPairGenerator
import java.security.Signature
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MlsBindingTest {
    private class JdkEd25519 : DeviceKey {
        private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

        override fun publicKey(): ByteArray = pair.public.encoded.takeLast(ED25519_KEY_BYTES).toByteArray()

        override fun sign(payload: ByteArray): ByteArray? = Signature.getInstance("Ed25519").run {
            initSign(pair.private)
            update(payload)
            sign()
        }
    }

    private class SignedBy(private val account: ByteArray) : GroupRules {
        val welcomes = mutableListOf<WelcomeView>()

        override fun commit(commit: CommitView) = Verdict.Accept

        override fun application(sender: Leaf) = Verdict.Accept

        override fun welcome(welcome: WelcomeView): Verdict {
            welcomes += welcome
            return if (welcome.signer.account.contentEquals(account)) Verdict.Accept else Verdict.Refuse(Refusal.WELCOME_SIGNER_MISMATCH)
        }
    }

    private fun account(name: String) = name.encodeToByteArray().copyOf(ACCOUNT_BYTES)

    private fun device(account: ByteArray) = MlsDevice.open(account, JdkEd25519(), listOf(), listOf())

    @Test
    fun twoDevicesExchangeAnApplicationMessageAfterAddAndWelcome() {
        val aliceAccount = account("alice")
        val bobAccount = account("bob")
        val alice = device(aliceAccount)
        val bob = device(bobAccount)
        val groupId = ByteArray(ACCOUNT_BYTES) { 7 }

        alice.createGroup(groupId, listOf())
        val keyPackage = bob.keyPackages(1u).keyPackages.single()
        val intent = CommitIntent(add = listOf(keyPackage), remove = listOf(), extensions = null, updatePath = false)
        val commit = alice.commit(groupId, intent, ByteArray(0), SignedBy(aliceAccount))
        assertIs<Processed.OwnCommitMerged>(alice.process(groupId, 1uL, commit.commit, SignedBy(aliceAccount)))

        val bobRules = SignedBy(aliceAccount)
        assertContentEquals(groupId, bob.join(commit.welcome!!, 0uL, bobRules))
        assertEquals(1, bobRules.welcomes.size)
        assertEquals(alice.epoch(groupId), bob.epoch(groupId))
        assertEquals(2, bob.members(groupId).size)

        val wire = alice.send(groupId, "hi bob".encodeToByteArray(), null).wire
        val received = assertIs<Processed.Application>(bob.process(groupId, 1uL, wire, bobRules))
        assertEquals("hi bob", received.plaintext.decodeToString())
        assertContentEquals(aliceAccount, received.sender.account)
        assertEquals(alice.ownLeaf(groupId), received.sender.index)
        assertTrue(bob.takeChanges().put.isNotEmpty())
    }

    private companion object {
        const val ED25519_KEY_BYTES = 32
        const val ACCOUNT_BYTES = 32
    }
}
