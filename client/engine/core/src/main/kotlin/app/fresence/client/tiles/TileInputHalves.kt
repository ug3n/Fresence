package app.fresence.client.tiles

import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.InputFailure
import fresence.content.v1.InputProblem
import fresence.content.v1.InputValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.TileInput as InputObject

private const val VALIDITY_PACES = 3
private val LEAST_VALIDITY = 30.minutes
private val LEAST_REPLACE_GAP = 1.minutes

/** How long a value of an address or a line with this pace counts. */
internal fun validityOf(every: Duration): Duration = maxOf(every * VALIDITY_PACES, LEAST_VALIDITY)

/** What one read of an address or a line gave; `data` is a `google.protobuf.Value` as Wire holds it. */
internal sealed interface InputRead {
    class Value(val data: Any?) : InputRead

    class Failed(val problem: InputProblem, val status: Int = 0) : InputRead
}

/** The object of this device after a read at `now`. A failure keeps the value read for the same question. */
internal fun InputObject.after(read: InputRead, asked: Long, now: Instant): InputObject {
    val kept = takeIf { it.asked == asked }
    return when (read) {
        is InputRead.Value -> copy(asked = asked, value_ = InputValue(data_ = read.data, at = now.toWire()), failure = null)
        is InputRead.Failed -> {
            val failure = InputFailure(now.toWire(), read.status, read.problem, since = kept?.failure?.since ?: now.toWire())
            copy(asked = asked, value_ = kept?.value_, failure = failure)
        }
    }
}

/**
 * Whether this is to be written over `written`, the object the log or the queue of this device holds: on a change, and
 * to stamp the same again, at most once a minute. An address is stamped each pace, or another device would find an old
 * value and ask again; a line at half of its validity. Another question goes at once.
 */
internal fun InputObject.replaces(written: InputObject?, every: Duration, address: Boolean, now: Instant): Boolean {
    if (written == null || written.asked != asked) return true
    val at = written.stampedAt() ?: return true
    val age = now - at
    if (age < LEAST_REPLACE_GAP) return false
    return !saysAs(written) || age >= if (address) every else validityOf(every) / 2
}

/** No time in the object is later than the server's time when it leaves the device, so a fast clock blocks no later read. */
internal fun InputObject.leavingAt(now: Instant): InputObject = copy(
    value_ = value_?.let { it.copy(at = it.at?.earlierThan(now)) },
    failure = failure?.let { it.copy(at = it.at?.earlierThan(now), since = it.since?.earlierThan(now)) },
)

private fun com.squareup.wire.Instant.earlierThan(now: Instant) = minOf(this, now.toWire())

private fun InputObject.stampedAt(): Instant? = listOfNotNull(value_?.at, failure?.at).maxOrNull()?.toInstant()

private fun InputObject.saysAs(other: InputObject) = value_?.data_ == other.value_?.data_ &&
    failure?.problem == other.failure?.problem && failure?.status == other.failure?.status
