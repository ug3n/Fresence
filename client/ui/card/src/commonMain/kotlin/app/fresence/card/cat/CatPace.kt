package app.fresence.card.cat

import kotlin.math.ln
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val MeanCalm = 2.minutes

class CatPace private constructor(val calm: (Random) -> Duration, val rest: (CatReason) -> Duration) {
    companion object {
        val Rare = CatPace(
            calm = { MeanCalm * -ln(1 - it.nextDouble()) },
            rest = { reason ->
                when (reason) {
                    CatReason.QUIET -> 4.hours
                    CatReason.CAME_ONLINE -> 1.hours
                }
            },
        )
        val Often = CatPace(calm = { 4.seconds }, rest = { 1.minutes })
    }
}
