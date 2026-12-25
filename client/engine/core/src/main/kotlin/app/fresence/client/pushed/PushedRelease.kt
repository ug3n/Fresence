package app.fresence.client.pushed

import fresence.content.v1.Element
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val RELEASE_GAP = 5.seconds

// What the publisher may see of the pushed values: a changed value of a name at most once per gap, the last one always.
// A removed name leaves at once. Times are monotonic. wait: how long until the next held value may go, null when none is.
internal class PushedRelease private constructor(val shown: Map<String, Element>, private val releasedAt: Map<String, Duration>, val wait: Duration?) {
    constructor(initial: Map<String, Element>, now: Duration) : this(initial, initial.keys.associateWith { now }, null)

    fun step(latest: Map<String, Element>, now: Duration, gap: Duration = RELEASE_GAP): PushedRelease {
        val at = releasedAt.toMutableMap()
        var next: Duration? = null
        val visible = buildMap {
            for ((name, value) in latest) {
                val held = shown[name]
                val free = at[name]?.let { it + gap - now } ?: Duration.ZERO
                if (held == value) {
                    put(name, value)
                } else if (free <= Duration.ZERO) {
                    put(name, value)
                    at[name] = now
                } else {
                    held?.let { put(name, it) }
                    next = minOf(next ?: free, free)
                }
            }
        }
        return PushedRelease(visible, at, next)
    }
}
