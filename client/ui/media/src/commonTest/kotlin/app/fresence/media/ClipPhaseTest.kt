package app.fresence.media

import app.fresence.media.ClipEvent.PlayerEnded
import app.fresence.media.ClipEvent.PlayerFailed
import app.fresence.media.ClipEvent.PlayerReached
import app.fresence.media.ClipEvent.Restarted
import app.fresence.media.ClipEvent.SeekBegan
import app.fresence.media.ClipEvent.SeekMoved
import app.fresence.media.ClipEvent.SeekReleased
import app.fresence.media.ClipEvent.Stepped
import app.fresence.media.ClipEvent.TileClosing
import app.fresence.media.ClipEvent.TileReopened
import app.fresence.media.ClipEvent.Toggle
import app.fresence.media.ClipPhase.Ended
import app.fresence.media.ClipPhase.Failed
import app.fresence.media.ClipPhase.Paused
import app.fresence.media.ClipPhase.Playing
import app.fresence.media.ClipPhase.Seeking
import app.fresence.media.ClipPhase.Suspended
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ClipPhaseTest {
    private val zero = Duration.ZERO
    private val one = 1.seconds
    private val two = 2.seconds
    private val three = 3.seconds

    private fun ClipPhase.after(vararg events: ClipEvent): ClipPhase = events.fold(this) { phase, event -> phase.on(event) }

    private val phases: List<ClipPhase> = listOf(
        Playing(one),
        Paused(one),
        Seeking(one, 5, dragging = true, reached = false, resume = true),
        Seeking(one, 5, dragging = true, reached = true, resume = false),
        Seeking(one, 5, dragging = false, reached = false, resume = true),
        Suspended(one, resume = true),
        Ended(heldLast = true),
        Failed,
    )

    private val events: List<ClipEvent> = listOf(
        Toggle(two),
        SeekBegan(two, 6),
        SeekMoved(two, 6),
        SeekReleased,
        PlayerReached(5, three),
        PlayerReached(4, three),
        PlayerEnded(onLast = true),
        PlayerFailed,
        TileClosing(two),
        TileReopened,
        Restarted(two),
        Stepped,
    )

    private val common: List<Pair<ClipEvent, ClipPhase>> = listOf(
        PlayerFailed to Failed,
        PlayerEnded(onLast = true) to Ended(heldLast = true),
        Restarted(two) to Playing(two),
        Stepped to Playing(zero),
    )

    private val edges: Map<Pair<ClipPhase, ClipEvent>, ClipPhase> = buildMap {
        for (phase in phases.take(6)) common.forEach { (event, to) -> put(phase to event, to) }
        for (phase in phases.subList(6, 8)) {
            put(phase to Restarted(two), Playing(two))
            put(phase to Stepped, Playing(zero))
        }

        put(phases[0] to Toggle(two), Paused(two))
        put(phases[0] to SeekBegan(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = true))
        put(phases[0] to TileClosing(two), Suspended(two, resume = true))

        put(phases[1] to Toggle(two), Playing(one))
        put(phases[1] to SeekBegan(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = false))
        put(phases[1] to TileClosing(two), Suspended(two, resume = false))

        put(phases[2] to Toggle(two), Seeking(one, 5, dragging = true, reached = false, resume = false))
        put(phases[2] to SeekBegan(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = true))
        put(phases[2] to SeekMoved(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = true))
        put(phases[2] to SeekReleased, Seeking(one, 5, dragging = false, reached = false, resume = true))
        put(phases[2] to PlayerReached(5, three), Seeking(one, 5, dragging = true, reached = true, resume = true))
        put(phases[2] to TileClosing(two), Suspended(two, resume = true))

        put(phases[3] to Toggle(two), Seeking(one, 5, dragging = true, reached = true, resume = true))
        put(phases[3] to SeekBegan(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = false))
        put(phases[3] to SeekMoved(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = false))
        put(phases[3] to SeekReleased, Paused(one))
        put(phases[3] to TileClosing(two), Suspended(two, resume = false))

        put(phases[4] to Toggle(two), Seeking(one, 5, dragging = false, reached = false, resume = false))
        put(phases[4] to SeekBegan(two, 6), Seeking(two, 6, dragging = true, reached = false, resume = true))
        put(phases[4] to PlayerReached(5, three), Playing(three))
        put(phases[4] to TileClosing(two), Suspended(two, resume = true))

        put(phases[5] to TileReopened, Playing(one))
    }

    @Test
    fun everyPhaseAndEventFollowsTheEdgeTable() {
        for (phase in phases) {
            for (event in events) {
                assertEquals(edges[phase to event] ?: phase, phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun aPauseIsOnePhaseNotAFrameBehind() {
        assertEquals(Paused(two), Playing(zero).on(Toggle(two)))
        assertEquals(Playing(two), Playing(zero).after(Toggle(two), Toggle(three)))
    }

    @Test
    fun aSeekReleaseResumesOnlyWhenThePlayerReachedTheFrame() {
        val released = Playing(zero).after(SeekBegan(two, 1), SeekReleased)
        assertEquals(Seeking(two, 1, dragging = false, reached = false, resume = true), released)
        assertEquals(Playing(two), released.on(PlayerReached(1, two)))
        assertEquals(Paused(two), Paused(zero).after(SeekBegan(two, 1), SeekReleased, PlayerReached(1, two)))
    }

    @Test
    fun aFrameReachedWhileTheFingerIsDownResumesOnRelease() {
        val held = Playing(zero).after(SeekBegan(one, 1), SeekMoved(two, 2), PlayerReached(2, two))
        assertEquals(Seeking(two, 2, dragging = true, reached = true, resume = true), held)
        assertEquals(Playing(two), held.on(SeekReleased))
    }

    @Test
    fun aReportOfASupersededSeekIsIgnored() {
        val moved = Playing(zero).after(SeekBegan(one, 1), SeekMoved(two, 2))
        assertEquals(moved, moved.on(PlayerReached(1, one)))
        val released = moved.on(SeekReleased)
        assertEquals(released, released.on(PlayerReached(1, one)))
        val tappedTwice = Playing(zero).after(SeekBegan(one, 1), SeekReleased, SeekBegan(one, 2), SeekReleased)
        assertEquals(Playing(one), tappedTwice.after(PlayerReached(1, one), PlayerReached(2, one)))
    }

    @Test
    fun aClosingTileSuspendsTheClipAndAReopenResumesIt() {
        assertEquals(Suspended(two, resume = true), Playing(zero).on(TileClosing(two)))
        assertEquals(Playing(two), Playing(zero).after(TileClosing(two), TileReopened))
        assertEquals(Paused(two), Paused(zero).after(TileClosing(two), TileReopened))
        assertEquals(Paused(two), Paused(zero).after(SeekBegan(one, 1), TileClosing(two), TileReopened))
        assertEquals(Ended(heldLast = false), Ended(heldLast = false).after(TileClosing(two), TileReopened))
    }

    @Test
    fun aRestartLeavesEndedAndFailed() {
        assertEquals(Playing(one), Ended(heldLast = true).on(Restarted(one)))
        assertEquals(Playing(one), Failed.on(Restarted(one)))
        assertEquals(Playing(zero), Failed.on(Stepped))
    }
}
