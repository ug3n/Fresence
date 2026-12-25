package app.fresence.client.collect

import fresence.content.v1.Media
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration

private val POSITION_TOLERANCE = 2.seconds

// A position read fresh on every poll would otherwise make each report a changed body.
class SteadyPosition {
    private var anchor: Media? = null
    private var anchorSpeed = 1f

    fun settle(media: Media, speed: Float): Media {
        val previous = anchor
        val unchanged = speed == anchorSpeed && previous != null && previous.sameApartFromPosition(media) && previous.extrapolatesTo(media, speed)
        val kept = if (unchanged) previous else media
        anchor = kept
        anchorSpeed = speed
        return kept
    }
}

private fun Media.withoutPosition() = copy(position = null, position_at = null)

private fun Media.sameApartFromPosition(other: Media) = withoutPosition() == other.withoutPosition()

private fun Media.extrapolatesTo(other: Media, speed: Float): Boolean {
    val from = position?.toKotlinDuration() ?: return false
    val fromAt = position_at ?: return false
    val to = other.position?.toKotlinDuration() ?: return false
    val toAt = other.position_at ?: return false
    val played = if (playing) (toAt.toEpochMilli() - fromAt.toEpochMilli()).milliseconds * speed.toDouble() else Duration.ZERO
    return (from + played - to).absoluteValue <= POSITION_TOLERANCE
}
