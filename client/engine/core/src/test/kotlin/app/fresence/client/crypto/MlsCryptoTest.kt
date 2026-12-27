package app.fresence.client.crypto

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.fresence.client.RecordingLogger
import app.fresence.client.TestPace
import app.fresence.client.aesKey
import app.fresence.client.runtime.Pace
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.client.tempDir
import app.fresence.client.vectorText
import app.fresence.mls.CommitIntent
import app.fresence.mls.CommitView
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

private val key = aesKey()
private val groupId = ByteArray(32) { 7 }

private object AcceptAll : GroupRules {
    override fun commit(commit: CommitView) = Verdict.Accept

    override fun welcome(welcome: WelcomeView) = Verdict.Accept

    override fun application(sender: Leaf) = Verdict.Accept
}

private fun store(file: File = File(tempDir(), "mls.db")) = MlsStore(file, AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger())

private fun open(account: String, store: MlsStore, pace: Pace = Pace.Real) = MlsCrypto.open(
    account.encodeToByteArray().copyOf(32),
    SigningDeviceKey(SigningKey.generate(SecureRandomSource())),
    emptyList(),
    store,
    Dispatchers.Default,
    pace,
)

private class CountingDriver : SQLiteDriver {
    private val bundled = BundledSQLiteDriver()
    var opened = 0

    override fun open(fileName: String): SQLiteConnection = bundled.open(fileName).also { opened++ }
}

private suspend fun MlsCrypto.receive(wire: ByteArray) = assertIs<Processed.Application>(process(groupId, 1, wire, AcceptAll)).plaintext.decodeToString()

private const val STAGED = "staged"
private val stagedId = groupId.toByteString()
private val cipher = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }

private fun stagedRow(value: ByteString?) = listOf(RowWrite(STAGED, stagedId, value))

private class CrashAt(val at: Int) {
    var writes = 0
    var armed = false
    val hook = {
        if (armed && ++writes == at) error("crash")
    }
}

class MlsCryptoTest {
    private suspend fun stagedCommitCrashedAt(at: Int, op: suspend (MlsCrypto, Committed) -> Unit): Pair<Int, Boolean> {
        val file = File(tempDir(), "mls.db")
        val crash = CrashAt(at)
        val account = "alice".encodeToByteArray().copyOf(32)
        val aliceKey = SigningDeviceKey(SigningKey.generate(SecureRandomSource()))
        val alice = MlsCrypto.open(account, aliceKey, emptyList(), MlsStore(file, cipher, RecordingLogger(), crash.hook), Dispatchers.Default)
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val intent = CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false)
        val committed = alice.commit(groupId, intent, byteArrayOf(1)) { stagedRow("request".encodeToByteArray().toByteString()) }
        crash.armed = true
        runCatching { op(alice, committed) }
        val seen = crash.writes
        val reopenedStore = MlsStore(file, cipher, RecordingLogger())
        val reopened = MlsCrypto.open(account, aliceKey, emptyList(), reopenedStore, Dispatchers.Default)
        val staged = reopenedStore.row(STAGED, stagedId) != null
        assertEquals(reopened.commitTag(groupId) != null, staged, "crash at write $at: staged request iff pending commit")
        return seen to staged
    }

    @Test
    fun aCrashAtAnyWriteOfClearingAPendingCommitKeepsItAndItsRequestTogether() = runTest {
        val clear: suspend (MlsCrypto, Committed) -> Unit = { alice, _ -> alice.clearPendingCommit(groupId, stagedRow(null)) }
        val total = stagedCommitCrashedAt(Int.MAX_VALUE, clear).first
        assertTrue(total > 1, "a clear is written in several steps, saw $total")
        for (k in 1..total) stagedCommitCrashedAt(k, clear)
    }

    @Test
    fun aCrashAtAnyWriteOfMergingTheOwnCommitKeepsItsRequestAndThePendingCommitTogether() = runTest {
        val merge: suspend (MlsCrypto, Committed) -> Unit = { alice, committed ->
            assertIs<Processed.OwnCommitMerged>(alice.process(groupId, 1, committed.commit, AcceptAll) { _, _ -> stagedRow(null) })
        }
        val total = stagedCommitCrashedAt(Int.MAX_VALUE, merge).first
        assertTrue(total > 1, "a merge is written in several steps, saw $total")
        for (k in 1..total) stagedCommitCrashedAt(k, merge)
    }

    @Test
    fun aRestartFromTheStateFileContinuesTheGroupAndTheSenderRatchet() = runTest {
        val file = File(tempDir(), "mls.db")
        val bobStore = store()
        val bob = open("bob", bobStore)
        val aliceKey = SigningDeviceKey(SigningKey.generate(SecureRandomSource()))
        val account = "alice".encodeToByteArray().copyOf(32)
        val alice = MlsCrypto.open(account, aliceKey, emptyList(), store(file), Dispatchers.Default)

        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        assertIs<Processed.OwnCommitMerged>(alice.process(groupId, 1, added.commit, AcceptAll))
        bob.join(added.welcome!!, 0, AcceptAll)
        assertEquals("one", bob.receive(alice.send(groupId, "one".encodeToByteArray()).wire))

        val reopened = MlsCrypto.open(account, aliceKey, emptyList(), store(file), Dispatchers.Default)

        assertEquals(alice.epoch(groupId), reopened.epoch(groupId))
        assertEquals("two", bob.receive(reopened.send(groupId, "two".encodeToByteArray()).wire))
    }

    @Test
    fun anOwnLeaveThatWasQueuedAndNeverSentHoldsMessagesOnlyUpToTheNextCommitOfAnyMember() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val update = CommitIntent(add = emptyList(), remove = emptyList(), extensions = null, updatePath = true)

        repeat(2) { bob.proposeLeave(groupId) }
        assertFailsWith<MlsException.OpenMls> { bob.send(groupId, "held".encodeToByteArray()) }
        val own = bob.commit(groupId, update).commit
        assertIs<Processed.Commit>(alice.process(groupId, 2, own, AcceptAll))
        assertIs<Processed.OwnCommitMerged>(bob.process(groupId, 2, own, AcceptAll))
        assertEquals(emptyList(), bob.pendingProposals(groupId))
        bob.proposeLeave(groupId)
        val others = alice.commit(groupId, update).commit
        assertIs<Processed.OwnCommitMerged>(alice.process(groupId, 3, others, AcceptAll))
        assertIs<Processed.Commit>(bob.process(groupId, 3, others, AcceptAll))

        assertEquals(emptyList(), bob.pendingProposals(groupId))
        assertEquals(listOf(2, 2), listOf(alice, bob).map { it.members(groupId).size })
        assertEquals("after", alice.receive(bob.send(groupId, "after".encodeToByteArray()).wire))
    }

    @Test
    fun aSentMessageCarriesTheEpochItWasEncryptedIn() = runTest {
        val alice = open("alice", store())
        alice.createGroup(groupId)

        assertEquals(alice.epoch(groupId).toLong(), alice.send(groupId, "x".encodeToByteArray()).epoch)
        assertEquals(alice.epoch(groupId).toLong(), alice.proposeLeave(groupId).epoch)
    }

    @Test
    fun aCommitCarriesTheEpochItWasBuiltInAndAViewReadsTheGroupInOneCall() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val before = alice.view(groupId)

        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))

        assertEquals(before.epoch, added.epoch)
        assertEquals(alice.epoch(groupId).toLong(), added.epoch)
        assertEquals(1, before.members.size)
        assertEquals(alice.ownLeaf(groupId), before.ownLeaf)
        assertIs<Processed.OwnCommitMerged>(alice.process(groupId, 1, added.commit, AcceptAll))
        assertEquals(added.epoch + 1, alice.view(groupId).epoch)
    }

    @Test
    fun theStandingOfAGroupIsReadAgainOnlyAfterACallThatChangesIt() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val made = alice.commit(groupId, CommitIntent(bob.keyPackages(1), emptyList(), null, true))
        alice.process(groupId, 1, made.commit, AcceptAll)
        bob.join(checkNotNull(made.welcome), 1, AcceptAll)
        val before = bob.standing(groupId)

        bob.process(groupId, 2, alice.send(groupId, byteArrayOf(1)).wire, AcceptAll)
        assertSame(before, bob.standing(groupId))

        val second = alice.commit(groupId, CommitIntent(open("carol", store()).keyPackages(1), emptyList(), null, true))
        bob.process(groupId, 3, second.commit, AcceptAll)
        assertEquals(listOf(2, 3), listOf(before, bob.standing(groupId)).map { it.members.size })

        bob.deleteGroup(groupId, Refusal.GROUP_KIND_MISMATCH)
        assertEquals(Refusal.GROUP_KIND_MISMATCH, bob.standing(groupId).broken)
        assertEquals(emptyList(), bob.standing(groupId).members)
    }

    @Test
    fun theStandingOfAGroupIsReadAgainAfterAFailedWrite() = runTest {
        var failing = false
        val hook = { if (failing) error("disk full") }
        val alice = open("alice", MlsStore(File(tempDir(), "mls.db"), cipher, RecordingLogger(), hook))
        alice.createGroup(groupId)
        assertEquals(1, alice.standing(groupId).members.size)

        failing = true
        assertFailsWith<MlsStateLost> { alice.deleteGroup(groupId) }
        failing = false

        assertEquals(1, alice.standing(groupId).members.size)
    }

    @Test
    fun noBytesLeaveWhenTheStateWriteFails() = runTest {
        val notADir = File(tempDir(), "file").apply { writeText("x") }
        val alice = open("alice", store(File(notADir, "mls.db")))

        assertFailsWith<MlsStateLost> { alice.keyPackages(1) }
    }

    @Test
    fun aDiskThatKeepsFailingIsLoadedFromAgainOnlyAfterTheBackoff() = runTest {
        val pace = TestPace().apply { hold() }
        val driver = CountingDriver()
        var failing = false
        val hook = { if (failing) error("disk full") }
        val alice = open("alice", MlsStore(File(tempDir(), "mls.db"), cipher, RecordingLogger(), hook, driver = driver), pace)
        alice.createGroup(groupId)

        failing = true
        repeat(2) { assertFailsWith<MlsStateLost> { alice.send(groupId, byteArrayOf(1)) } }
        failing = false
        val opened = driver.opened
        repeat(3) { assertFailsWith<MlsStateLost> { alice.epoch(groupId) } }
        assertEquals(opened, driver.opened)

        pace.advance(1.minutes)
        alice.send(groupId, byteArrayOf(2))

        failing = true
        assertFailsWith<MlsStateLost> { alice.send(groupId, byteArrayOf(3)) }
        failing = false
        alice.send(groupId, byteArrayOf(4))
        assertEquals(3, alice.reloads.value)
    }

    @Test
    fun aStateFileThatIsGoneAfterAFailedWriteIsNotLoadedAsAnEmptyDevice() = runTest {
        val file = File(tempDir(), "mls.db")
        var failing = false
        val hook = { if (failing) error("disk full") }
        val alice = open("alice", MlsStore(file, cipher, RecordingLogger(), hook))
        alice.createGroup(groupId)
        failing = true
        assertFailsWith<MlsStateLost> { alice.send(groupId, byteArrayOf(1)) }
        failing = false

        file.delete()

        assertFailsWith<MlsStateLost> { alice.epoch(groupId) }
        assertFalse(file.exists())
    }

    @Test
    fun theStateFileHoldsNoPlaintextOfTheGroupKeys() = runTest {
        val file = File(tempDir(), "mls.db")
        val alice = open("alice", store(file))

        alice.createGroup(groupId)
        alice.send(groupId, "needle-needle-needle".encodeToByteArray())

        assertTrue(!String(file.readBytes(), Charsets.ISO_8859_1).contains("needle-needle-needle"))
    }

    @Test
    fun framingVectors() = runTest {
        val vectors = Json.parseToJsonElement(vectorText("mls/framing")).jsonObject
        val alice = open("alice", store())
        alice.createGroup(groupId)

        val refused = vectors.getValue("refused").jsonArray.map { it.jsonObject }.filter { it.getValue("reason").jsonPrimitive.content == "wire_format" }
        assertTrue(refused.isNotEmpty())
        for (case in refused) {
            val wire = case.getValue("message").jsonPrimitive.content.decodeHex().toByteArray()
            val failure = assertFailsWith<MlsException>(case.getValue("name").jsonPrimitive.content) { alice.process(groupId, 1, wire, AcceptAll) }
            assertTrue(failure is MlsException.NotPrivateMessage || failure is MlsException.Decode, "${case.getValue("name")}: $failure")
        }

        for (case in vectors.getValue("accepted").jsonArray.map { it.jsonObject }) {
            val wire = case.getValue("message").jsonPrimitive.content.decodeHex().toByteArray()
            val id = case.getValue("group_id").jsonPrimitive.content.decodeHex().toByteArray()
            assertFailsWith<MlsException.UnknownGroup>(case.getValue("name").jsonPrimitive.content) { alice.process(id, 1, wire, AcceptAll) }
        }
    }

    @Test
    fun anEchoOfTheOwnMessageIsRecognisedNotAppliedAgain() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)

        assertContentEquals(groupId, bob.join(added.welcome!!, 0, AcceptAll))
        assertIs<Processed.OwnMessage>(alice.process(groupId, 1, alice.send(groupId, "x".encodeToByteArray()).wire, AcceptAll))
    }
}
