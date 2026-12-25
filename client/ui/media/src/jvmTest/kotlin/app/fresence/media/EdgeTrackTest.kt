package app.fresence.media

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EdgeTrackTest {
    private val track = EdgeTrack(Outline.Rectangle(Rect(0f, 0f, 100f, 100f)), inset = 0f)

    private fun assertNear(expected: Float, actual: Float) = assertEquals(expected, actual, absoluteTolerance = 0.01f)

    @Test
    fun theTrackStartsAtTheTopCenterAndRunsClockwise() {
        assertNear(0f, track.fractionNear(Offset(50f, 0f)))
        assertNear(0.25f, track.fractionNear(Offset(100f, 50f)))
        assertNear(0.5f, track.fractionNear(Offset(50f, 100f)))
        assertNear(0.75f, track.fractionNear(Offset(0f, 50f)))
    }

    @Test
    fun aFingerOffTheEdgeSnapsToTheNearestPoint() {
        assertNear(0.25f, track.fractionNear(Offset(130f, 50f)))
        assertNear(0.25f, track.fractionNear(Offset(80f, 50f)))
    }

    @Test
    fun thePointAtAFractionLiesUnderIt() {
        for (fraction in listOf(0.1f, 0.4f, 0.65f, 0.9f)) {
            assertNear(fraction, track.fractionNear(track.pointAt(fraction)))
        }
    }

    @Test
    fun theHandleSpanIsCenteredOnThePlayheadAcrossTheStart() {
        val grip = Path()
        track.around(0f, span = 40f, grip)
        assertEquals(Rect(30f, 0f, 70f, 0f), grip.getBounds())
        track.around(0.25f, span = 40f, grip)
        assertEquals(Rect(100f, 30f, 100f, 70f), grip.getBounds())
    }

    @Test
    fun aTileNoWiderThanItsInsetHasNoTrack() {
        assertNull(EdgeTrack.inside(Outline.Rectangle(Rect(0f, 0f, 0f, 0f)), Size.Zero, inset = 4f))
        assertNull(EdgeTrack.inside(Outline.Rectangle(Rect(0f, 0f, 8f, 100f)), Size(8f, 100f), inset = 4f))
        assertNotNull(EdgeTrack.inside(Outline.Rectangle(Rect(0f, 0f, 100f, 100f)), Size(100f, 100f), inset = 4f))
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    private val clover = Outline.Generic(
        Path().apply {
            val cubics = MaterialShapes.Clover4Leaf.cubics
            moveTo(cubics.first().anchor0X, cubics.first().anchor0Y)
            cubics.forEach { cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y) }
            close()
            val bounds = getBounds()
            transform(Matrix().apply { scale(200f / bounds.width, 200f / bounds.height) })
            translate(Offset(-getBounds().left, -getBounds().top))
        },
    )

    @Test
    fun anIndentedTrackKeepsTheSameDistanceFromTheOutlineAllTheWay() {
        val outer = EdgeTrack(clover, inset = 0f)
        val inner = EdgeTrack(clover, inset = 10f)
        val distances = (0 until 200).map { i ->
            val point = inner.pointAt(i / 200f)
            (0 until 2000).minOf { (outer.pointAt(it / 2000f) - point).getDistance() }
        }
        assertTrue(distances.all { it in 9f..10.5f }, "distances ${distances.min()}..${distances.max()}")
    }

    @Test
    fun anIndentedTrackRoundsASharpNotchAtTheSameDistance() {
        val notched = Outline.Generic(
            Path().apply {
                moveTo(0f, 0f)
                lineTo(200f, 0f)
                lineTo(200f, 200f)
                lineTo(110f, 200f)
                lineTo(100f, 150f)
                lineTo(90f, 200f)
                lineTo(0f, 200f)
                close()
            },
        )
        val outer = EdgeTrack(notched, inset = 0f)
        val inner = EdgeTrack(notched, inset = 10f)
        val tip = Offset(100f, 150f)
        val aroundTip = (0 until 2000).map { inner.pointAt(it / 2000f) }.filter { (it - tip).getDistance() < 30f }
        assertTrue(aroundTip.size > 20)
        val distances = aroundTip.map { point -> (0 until 4000).minOf { (outer.pointAt(it / 4000f) - point).getDistance() } }
        assertTrue(distances.all { it in 9f..10.5f }, "distances ${distances.min()}..${distances.max()}")
    }

    @Test
    fun aPieceAcrossTheSeamIsOneStrokeOfItsWholeSpan() {
        val inner = EdgeTrack(clover, inset = 10f)
        val piece = Path()
        for (center in listOf(0f, 0.2f, 0.5f, 0.8f, 0.99f)) {
            inner.around(center, inner.length * 0.9f, piece)
            assertEquals(inner.length * 0.9f, PathMeasure().apply { setPath(piece, false) }.length, absoluteTolerance = 2f, "around $center")
        }
    }

    @Test
    fun aPieceStartingAtTheSeamOfTheOutlineStaysOnTheTrack() {
        val inner = EdgeTrack(clover, inset = 10f)
        val ring = (0 until 4000).map { inner.pointAt(it / 4000f) }
        val piece = Path()
        val fractions = listOf(1e-6f, 1e-4f, 0.001f, 0.01f, 0.1f, 0.3f, 0.5f, 0.75f, 0.99f, 1f)
        fun assertOnTrack(label: String) {
            val measure = PathMeasure().apply { setPath(piece, false) }
            val points = (0..40).map { measure.getPosition(measure.length * it / 40) }
            val worst = points.maxOf { point -> ring.minOf { (it - point).getDistance() } }
            assertTrue(worst < 3f, "$label strays ${worst}px from the track")
        }
        fractions.forEach {
            inner.travelled(it, piece)
            assertOnTrack("travelled $it")
            inner.around(it / 2, inner.length * it, piece)
            assertOnTrack("around $it")
        }
    }

    @Test
    fun aTapInTheCornerOfACircleMissesTheTile() {
        val circle = EdgeTrack(Outline.Rounded(RoundRect(Rect(0f, 0f, 200f, 200f), CornerRadius(100f))), inset = 0f)
        assertTrue(circle.encloses(Offset(100f, 100f)))
        assertTrue(circle.encloses(Offset(100f, 5f)))
        assertTrue(circle.encloses(Offset(40f, 40f)))
        assertFalse(circle.encloses(Offset(20f, 20f)))
        assertFalse(circle.encloses(Offset(195f, 195f)))
    }

    @Test
    fun theBottomOfTheTrackSitsOnTheVerticalAxis() {
        val inner = EdgeTrack(clover, inset = 10f)
        assertEquals(100f, inner.pointAt(inner.bottom).x, absoluteTolerance = 3f)
        assertTrue(inner.pointAt(inner.bottom).y > 100f)
    }

    @Test
    fun aLeveledPointFillsTheNotchWithoutCuttingIntoALobe() {
        val inner = EdgeTrack(clover, inset = 10f)
        val middle = Offset(100f, 100f)
        val reach = 35f
        val notch = inner.bottom
        assertTrue((inner.levelAt(notch, reach) - middle).getDistance() > (inner.pointAt(notch) - middle).getDistance() + 1f)
        val lobe = inner.bottom + 0.12f
        assertEquals(inner.pointAt(lobe).x, inner.levelAt(lobe, reach).x, absoluteTolerance = 0.5f)
        assertEquals(inner.pointAt(lobe).y, inner.levelAt(lobe, reach).y, absoluteTolerance = 0.5f)
    }

    @Test
    fun theLeveledRowAcrossTheNotchIsHorizontal() {
        val inner = EdgeTrack(clover, inset = 10f)
        val reach = 35f
        val ys = listOf(-30f, -15f, 0f, 15f, 30f).map { inner.levelAt(inner.bottom + it / inner.length, reach).y }
        ys.forEach { assertEquals(ys.first(), it, absoluteTolerance = 0.5f) }
    }

    @Test
    fun aRowWiderThanTheNotchStaysHorizontalAcrossTheLobes() {
        val inner = EdgeTrack(clover, inset = 10f)
        val reach = 80f
        val ys = listOf(-70f, -50f, -25f, 0f, 25f, 50f, 70f).map { inner.levelAt(inner.bottom + it / inner.length, reach).y }
        ys.forEach { assertEquals(ys.first(), it, absoluteTolerance = 0.5f) }
    }
}
