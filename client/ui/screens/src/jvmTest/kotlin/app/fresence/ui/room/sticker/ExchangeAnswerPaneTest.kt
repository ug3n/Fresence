package app.fresence.ui.room.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.sticker.ExchangeFace
import app.fresence.card.sticker.ExchangeFriendPane
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.sampleStickerId
import fresence.content.v1.Sticker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Shot = ImageBitmap(1, 1)

private fun exchange(face: ExchangeFace) = StickerUi(Sticker(id = sampleStickerId(400)), by = "Maya", exchange = face)

class ExchangeAnswerPaneTest {
    private val closed = exchange(ExchangeFace(asked = true))

    private fun assertAt(expected: Offset, actual: Offset) = assertTrue((expected - actual).getDistance() < 0.01f, "expected $expected, was $actual")

    @Test
    fun thePaneOfAnUprightStickerIsItsOwnShareOfTheSquare() {
        val pane = friendPane(Pose(Offset(500f, 900f), 200f, 0f))
        assertAt(Offset(400f, 800f) + ExchangeFriendPane.center * 200f, pane.centre)
        assertEquals(ExchangeFriendPane.width * 200f, pane.size, 0.01f)
    }

    @Test
    fun thePaneTurnsAroundTheCentreOfATiltedSticker() {
        val upright = friendPane(Pose(Offset(500f, 900f), 200f, 0f)).centre - Offset(500f, 900f)
        val pane = friendPane(Pose(Offset(500f, 900f), 200f, 90f))
        assertAt(Offset(500f - upright.y, 900f + upright.x), pane.centre)
        assertEquals(90f, pane.rotation)
    }

    @Test
    fun theViewfinderStaysCoveredUntilTheCameraIsReady() {
        assertEquals(PaneLook.COVERED, paneLook(AnswerStage.Opening, covered = false, closed))
        assertEquals(PaneLook.COVERED, paneLook(AnswerStage.Framing, covered = true, closed))
        assertEquals(PaneLook.OPEN, paneLook(AnswerStage.Framing, covered = false, closed))
    }

    @Test
    fun theFrozenPhotoIsNotCoveredByACameraThatStopped() {
        assertEquals(PaneLook.OPEN, paneLook(AnswerStage.Held(Shot), covered = true, closed))
        assertEquals(PaneLook.OPEN, paneLook(AnswerStage.Sent(Shot), covered = true, closed))
    }

    @Test
    fun aDroppedAnswerLandsAsTheClosedPaneItCameFrom() {
        assertEquals(PaneLook.COVERED, paneLook(AnswerStage.Closed, covered = false, closed))
    }

    @Test
    fun anAnswerWithNoClosedPaneToReturnToFadesOut() {
        assertEquals(PaneLook.LEAVING, paneLook(AnswerStage.Closed, covered = false, shown = null))
        val elsewhere = exchange(ExchangeFace(friend = Shot, asked = true, answered = true))
        assertEquals(PaneLook.LEAVING, paneLook(AnswerStage.Closed, covered = false, elsewhere))
    }
}
