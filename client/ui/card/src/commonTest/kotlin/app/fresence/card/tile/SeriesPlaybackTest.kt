package app.fresence.card.tile

import app.fresence.media.ClipPhase
import app.fresence.media.MediaStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class SeriesPlaybackTest {
    private fun playback(seekable: Boolean = true, count: Int = 1) = SeriesPlayback("clip", { 0 }, { count }, seekable, { true }, {}, { false }) {}

    @Test
    fun scrubbingIsOnlyOfferedWhilePaused() {
        val playback = playback()
        assertFalse(playback.scrubbable)
        playback.togglePause()
        assertTrue(playback.scrubbable)
        playback.togglePause()
        assertFalse(playback.scrubbable)
    }

    @Test
    fun finishedSingleClipWaitsForReplayInsteadOfLooping() {
        val playback = playback()
        playback.finish()
        assertTrue(playback.ended)
        assertEquals(0, playback.restarts)
        playback.togglePause()
        assertFalse(playback.ended)
        assertEquals(1, playback.restarts)
    }

    @Test
    fun writingPausedSendsToggle() {
        val playback = playback()
        playback.position = 3.seconds
        playback.pauseTo(true)
        assertEquals(ClipPhase.Paused(3.seconds), playback.phase)
        playback.pauseTo(true)
        assertEquals(ClipPhase.Paused(3.seconds), playback.phase)
    }

    @Test
    fun aReleasedSeekResumesOnlyOnThePlayersReport() {
        val playback = playback()
        playback.length = 10.seconds
        playback.beginSeek(0.5f)
        val request = assertNotNull(playback.seekRequest)
        playback.finishSeek()
        assertEquals(5.seconds, playback.seek)
        playback.reached(request.id - 1, 5.seconds)
        assertEquals(5.seconds, playback.seek)
        playback.reached(request.id, 5.seconds)
        assertNull(playback.seek)
        assertEquals(ClipPhase.Playing(5.seconds), playback.phase)
    }

    @Test
    fun aClipKeepsItsPhaseAndPositionForTheNextHostUntilItsViewerCloses() {
        val store = MediaStore()
        val first = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        first.length = 10.seconds
        first.position = 4.seconds
        first.pauseTo(true)
        val next = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        assertEquals(4.seconds, next.position)
        assertTrue(next.paused)
        next.closing()
        val reopened = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        assertEquals(Duration.ZERO, reopened.position)
        assertFalse(reopened.paused)
    }

    @Test
    fun anEndedClipStaysEndedWhenItsViewerOpensAgain() {
        val store = MediaStore()
        val first = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        first.finish()
        store.players.of("clip.mp4").ended = true
        first.closing()
        val reopened = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        assertTrue(reopened.ended)
        assertTrue(reopened.keptEnded)
    }

    @Test
    fun anEndedClipWhoseTilePlaysItAgainOpensPlayingInsteadOfEnded() {
        val store = MediaStore()
        val first = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        first.length = 10.seconds
        first.finish()
        store.players.of("clip.mp4").ended = true
        first.closing()
        store.players.rewindEnded("clip.mp4")
        val reopened = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        assertFalse(reopened.ended)
        assertFalse(reopened.keptEnded)
        assertEquals(Duration.ZERO, reopened.length)
    }

    @Test
    fun aTilePlayingAClipKeepsAPausedViewersPhaseAndPosition() {
        val store = MediaStore()
        val first = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        first.length = 10.seconds
        first.position = 4.seconds
        first.pauseTo(true)
        store.players.rewindEnded("clip.mp4")
        val next = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }, store.open("clip", "clip.mp4")) {}
        assertEquals(4.seconds, next.position)
        assertTrue(next.paused)
    }

    @Test
    fun singleClipWithoutPauseControlsStillLoops() {
        val playback = playback(seekable = false)
        playback.finish()
        assertFalse(playback.ended)
        assertEquals(1, playback.restarts)
    }
}
