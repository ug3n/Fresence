package app.fresence.client.pushed

import fresence.content.v1.Element
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private fun values(vararg pushed: Pair<String, String>) =
    pushed.associate { (name, text) -> name to Element(id = name, value_ = Value(text = TextValue(text = text))) }

class PushedReleaseTest {
    private var release = PushedRelease(emptyMap(), 0.seconds)

    private fun step(latest: Map<String, Element>, now: Duration, gap: Duration = RELEASE_GAP): Duration? {
        release = release.step(latest, now, gap)
        return release.wait
    }

    @Test
    fun aHundredValuesInASecondReleaseTheFirstAndTheLast() {
        val seen = mutableListOf<Map<String, Element>>()
        for (n in 0 until 100) {
            step(values("build" to "v$n"), (n * 10).milliseconds)
            if (release.shown != seen.lastOrNull()) seen += release.shown
        }
        step(values("build" to "v99"), 5.seconds)
        seen += release.shown

        assertEquals(listOf(values("build" to "v0"), values("build" to "v99")), seen)
    }

    @Test
    fun aHeldValueTellsWhenItMayGo() {
        assertEquals(null, step(values("build" to "a"), 10.seconds))

        assertEquals(3.seconds, step(values("build" to "b"), 12.seconds))
        assertEquals(null, step(values("build" to "b"), 15.seconds))
        assertEquals(values("build" to "b"), release.shown)
    }

    @Test
    fun namesDoNotHoldEachOther() {
        step(values("build" to "a"), 10.seconds)

        step(values("build" to "a", "pulse" to "72"), 11.seconds)

        assertEquals(values("build" to "a", "pulse" to "72"), release.shown)
    }

    @Test
    fun withNoGapWhileNothingIsSentTheLastValueIsTheOneShown() {
        step(values("build" to "a"), 10.seconds)

        step(values("build" to "b"), 11.seconds, gap = 0.seconds)

        assertEquals(values("build" to "b"), release.shown)
    }

    @Test
    fun aClearedValueLeavesAtOnceAndItsNameStillWaits() {
        step(values("build" to "a"), 10.seconds)

        step(values(), 11.seconds)
        assertEquals(values(), release.shown)

        assertEquals(3.seconds, step(values("build" to "b"), 12.seconds))
        assertEquals(values(), release.shown)
    }
}
