package app.fresence.card.tile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asSkiaPath
import app.fresence.media.EdgeTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class StageRimTest {
    private val track = EdgeTrack(Outline.Rectangle(Rect(0f, 0f, 100f, 100f)), inset = 0f)
    private val rim = StageRim(track)
    private val ring = track.length

    private fun playedLength(progress: Float, unrolled: Float): Float {
        val path = Path()
        rim.played(progress, unrolled, path)
        val measure = org.jetbrains.skia.PathMeasure(path.asSkiaPath())
        var length = 0f
        do length += measure.length while (measure.nextContour())
        return length
    }

    @Test
    fun aFinishedClipFillsTheWholeRing() {
        assertEquals(ring, playedLength(1f, unrolled = 1f), absoluteTolerance = 1f)
    }

    @Test
    fun progressPastHalfKeepsGrowing() {
        assertEquals(ring * 0.75f, playedLength(0.75f, unrolled = 1f), absoluteTolerance = 1f)
    }

    @Test
    fun whileTheRingUnrollsProgressStaysOnItsLeadingHalf() {
        assertEquals(ring * 0.25f, playedLength(1f, unrolled = 0.5f), absoluteTolerance = 1f)
    }
}
