package app.fresence.ui.editor

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class EditorPaneBlockTest {
    @Test
    fun aWindowWiderThanThePanesAndTheCardCentresThePaneBlockInsteadOfLeavingGapsBesideTheCard() {
        val inset = paneBlockInset(window = 2000.dp, settings = 360.dp, editor = 480.dp, gallery = 360.dp)

        assertEquals(400.dp, inset)
    }

    @Test
    fun aWindowThatJustFitsThePanesAndTheCardHasNoInset() {
        assertEquals(0.dp, paneBlockInset(window = 1200.dp, settings = 360.dp, editor = 480.dp, gallery = 360.dp))
    }

    @Test
    fun aNarrowWindowNeverGetsANegativeInset() {
        assertEquals(0.dp, paneBlockInset(window = 900.dp, settings = 360.dp, editor = 480.dp, gallery = 360.dp))
    }
}
