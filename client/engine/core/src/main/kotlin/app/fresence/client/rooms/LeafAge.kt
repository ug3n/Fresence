package app.fresence.client.rooms

import app.fresence.mls.Processed
import fresence.local.v1.GroupRow
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val LEAF_LIFETIME = 7.days

internal fun renewedRow(now: Instant) = GroupRow(leaf_renewed_at = now.toEpochMilliseconds())

internal fun GroupRow.leafDue(now: Instant, epochSends: Long, sendsPerLeaf: Long): Boolean {
    val age = now - Instant.fromEpochMilliseconds(leaf_renewed_at)
    val stampedByClockAhead = age.isNegative()
    return !leaving && (stampedByClockAhead || age >= LEAF_LIFETIME || epochSends >= sendsPerLeaf)
}

internal fun GroupRow.after(event: LogEvent, now: Instant): GroupRow {
    val own = event.processed as? Processed.OwnCommitMerged
    val added = event.addsLeaf && (own != null || event.processed is Processed.Commit)
    return copy(
        last_add_seq = if (added) event.seq else last_add_seq,
        own_add_seq = if (added && own != null) event.seq else own_add_seq,
        own_add_accounts = if (added && own != null) event.added.toList() else own_add_accounts,
        leaf_renewed_at = if (own?.path == true) now.toEpochMilliseconds() else leaf_renewed_at,
    )
}
