package app.fresence.card.tile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.fresence.card.media.GlyphDisc
import app.fresence.card.media.StageGlyphSize
import app.fresence.card.media.StageGlyphTint
import app.fresence.card.media.stageGlyphScrim
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StageGlyphLookTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun thePlayGlyphOverAClipIsReadableOnDarkFurAndOnABrightFrame() {
        for (backdrop in listOf(Color.Black, Color(0xFF3A3530), Color(0xFF808080), Color.White)) {
            val disc = stageGlyphScrim(Color.Black).compositeOver(backdrop)
            val ratio = contrast(StageGlyphTint, disc)
            assertTrue(ratio >= 4.5f, "glyph contrast $ratio over $backdrop")
        }
    }

    private fun playback() = SeriesPlayback("clip", { 0 }, { 1 }, true, { true }, {}, { false }) {}

    @Test
    fun theGlyphFollowsThePlayersOwnPhase() {
        val playback = playback()
        assertNull(playback.glyph())
        playback.togglePause()
        assertEquals(ClipGlyph.Play, playback.glyph())
        playback.togglePause()
        assertNull(playback.glyph())
        playback.finish()
        assertEquals(ClipGlyph.Replay, playback.glyph())
        val broken = playback()
        broken.togglePause()
        broken.fail()
        assertNull(broken.glyph())
    }

    @Test
    fun thePlayGlyphIsATouchTargetSizedDiscAndNotAFewDpTriangle() {
        assertTrue(GlyphDisc.value >= 56f, "disc ${GlyphDisc.value}dp")
        assertTrue(StageGlyphSize.value >= 32f, "glyph ${StageGlyphSize.value}dp")
    }
}
