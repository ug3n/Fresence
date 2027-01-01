package app.fresence.ui.factory

import app.fresence.model.scene.TileSourceState
import fresence.content.v1.InputFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class TileSourceLineTest {
    private val fresh = TileSourceState("fresh", at = Instant.fromEpochSeconds(2_000))
    private val old = TileSourceState("old", at = Instant.fromEpochSeconds(1_000))
    private val failed = TileSourceState("failed", at = Instant.fromEpochSeconds(3_000), failure = InputFailure())
    private val never = TileSourceState("never")

    @Test
    fun theLineSpeaksOfTheOldestRead() {
        assertEquals(old, lineSource(listOf(fresh, old)))
    }

    @Test
    fun aFailedSourceComesBeforeAnOlderOne() {
        assertEquals(failed, lineSource(listOf(old, never, failed)))
    }

    @Test
    fun aSourceNeverReadIsSpokenOfOnlyWhenNoneWasRead() {
        assertEquals(fresh, lineSource(listOf(never, fresh)))
        assertEquals(never, lineSource(listOf(never)))
    }

    @Test
    fun aTileOfNoSourcesHasNoLine() {
        assertNull(lineSource(emptyList()))
    }
}
