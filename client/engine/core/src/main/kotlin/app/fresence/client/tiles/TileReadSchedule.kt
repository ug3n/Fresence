package app.fresence.client.tiles

import app.fresence.model.InputReading
import app.fresence.model.toInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val AT_HAND_SPREAD = 0.1
private const val POWERED_DELAY = 0.2
private const val POWERED_SPREAD = 0.2

/** The least time between two batches of a phone in the pocket. */
internal val BATCH_GAP = 1.hours

/** What of a device decides when it reads. `present` is the owner at it, `online` a connection to the Fresence server. */
internal data class ReadingDevice(
    val present: Boolean,
    val powered: Boolean,
    val phone: Boolean = false,
    val batterySaver: Boolean = false,
    val online: Boolean = true,
) {
    /** A phone on battery with nobody at it: it reads its addresses only in a batch, with something it sends anyway. */
    val pocketed: Boolean get() = phone && !present && !powered

    /**
     * How long after a value got older than its pace `every` this device reads. No device knows who is at which other
     * one, so the delay alone puts the one in use first and a phone in a pocket last. `share` is in 0..1.
     */
    fun delayFor(every: Duration, share: Double): Duration = when {
        present -> every * (AT_HAND_SPREAD * share)
        powered -> every * (POWERED_DELAY + POWERED_SPREAD * share)
        else -> every
    }
}

/** When a value or a failure of any device was read last, null before the first. */
internal val InputReading.readAt: Instant? get() = listOfNotNull(value?.at, failure?.at).maxOrNull()?.toInstant()

/** Before the first read the device at hand does not wait; `noticed` is when this one found nothing. */
internal fun ReadingDevice.dueAt(reading: InputReading, every: Duration, share: Double, noticed: Instant): Instant {
    val last = reading.readAt ?: return if (present) noticed else noticed + delayFor(every, share)
    return last + every + delayFor(every, share)
}
