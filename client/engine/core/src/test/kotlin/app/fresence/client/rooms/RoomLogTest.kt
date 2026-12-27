package app.fresence.client.rooms

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningDeviceKey
import app.fresence.client.crypto.SigningKey
import app.fresence.client.delivery.ContentIntake
import app.fresence.client.delivery.ContentStore
import app.fresence.client.identity.Check
import app.fresence.client.identity.LeafFacts
import app.fresence.client.runtime.CoreClock
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.client.tempDir
import app.fresence.mls.CommitIntent
import app.fresence.mls.CommitView
import app.fresence.mls.GroupExtension
import app.fresence.mls.GroupRules
import app.fresence.mls.Leaf
import app.fresence.mls.ProposalKind
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.model.AccountId
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.local.v1.AskedRow
import fresence.local.v1.GroupRow
import fresence.local.v1.OpenJoin
import fresence.rooms.v1.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private class StepClock : CoreClock {
    private var elapsed = Duration.ZERO

    fun advance(by: Duration) {
        elapsed += by
    }

    override fun now() = kotlin.time.Instant.fromEpochSeconds(1_000) + elapsed

    override fun monotonic() = elapsed
}

private val key = aesKey()
private val groupId = ByteArray(32) { 7 }
private val STAMP = com.squareup.wire.Instant.ofEpochSecond(1)

// Wire throws no IOException on either: IllegalStateException on account.content.room_cards{key: "a"},
// DateTimeException on scene.observed_at.seconds = Long.MAX_VALUE.
private val ROOM_CARD_WITHOUT_VALUE = "d202071a0512030a0161".hexToByteArray()
private val TIME_OUT_OF_RANGE = "e2020c1a0a08ffffffffffffffff7f".hexToByteArray()

private object AcceptAll : GroupRules {
    override fun commit(commit: CommitView) = Verdict.Accept

    override fun welcome(welcome: WelcomeView) = Verdict.Accept

    override fun application(sender: Leaf) = Verdict.Accept
}

private object NoFacts : LeafFacts {
    override fun added(leaf: Leaf) = Check.HOLDS

    override fun gone(leaf: Leaf) = Check.REFUSED

    override fun message(leaf: Leaf) = Check.HOLDS

    override fun missed() = emptySet<AccountId>()
}

private fun store() = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger())

private fun open(account: String, store: MlsStore) =
    MlsCrypto.open(account.encodeToByteArray().copyOf(32), SigningDeviceKey(SigningKey.generate(SecureRandomSource())), emptyList(), store, Dispatchers.Default)

class RoomLogTest {
    @Test
    fun anUndecodableEntryIsSkippedAndTheMessagesAfterItStillReachesTheStore() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val first = alice.send(groupId, Content(card = Card(name = "first")).encode())
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { true }, { false })
        val skips = mutableListOf<Long>()
        val log = RoomLog(bob, { NoFacts }, { true }, skipped = { seq, _, _ -> skips += seq })
        val second = alice.send(groupId, Content(card = Card(name = "second")).encode())

        val entries = listOf(
            LogEntry(seq = 1, epoch = first.epoch, at = STAMP, message = first.wire.toByteString()),
            LogEntry(seq = 2, epoch = first.epoch, at = STAMP, message = ByteArray(40) { 3 }.toByteString()),
            LogEntry(seq = 3, epoch = second.epoch, at = STAMP, message = second.wire.toByteString()),
        )

        val run = log.run(groupId, entries, intake)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(listOf(2L), skips)
        assertEquals(3L, bob.cursor(groupId))
        assertEquals("second", content.all(groupId.toByteString()).single().content.card?.name)
    }

    @Test
    fun malformedMessagesOfAMemberDoNotStopTheLogOfTheRoom() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val malformed = listOf(ROOM_CARD_WITHOUT_VALUE, TIME_OUT_OF_RANGE).map { alice.send(groupId, it) }
        val next = alice.send(groupId, Content(card = Card(name = "next")).encode())
        val content = ContentStore(bobStore, RecordingLogger())
        val log = RecordingLogger()
        val intake = ContentIntake(log, content, { true }, { false })

        val entries = (malformed + next).mapIndexed { index, sent ->
            LogEntry(seq = index + 1L, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
        }
        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, entries, intake)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(3L, bob.cursor(groupId))
        assertEquals(listOf("warn:content_unreadable", "warn:content_unreadable"), log.events)
        assertEquals("next", content.all(groupId.toByteString()).single().content.card?.name)
    }

    @Test
    fun aMessageWhoseRowsFailStopsNeitherItsRoomNorTheOtherRooms() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        val otherRoom = ByteArray(32) { 8 }
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { true }, { false })
        val sink = object : LogSink by intake {
            override fun rows(group: ByteArray, event: LogEvent) = if (event.seq == 1L) error("a bug in the content code") else intake.rows(group, event)
        }
        val skips = mutableListOf<Pair<Long, String?>>()
        val log = RoomLog(bob, { NoFacts }, { true }, skipped = { seq, reason, _ -> skips += seq to reason })
        val entries = listOf(groupId, otherRoom).associateWith { room ->
            alice.createGroup(room)
            val added = alice.commit(room, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
            alice.process(room, 1, added.commit, AcceptAll)
            bob.join(added.welcome!!, 0, AcceptAll)
            listOf("first", "second").mapIndexed { index, name ->
                val sent = alice.send(room, Content(card = Card(name = name)).encode())
                LogEntry(seq = index + 1L, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
            }
        }

        for ((room, written) in entries) assertEquals(LogEnding.Done, log.run(room, written, sink).ending)

        assertEquals(listOf<Pair<Long, String?>>(1L to "rows_failed", 1L to "rows_failed"), skips)
        assertEquals(0, bob.reloads.value)
        for (room in entries.keys) {
            assertEquals(2L, bob.cursor(room))
            assertEquals("second", content.all(room.toByteString()).single().content.card?.name)
        }
    }

    @Test
    fun aMessageReadWhileTheStoreFailsIsKeptAndReadAgain() = runTest {
        var failing = false
        val bundled = BundledSQLiteDriver()
        val driver = object : SQLiteDriver {
            override fun open(fileName: String): SQLiteConnection = if (failing) throw SQLiteException("disk I/O error") else bundled.open(fileName)
        }
        val bobStore = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger(), driver = driver)
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { true }, { false })
        val onFailingDisk = object : LogSink by intake {
            override fun rows(group: ByteArray, event: LogEvent): List<RowWrite> {
                failing = true
                return try {
                    intake.rows(group, event)
                } finally {
                    failing = false
                }
            }
        }
        val skips = mutableListOf<Long>()
        val log = RoomLog(bob, { NoFacts }, { true }, skipped = { seq, _, _ -> skips += seq })
        val sent = alice.send(groupId, Content(card = Card(name = "kept")).encode())
        val entries = listOf(LogEntry(seq = 1, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString()))

        assertFailsWith<MlsStateLost> { log.run(groupId, entries, onFailingDisk) }
        val run = log.run(groupId, entries, intake)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(emptyList(), skips)
        assertEquals("kept", content.all(groupId.toByteString()).single().content.card?.name)
    }

    @Test
    fun aCommitAddingAnAccountWithNoHeldChainRefreshesThatAccountAndIsAccepted() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        val carol = open("carol", store())
        alice.createGroup(groupId)
        val first = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, first.commit, AcceptAll)
        bob.join(first.welcome!!, 0, AcceptAll)
        val second = alice.commit(groupId, CommitIntent(add = carol.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        val carolAccount = AccountId("carol".encodeToByteArray().copyOf(32).toByteString())

        val known = mutableSetOf<AccountId>()
        val refreshed = mutableListOf<Set<AccountId>>()
        val facts = { _: Boolean ->
            object : LeafFacts {
                private val missed = LinkedHashSet<AccountId>()

                override fun added(leaf: Leaf): Check {
                    val account = AccountId(leaf.account.toByteString())
                    if (account in known) return Check.HOLDS
                    missed += account
                    return Check.NEEDS_FRESH
                }

                override fun gone(leaf: Leaf) = Check.REFUSED

                override fun message(leaf: Leaf) = Check.HOLDS

                override fun missed(): Set<AccountId> = missed
            }
        }
        val rule = { _: List<GroupExtension>, view: CommitView, leafFacts: LeafFacts ->
            val adds = view.proposals.mapNotNull { it.kind as? ProposalKind.Add }
            if (adds.map { leafFacts.added(Leaf(UInt.MAX_VALUE, it.account, it.key)) }.any { it == Check.NEEDS_FRESH }) Verdict.Retry else Verdict.Accept
        }
        val log = RoomLog(bob, facts, { accounts ->
            refreshed += accounts
            known += accounts
            true
        }, rule)

        val run = log.run(groupId, listOf(LogEntry(seq = 1, epoch = second.epoch, at = STAMP, message = second.commit.toByteString())))

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(listOf(setOf(carolAccount)), refreshed)
    }

    private suspend fun removalOfBob(bobStore: MlsStore, addedBack: Boolean): LogEvent {
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 1, AcceptAll)
        val index = bob.ownLeaf(groupId)
        val own = bob.members(groupId).single { it.index == index }
        val back = if (addedBack) bob.keyPackages(1) else emptyList()
        val removal = alice.commit(groupId, CommitIntent(add = back, remove = listOf(index), extensions = null, updatePath = false))
        val log = RoomLog(bob, { NoFacts }, { true }, commitRule = { _, _, _ -> Verdict.Accept }, own = own)

        val written = mutableListOf<LogEvent>()
        val sink = object : LogSink by LogSink.None {
            override fun rows(group: ByteArray, event: LogEvent) = emptyList<RowWrite>().also { written += event }
        }
        log.run(groupId, listOf(LogEntry(seq = 2, epoch = 1, at = STAMP, message = removal.commit.toByteString())), sink)
        return written.single()
    }

    @Test
    fun aRemovalOfTheOwnLeafEndsTheAsksUnlessTheDeviceIsAlreadyLeaving() = runTest {
        val bobStore = store()

        val event = removalOfBob(bobStore, addedBack = false)

        assertTrue(event.leafGone)
        val asked = AskedInviters(bobStore, StepClock())
        val open = OpenJoin(group_id = groupId.toByteString(), asked_at = STAMP)
        bobStore.writeRows(listOf(asked.asking(groupId.toByteString(), open, null)))
        val written = asked.rows(groupId.toByteString(), GroupRow(leaving = false), event).single()
        assertEquals(listOf(true), AskedRow.ADAPTER.decode(checkNotNull(written.value)).inviters.map { it.ended })
        assertEquals(emptyList(), asked.rows(groupId.toByteString(), GroupRow(leaving = true), event))
    }

    @Test
    fun aReplacedOwnLeafIsNotGone() = runTest {
        assertFalse(removalOfBob(store(), addedBack = true).leafGone)
    }

    @Test
    fun aLogExpiredPastTheCursorBreaksTheGroup() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 1, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "late")).encode())

        val entry = LogEntry(seq = 5, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, listOf(entry), expiredSeq = 4)

        assertEquals(Refusal.BEHIND_LOG, (run.ending as LogEnding.Broken).reason)
        assertEquals(emptyList(), run.events)
        assertEquals(Refusal.BEHIND_LOG, bob.broken(groupId))
    }

    @Test
    fun aMessageOfASenderWhoseChainIsNotHeldYetIsShownOnceTheChainArrives() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "before the chain")).encode())
        val aliceAccount = AccountId("alice".encodeToByteArray().copyOf(32).toByteString())

        val known = mutableSetOf<AccountId>()
        val refreshed = mutableListOf<Set<AccountId>>()
        val facts = { _: Boolean ->
            object : LeafFacts {
                private val missed = LinkedHashSet<AccountId>()

                override fun added(leaf: Leaf) = Check.HOLDS

                override fun gone(leaf: Leaf) = Check.REFUSED

                override fun message(leaf: Leaf): Check {
                    val account = AccountId(leaf.account.toByteString())
                    if (account in known) return Check.HOLDS
                    missed += account
                    return Check.NEEDS_FRESH
                }

                override fun missed(): Set<AccountId> = missed
            }
        }
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { AccountId(it.account.toByteString()) in known }, { false })
        val log = RoomLog(bob, facts, { accounts ->
            refreshed += accounts
            known += accounts
            true
        })

        val run = log.run(groupId, listOf(LogEntry(seq = 1, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())), intake)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(listOf(setOf(aliceAccount)), refreshed)
        assertEquals("before the chain", content.all(groupId.toByteString()).single().content.card?.name)
    }

    @Test
    fun aMessageOfASenderTheFreshChainRefusesAdvancesTheCursorAndStoresNothing() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "refused")).encode())
        val facts = { fresh: Boolean ->
            object : LeafFacts {
                override fun added(leaf: Leaf) = Check.HOLDS

                override fun gone(leaf: Leaf) = Check.REFUSED

                override fun message(leaf: Leaf) = if (fresh) Check.REFUSED else Check.NEEDS_FRESH

                override fun missed() = emptySet<AccountId>()
            }
        }
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { false }, { false })

        val entry = LogEntry(seq = 1, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
        val run = RoomLog(bob, facts, { true }).run(groupId, listOf(entry), intake)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(1L, bob.cursor(groupId))
        assertEquals(emptyList(), content.all(groupId.toByteString()))
    }

    @Test
    fun aMessageOfASenderTheChainCannotBeFetchedForStaysInTheLog() = runTest {
        val bobStore = store()
        val alice = open("alice", store())
        val bob = open("bob", bobStore)
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "waits")).encode())
        val facts = { _: Boolean ->
            object : LeafFacts {
                override fun added(leaf: Leaf) = Check.HOLDS

                override fun gone(leaf: Leaf) = Check.REFUSED

                override fun message(leaf: Leaf) = Check.NEEDS_FRESH

                override fun missed() = emptySet<AccountId>()
            }
        }
        val content = ContentStore(bobStore, RecordingLogger())
        val intake = ContentIntake(RecordingLogger(), content, { false }, { false })

        val entry = LogEntry(seq = 1, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
        val run = RoomLog(bob, facts, { false }).run(groupId, listOf(entry), intake)

        assertEquals(0L, bob.cursor(groupId))
        assertEquals(emptyList(), run.events)
        assertEquals(emptyList(), content.all(groupId.toByteString()))
    }

    @Test
    fun aJoinerThatProcessedNothingReadsALogWhoseOlderEntriesExpired() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "late")).encode())

        val entry = LogEntry(seq = 5, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())
        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, listOf(entry))

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(null, bob.broken(groupId))
    }

    private fun spoiled(wire: ByteArray) = wire.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }

    private suspend fun pair(): Pair<MlsCrypto, MlsCrypto> {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 1, added.commit, AcceptAll)
        bob.join(added.welcome!!, 1, AcceptAll)
        return alice to bob
    }

    @Test
    fun aCommitTheCrateCannotProcessBreaksTheGroupInsteadOfLeavingItStalled() = runTest {
        val (alice, bob) = pair()
        val carol = open("carol", store())
        val commit = alice.commit(groupId, CommitIntent(add = carol.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        val entry = LogEntry(seq = 2, epoch = commit.epoch, at = STAMP, message = spoiled(commit.commit).toByteString())

        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, listOf(entry))

        assertEquals(Refusal.COMMIT_UNPROCESSABLE, (run.ending as LogEnding.Broken).reason)
        assertEquals(Refusal.COMMIT_UNPROCESSABLE, bob.broken(groupId))
    }

    @Test
    fun anApplicationMessageTheCrateCannotProcessIsSkippedAndTheNextOneIsRead() = runTest {
        val (alice, bob) = pair()
        val first = alice.send(groupId, Content(card = Card(name = "first")).encode())
        val second = alice.send(groupId, Content(card = Card(name = "second")).encode())
        val skips = mutableListOf<Long>()
        val entries = listOf(
            LogEntry(seq = 2, epoch = first.epoch, at = STAMP, message = spoiled(first.wire).toByteString()),
            LogEntry(seq = 3, epoch = second.epoch, at = STAMP, message = second.wire.toByteString()),
        )

        val run = RoomLog(bob, { NoFacts }, { true }, skipped = { seq, _, _ -> skips += seq }).run(groupId, entries)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(listOf(2L), skips)
        assertEquals(3L, bob.cursor(groupId))
    }

    private suspend fun missedCommitThenMessage(): Pair<MlsCrypto, List<LogEntry>> {
        val (alice, bob) = pair()
        val carol = open("carol", store())
        val commit = alice.commit(groupId, CommitIntent(add = carol.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 2, commit.commit, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "ahead")).encode())
        return bob to listOf(LogEntry(seq = 2, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString()))
    }

    @Test
    fun aLogThatStallsAtTheSameCursorAndEntryTwiceBreaksTheGroup() = runTest {
        val (bob, entries) = missedCommitThenMessage()
        val log = RoomLog(bob, { NoFacts }, { true }, stalls = StallWatch())

        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        assertEquals(null, bob.broken(groupId))
        assertEquals(Refusal.STALLED_NO_PROGRESS, (log.run(groupId, entries).ending as LogEnding.Broken).reason)
        assertEquals(Refusal.STALLED_NO_PROGRESS, bob.broken(groupId))
    }

    private suspend fun commitAddingCarol(): Pair<MlsCrypto, List<LogEntry>> {
        val (alice, bob) = pair()
        val carol = open("carol", store())
        val commit = alice.commit(groupId, CommitIntent(add = carol.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        return bob to listOf(LogEntry(seq = 2, epoch = commit.epoch, at = STAMP, message = commit.commit.toByteString()))
    }

    @Test
    fun aCommitThatStaysRetryWithFreshChainFactsIsHeldInsideTheWindowAndBreaksTheGroupPastIt() = runTest {
        val (bob, entries) = commitAddingCarol()
        val clock = StepClock()
        val heldSeqs = mutableListOf<Long>()
        val log = RoomLog(bob, { NoFacts }, { true }, { _, _, _ -> Verdict.Retry }, StallWatch(), clock, { heldSeqs += it })

        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        clock.advance(9.minutes)
        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        assertEquals(null, bob.broken(groupId))
        clock.advance(2.minutes)
        assertEquals(Refusal.STALLED_NO_PROGRESS, (log.run(groupId, entries).ending as LogEnding.Broken).reason)
        assertEquals(Refusal.STALLED_NO_PROGRESS, bob.broken(groupId))
        assertEquals(listOf(2L, 2L, 2L), heldSeqs)
    }

    @Test
    fun aHeldCommitWhoseChainArrivesInsideTheWindowIsProcessedAndTheGroupSurvives() = runTest {
        val (bob, entries) = commitAddingCarol()
        val clock = StepClock()
        var chainArrived = false
        val rule = { _: List<GroupExtension>, _: CommitView, _: LeafFacts -> if (chainArrived) Verdict.Accept else Verdict.Retry }
        val log = RoomLog(bob, { NoFacts }, { true }, rule, StallWatch(), clock)

        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        chainArrived = true
        clock.advance(1.minutes)
        assertEquals(LogEnding.Done, log.run(groupId, entries).ending)
        assertEquals(null, bob.broken(groupId))
        clock.advance(30.minutes)
        assertEquals(LogEnding.Done, log.run(groupId, entries).ending)
    }

    @Test
    fun aHeldMarkerDoesNotCountTimeSpentWithNoChainAnswer() = runTest {
        val (bob, entries) = commitAddingCarol()
        val clock = StepClock()
        var online = true
        val log = RoomLog(bob, { NoFacts }, { online }, { _, _, _ -> Verdict.Retry }, StallWatch(), clock)

        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        online = false
        clock.advance(30.minutes)
        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        online = true
        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        assertEquals(null, bob.broken(groupId))
        clock.advance(9.minutes)
        assertEquals(LogEnding.Stalled, log.run(groupId, entries).ending)
        clock.advance(2.minutes)
        assertEquals(Refusal.STALLED_NO_PROGRESS, (log.run(groupId, entries).ending as LogEnding.Broken).reason)
    }

    @Test
    fun progressStartsTheHeldWindowOverForTheSameEntry() {
        val watch = StallWatch()
        assertEquals(false, watch.heldPast(groupId, 2, Duration.ZERO, 10.minutes))
        watch.progressed(groupId)
        assertEquals(false, watch.heldPast(groupId, 2, 11.minutes, 10.minutes))
    }

    @Test
    fun aGapLeftByReplacedEntriesDoesNotBreakTheGroup() = runTest {
        val (alice, bob) = pair()
        val sent = alice.send(groupId, Content(card = Card(name = "late")).encode())
        val gapped = LogEntry(seq = 5, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())

        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, listOf(gapped), expiredSeq = 1)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(null, bob.broken(groupId))
        assertEquals(5, bob.cursor(groupId))
    }

    @Test
    fun aDeviceThatJustJoinedIsNotBehindWhatExpiredBeforeItReadAnything() = runTest {
        val alice = open("alice", store())
        val bob = open("bob", store())
        alice.createGroup(groupId)
        val added = alice.commit(groupId, CommitIntent(add = bob.keyPackages(1), remove = emptyList(), extensions = null, updatePath = false))
        alice.process(groupId, 8, added.commit, AcceptAll)
        bob.join(added.welcome!!, 0, AcceptAll)
        val sent = alice.send(groupId, Content(card = Card(name = "first")).encode())
        val entry = LogEntry(seq = 9, epoch = sent.epoch, at = STAMP, message = sent.wire.toByteString())

        val run = RoomLog(bob, { NoFacts }, { true }).run(groupId, listOf(entry), expiredSeq = 7)

        assertEquals(LogEnding.Done, run.ending)
        assertEquals(null, bob.broken(groupId))
    }
}
