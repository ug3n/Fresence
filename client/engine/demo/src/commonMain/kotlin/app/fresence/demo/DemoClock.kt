package app.fresence.demo

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

val DEMO_START: Instant = Instant.parse("2026-11-08T12:00:00Z")

class DemoClock(start: Instant = DEMO_START) : Clock {
    private var current = start

    override fun now(): Instant = current

    fun advance(by: Duration) {
        current += by
    }
}
