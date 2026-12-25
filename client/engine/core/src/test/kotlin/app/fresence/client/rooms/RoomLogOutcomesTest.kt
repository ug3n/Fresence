package app.fresence.client.rooms

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.RefusalNames
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningDeviceKey
import app.fresence.client.crypto.SigningKey
import app.fresence.client.identity.Check
import app.fresence.client.identity.LeafFacts
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.mls.CommitIntent
import app.fresence.mls.CommitView
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.model.AccountId
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.rooms.v1.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private val outcomesKey = aesKey()
private val outcomesGroup = ByteArray(32) { 9 }
private val OUTCOMES_STAMP = com.squareup.wire.Instant.ofEpochSecond(1)
private val OUTCOMES_CIPHER = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { outcomesKey }

private object OutcomesAccept : GroupRules {
    override fun commit(commit: CommitView) = Verdict.Accept

    override fun welcome(welcome: WelcomeView) = Verdict.Accept

    override fun application(sender: Leaf) = Verdict.Accept
}

private object OutcomesFacts : LeafFacts {
    override fun added(leaf: Leaf) = Check.HOLDS

    override fun gone(leaf: Leaf) = Check.REFUSED

    override fun message(leaf: Leaf) = Check.HOLDS

    override fun missed() = emptySet<AccountId>()
}

private fun outcomesFile() = File(tempDir(), "mls.db")

private fun outcomesOpen(account: String, file: File = outcomesFile()) = MlsCrypto.open(
    account.encodeToByteArray().copyOf(32),
    SigningDeviceKey(SigningKey.generate(SecureRandomSource())),
    emptyList(),
    MlsStore(file, OUTCOMES_CIPHER, RecordingLogger()),
    Dispatchers.Default,
)

private fun outcomesText(name: String) = Content(card = Card(name = name)).encode()

private suspend fun outcomesPair(): Pair<MlsCrypto, MlsCrypto> {
    val alice = outcomesOpen("alice")
    val bob = outcomesOpen("bob")
    alice.createGroup(outcomesGroup)
    val added = alice.commit(outcomesGroup, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
    alice.process(outcomesGroup, 1, added.commit, OutcomesAccept)
    bob.join(added.welcome!!, 1, OutcomesAccept)
    return alice to bob
}

private fun outcomesEntry(seq: Long, epoch: Long, wire: ByteArray) = LogEntry(seq = seq, epoch = epoch, at = OUTCOMES_STAMP, message = wire.toByteString())

class RoomLogOutcomesTest {
    @Test
    fun aCommitOfAnEpochTheGroupAlreadyLeftIsAStaleCommit() = runTest {
        val (alice, bob) = outcomesPair()
        val commit = alice.commit(outcomesGroup, CommitIntent(emptyList(), emptyList(), null, true))
        alice.process(outcomesGroup, 2, commit.commit, OutcomesAccept)
        bob.process(outcomesGroup, 2, commit.commit, OutcomesAccept)

        assertEquals(Processed.StaleCommit, bob.process(outcomesGroup, 3, commit.commit, OutcomesAccept))
        assertEquals(3L, bob.cursor(outcomesGroup))
        assertNull(bob.broken(outcomesGroup))
    }

    @Test
    fun anApplicationMessageReadTwiceIsADuplicate() = runTest {
        val (alice, bob) = outcomesPair()
        val sent = alice.send(outcomesGroup, outcomesText("once"))

        assertIs<Processed.Application>(bob.process(outcomesGroup, 2, sent.wire, OutcomesAccept))
        assertEquals(Processed.Duplicate, bob.process(outcomesGroup, 3, sent.wire, OutcomesAccept))
    }

    @Test
    fun aDeviceReadingItsOwnMessageFromTheLogGetsItBackAsOwnMessage() = runTest {
        val (alice, bob) = outcomesPair()
        val sent = alice.send(outcomesGroup, outcomesText("mine"))

        val echoed = alice.process(outcomesGroup, 2, sent.wire, OutcomesAccept)

        assertIs<Processed.OwnMessage>(echoed)
        assertEquals(2L, alice.cursor(outcomesGroup))
        assertIs<Processed.Application>(bob.process(outcomesGroup, 2, sent.wire, OutcomesAccept))
    }

    @Test
    fun anApplicationMessageOfAnOlderEpochIsEpochTooOldAndTheLogSkipsIt() = runTest {
        val (alice, bob) = outcomesPair()
        val late = alice.send(outcomesGroup, outcomesText("late"))
        val commit = alice.commit(outcomesGroup, CommitIntent(emptyList(), emptyList(), null, true))
        alice.process(outcomesGroup, 2, commit.commit, OutcomesAccept)
        bob.process(outcomesGroup, 2, commit.commit, OutcomesAccept)
        val skips = mutableListOf<Pair<Long, String?>>()

        assertEquals(Processed.EpochTooOld, bob.process(outcomesGroup, 3, late.wire, OutcomesAccept))
        val run = RoomLog(bob, { OutcomesFacts }, { true }, skipped = { seq, reason, _ -> skips += seq to reason })
            .run(outcomesGroup, listOf(outcomesEntry(3, late.epoch, late.wire)))

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(listOf<Pair<Long, String?>>(3L to "epoch_too_old"), skips)
        assertEquals(3L, bob.cursor(outcomesGroup))
    }

    @Test
    fun twoMembersOnDifferentHistoriesExchangeAMessageAndBothShowTheRoomDivergedAndNothingElseChanges() = runTest {
        val alice = outcomesOpen("alice")
        val dave = outcomesOpen("dave")
        alice.createGroup(outcomesGroup)
        dave.createGroup(outcomesGroup)
        val added = alice.commit(
            outcomesGroup,
            CommitIntent(add = outcomesOpen("bob").keyPackages(1), remove = emptyList(), extensions = null, updatePath = false),
        )
        alice.process(outcomesGroup, 1, added.commit, OutcomesAccept)
        val fromDave = outcomesOpen("erin").let {
            dave.commit(outcomesGroup, CommitIntent(add = it.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        }
        dave.process(outcomesGroup, 1, fromDave.commit, OutcomesAccept)
        val hello = alice.send(outcomesGroup, outcomesText("hello"))
        val reply = dave.send(outcomesGroup, outcomesText("reply"))
        val seen = mutableMapOf<String, MutableList<Triple<Long, Refusal, Boolean>>>()
        val reader = { who: String, crypto: MlsCrypto ->
            RoomLog(crypto, { OutcomesFacts }, { true }, refused = { seq, code, diverged ->
                seen.getOrPut(who) { mutableListOf() } +=
                    Triple(seq, code, diverged)
            })
        }

        val daveRun = reader("dave", dave).run(outcomesGroup, listOf(outcomesEntry(2, hello.epoch, hello.wire)))
        val aliceRun = reader("alice", alice).run(outcomesGroup, listOf(outcomesEntry(2, reply.epoch, reply.wire)))

        assertEquals(LogEnding.Done, daveRun.ending)
        assertEquals(LogEnding.Done, aliceRun.ending)
        assertEquals(listOf(Triple(2L, Refusal.EPOCH_TAG_MISMATCH, true)), seen["dave"]?.toList())
        assertEquals(listOf(Triple(2L, Refusal.EPOCH_TAG_MISMATCH, true)), seen["alice"]?.toList())
        assertNull(dave.broken(outcomesGroup))
        assertNull(alice.broken(outcomesGroup))
        assertEquals(1UL, alice.epoch(outcomesGroup))
        assertEquals(1UL, dave.epoch(outcomesGroup))
    }

    @Test
    fun aStoredBrokenReasonIsReadBackAfterARestart() = runTest {
        val path = outcomesFile()
        val (alice, bob) = outcomesOpen("alice") to outcomesOpen("bob", path)
        alice.createGroup(outcomesGroup)
        val added = alice.commit(outcomesGroup, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(outcomesGroup, 1, added.commit, OutcomesAccept)
        bob.join(added.welcome!!, 1, OutcomesAccept)
        val sent = alice.send(outcomesGroup, outcomesText("late"))

        val run = RoomLog(bob, { OutcomesFacts }, { true }).run(outcomesGroup, listOf(outcomesEntry(5, sent.epoch, sent.wire)), expiredSeq = 4)
        val broken = (run.ending as LogEnding.Broken).reason
        val restarted = outcomesOpen("bob", path)

        assertEquals(Refusal.BEHIND_LOG, restarted.broken(outcomesGroup))
        assertEquals("behind_log", RefusalNames.of(broken))
        assertEquals(broken, RefusalNames.parse(RefusalNames.of(broken)))
    }

    @Test
    fun aNameTheCurrentListDoesNotKnowIsNotAReasonAndAKnownOneRoundTrips() {
        assertNull(RefusalNames.parse("a_reason_added_by_a_later_release"))
        Refusal.entries.forEach { assertEquals(it, RefusalNames.parse(RefusalNames.of(it))) }
    }
}
