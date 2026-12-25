package app.fresence.uikit

import app.fresence.media.Live
import app.fresence.media.LiveCounters
import kotlin.test.assertTrue

/**
 * Takes the [LiveCounters] when the flow starts; [assertClosed] after it fails when more players, decoders, view models or
 * scopes are open than at the start, beyond the [stillOpen] the flow leaves open on purpose, or when a kind was closed more often than opened.
 */
internal class ClosedAfterFlow(private val stillOpen: Map<Live, Int> = emptyMap()) {
    private val before = LiveCounters.snapshot()

    fun assertClosed(what: String, stillOpen: Map<Live, Int> = this.stillOpen) {
        val after = LiveCounters.snapshot()
        val leaked = Live.entries.filter { after.getValue(it) - before.getValue(it) > (stillOpen[it] ?: 0) }
        val doubled = Live.entries.filter { after.getValue(it) < 0 }
        assertTrue(leaked.isEmpty() && doubled.isEmpty(), "open before $before, after $after; leaked $leaked, closed twice $doubled; $what")
    }
}
