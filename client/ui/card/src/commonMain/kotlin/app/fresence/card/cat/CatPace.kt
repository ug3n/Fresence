package app.fresence.card.cat

import kotlin.math.ln
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// The wait is memoryless, so starting it over when the person comes back is the same as adding up the time they watch.
private val MeanWatch = 75.seconds

class CatPace private constructor(val watch: (Random) -> Duration, val rest: (CatReason) -> Duration) {
    companion object {
        val Rare = CatPace(
            watch = { MeanWatch * -ln(1 - it.nextDouble()) },
            rest = { reason ->
                when (reason) {
                    CatReason.QUIET -> 90.minutes
                    CatReason.CAME_ONLINE -> 1.hours
                }
            },
        )
        val Often = CatPace(watch = { 4.seconds }, rest = { 1.minutes })
    }
}
