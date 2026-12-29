package app.fresence.client.rooms

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.RefusalNames
import app.fresence.client.crypto.instantOf
import app.fresence.client.identity.LeafFacts
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.SystemClock
import app.fresence.client.store.MlsStoreUnreadable
import app.fresence.client.store.RowWrite
import app.fresence.mls.CommitView
import app.fresence.mls.GroupExtension
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.ProposalKind
import app.fresence.mls.Refusal
import app.fresence.mls.Settled
import app.fresence.mls.Verdict
import app.fresence.model.AccountId
import fresence.rooms.v1.LogEntry
import kotlinx.coroutines.CancellationException
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// at is the server time the delivery server stamped on the log entry: one value for every reader of the group.
// holders is set by a commit that keeps this device in the group: the accounts that have a leaf after it.
// leaves reads the group as this entry left it, so it answers only while LogSink.rows runs.
class LogEvent(
    val seq: Long,
    val at: Instant,
    val processed: Processed,
    val addsLeaf: Boolean = false,
    val kickedFrom: String? = null,
    val holders: Set<ByteString>? = null,
    val leafGone: Boolean = false,
    val leafReplacedAt: Long? = null,
    val leaves: () -> List<Leaf> = { emptyList() },
)

sealed interface LogEnding {
    data object Done : LogEnding

    // The chain of a sender is missing: the cursor stays and the entry is processed once the chain is there.
    data object Stalled : LogEnding

    // An entry the device cannot place: the next read that stops there again breaks the group.
    data object Gap : LogEnding

    // Self-removed: the crate deleted the group inside process. A replaced leaf is back by the Welcome of the same commit.
    class Removed(val replaced: Boolean) : LogEnding

    // A refused commit or a log the device cannot continue: the crate holds the refusal as the broken marker.
    class Broken(val reason: Refusal) : LogEnding
}

interface LogSink {
    // The rows one processed entry leaves; they reach the file in the write that moves the cursor past the entry.
    fun rows(group: ByteArray, event: LogEvent): List<RowWrite> = emptyList()

    suspend fun applied(group: ByteArray, events: List<LogEvent>)

    suspend fun gone(group: ByteArray, delete: suspend () -> Unit = {})

    suspend fun left(group: ByteArray) = Unit

    // The rows of the write that marks the group broken.
    suspend fun broken(group: ByteArray): List<RowWrite> = emptyList()

    // The device was loaded from disk again: a run cut short by the failed write never reached `applied`.
    suspend fun reopened(group: ByteArray) = Unit

    object None : LogSink {
        override suspend fun applied(group: ByteArray, events: List<LogEvent>) = Unit

        override suspend fun gone(group: ByteArray, delete: suspend () -> Unit) = delete()
    }
}

internal const val ROWS_FAILED = "rows_failed"

private val HELD_WINDOW = 10.minutes

private sealed interface Step {
    class Done(val processed: Processed, val leafGone: Boolean) : Step

    data object Held : Step
}

private val UNAUTHENTICATED = setOf(Refusal.EPOCH_TAG_MISSING, Refusal.EPOCH_TAG_MALFORMED)

class LogRun(val events: List<LogEvent>, val ending: LogEnding)

class StallWatch {
    private val last = mutableMapOf<ByteString, Pair<Long?, Long>>()
    private val heldSince = mutableMapOf<ByteString, Pair<Long, Duration>>()

    fun repeated(group: ByteArray, cursor: Long?, seq: Long): Boolean {
        val key = group.toByteString()
        val here = cursor to seq
        if (last[key] == here) return true
        last[key] = here
        return false
    }

    fun heldPast(group: ByteArray, seq: Long, now: Duration, window: Duration): Boolean {
        val key = group.toByteString()
        val since = heldSince[key]?.takeIf { it.first == seq }?.second ?: now.also { heldSince[key] = seq to it }
        return now - since >= window
    }

    fun unheld(group: ByteArray) {
        heldSince.remove(group.toByteString())
    }

    fun progressed(group: ByteArray) {
        last.remove(group.toByteString())
        heldSince.remove(group.toByteString())
    }
}

// Processes the log of one room in sequence order, own entries included. The crate moves the cursor in the same write as each
// processed entry, so an interruption or a missing chain stages the entry again from the log. Events carry the sender leaf.
class RoomLog(
    private val crypto: MlsCrypto,
    private val facts: (fresh: Boolean) -> LeafFacts,
    private val refreshChains: suspend (accounts: Set<AccountId>) -> Boolean,
    private val commitRule: (List<GroupExtension>, CommitView, LeafFacts) -> Verdict = RoomRules::commit,
    private val stalls: StallWatch = StallWatch(),
    private val clock: CoreClock = SystemClock,
    private val onHeld: (seq: Long) -> Unit = {},
    private val skipped: (seq: Long, reason: String?, cause: Exception?) -> Unit = { _, _, _ -> },
    private val refused: (seq: Long, code: Refusal, diverged: Boolean) -> Unit = { _, _, _ -> },
    private val own: Leaf? = null,
) {
    // A gap in seq is a replaced entry; only expiry, up to expiredSeq, takes what a reader still needs.
    suspend fun run(groupId: ByteArray, entries: List<LogEntry>, sink: LogSink = LogSink.None, expiredSeq: Long = 0): LogRun {
        val run = read(groupId, entries, sink, expiredSeq)
        val ending = run.ending
        if (ending is LogEnding.Broken) crypto.deleteGroup(groupId, ending.reason, sink.broken(groupId))
        return run
    }

    private suspend fun read(groupId: ByteArray, entries: List<LogEntry>, sink: LogSink, expiredSeq: Long): LogRun {
        var held = crypto.extensions(groupId)
        val events = mutableListOf<LogEvent>()
        if (behind(crypto.cursor(groupId), expiredSeq)) return broken(Refusal.BEHIND_LOG, events)
        for (entry in entries.sortedBy { it.seq }) {
            val step = try {
                process(groupId, entry, held, sink)
            } catch (e: MlsException.CommitUnprocessable) {
                return broken(Refusal.COMMIT_UNPROCESSABLE, events)
            } catch (e: MlsException) {
                skip(groupId, entry.seq, cause = e)
                continue
            }
            if (step !is Step.Done) return stalled(groupId, entry.seq, step, events)
            val processed = step.processed
            val end = settle(groupId, entry, step, events)
            if (end != null) return end
            if (processed is Processed.Commit || processed is Processed.OwnCommitMerged) held = crypto.extensions(groupId)
        }
        stalls.progressed(groupId)
        return LogRun(events, LogEnding.Done)
    }

    private suspend fun stalled(groupId: ByteArray, seq: Long, step: Step?, events: List<LogEvent>): LogRun {
        if (step == null) {
            stalls.unheld(groupId)
            return LogRun(events, LogEnding.Stalled)
        }
        onHeld(seq)
        if (stalls.heldPast(groupId, seq, clock.monotonic(), HELD_WINDOW)) return broken(Refusal.STALLED_NO_PROGRESS, events)
        return LogRun(events, LogEnding.Stalled)
    }

    // The run that ends at this entry; null when the next entry follows.
    private suspend fun settle(groupId: ByteArray, entry: LogEntry, step: Step.Done, events: MutableList<LogEvent>): LogRun? {
        when (val processed = step.processed) {
            is Processed.Refused -> {
                if (processed.code !in UNAUTHENTICATED) {
                    refused(entry.seq, processed.code, false)
                    return broken(processed.code, events)
                }
                skip(groupId, entry.seq, RefusalNames.of(processed.code))
            }
            is Processed.Diverged -> {
                crypto.skip(groupId, entry.seq)
                refused(entry.seq, processed.code, true)
            }
            Processed.EpochTooOld -> skip(groupId, entry.seq, "epoch_too_old")
            Processed.FarFuture, Processed.OwnCommitUnknown -> {
                if (stalls.repeated(groupId, crypto.cursor(groupId), entry.seq)) return broken(Refusal.STALLED_NO_PROGRESS, events)
                return LogRun(events, LogEnding.Gap)
            }
            is Processed.Commit -> {
                events += LogEvent(entry.seq, entry.stamp(), processed)
                if (processed.outcome == Settled.SELF_REMOVED) return LogRun(events, LogEnding.Removed(replaced = !step.leafGone))
            }
            else -> events += LogEvent(entry.seq, entry.stamp(), processed)
        }
        return null
    }

    // Cursor 0 is a device that has just joined: what expired before it read anything was never its to read.
    private fun behind(cursor: Long?, expiredSeq: Long): Boolean = cursor != null && cursor > 0 && cursor < expiredSeq

    private suspend fun skip(groupId: ByteArray, seq: Long, reason: String? = null, cause: MlsException? = null) {
        crypto.skip(groupId, seq)
        skipped(seq, reason, cause)
    }

    private fun broken(reason: Refusal, events: List<LogEvent>) = LogRun(events, LogEnding.Broken(reason))

    private suspend fun process(groupId: ByteArray, entry: LogEntry, held: List<GroupExtension>, sink: LogSink): Step? {
        for (fresh in listOf(false, true)) {
            val leafFacts = facts(fresh)
            var addsLeaf = false
            var kickedFrom: String? = null
            var leafGone = false
            var leafReplacedAt: Long? = null
            val rules = groupRules(
                onCommit = { view ->
                    addsLeaf = view.proposals.any { it.kind is ProposalKind.Add }
                    kickedFrom = if (view.selfRemoved) kickedBy(held, view.extensions) else null
                    leafGone = view.selfRemoved && !view.addsOwnLeaf()
                    leafReplacedAt = view.epoch.toLong().takeIf { view.selfRemoved && !leafGone }
                    commitRule(held, view, leafFacts)
                },
                onWelcome = { Verdict.Refuse(Refusal.GROUP_KIND_MISMATCH) },
                onApplication = { sender -> applicationVerdict(leafFacts, sender) },
            )
            var rowsFailure: Exception? = null
            try {
                val rows = { processed: Processed, leaves: () -> List<Leaf> ->
                    rowsOrNone({ rowsFailure = it }) {
                        val holders = if (processed.keepsGroupAfterCommit()) leaves().mapTo(HashSet()) { it.account.toByteString() } else null
                        sink.rows(groupId, LogEvent(entry.seq, entry.stamp(), processed, addsLeaf, kickedFrom, holders, leafGone, leafReplacedAt, leaves))
                    }
                }
                val processed = crypto.process(groupId, entry.seq, entry.message.toByteArray(), rules, rows)
                rowsFailure?.let { skipped(entry.seq, ROWS_FAILED, it) }
                return Step.Done(processed, leafGone)
            } catch (e: MlsException.Retry) {
                if (!fresh && !refreshChains(leafFacts.missed())) return null
            } catch (e: MlsException.CommitUnprocessable) {
                if (fresh) throw e
            }
        }
        return Step.Held
    }

    private fun CommitView.addsOwnLeaf(): Boolean = proposals.any { proposal -> (proposal.kind as? ProposalKind.Add)?.key?.contentEquals(own?.key) == true }

    // The room's name when the commit is a kick of this account: only a kick moves its entry in the policy.
    private fun kickedBy(held: List<GroupExtension>, after: List<GroupExtension>): String? {
        val me = own?.account?.toByteString() ?: return null
        val policy = policyOf(after) ?: return null
        val kick = policy.kicks[me] ?: return null
        return policy.name.takeIf { kick != policyOf(held)?.kicks?.get(me) }
    }

    private fun policyOf(extensions: List<GroupExtension>): RoomPolicy? =
        extensions.firstOrNull { it.kind == ROOM_POLICY_KIND }?.let { RoomPolicy.decode(it.data, emptyList()) }
}

// An entry whose rows cannot be computed fails the same way on every read, so the cursor passes it without them. A store
// that cannot be read says nothing about the entry: that failure goes on and the entry comes again.
internal fun rowsOrNone(onFailure: (Exception) -> Unit, compute: () -> List<RowWrite>): List<RowWrite> = try {
    compute()
} catch (e: CancellationException) {
    throw e
} catch (e: MlsStoreUnreadable) {
    throw e
} catch (e: Exception) {
    onFailure(e)
    emptyList()
}

private fun Processed.keepsGroupAfterCommit(): Boolean = this is Processed.OwnCommitMerged ||
    (this is Processed.Commit && outcome == Settled.MERGED)

private fun LogEntry.stamp(): Instant = instantOf(checkNotNull(at) { "log entry $seq has no server time" })
