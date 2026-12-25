package app.fresence.ui.room

import kotlin.test.Test
import kotlin.test.assertEquals

class HoldFooterTopTest {
    private fun top(slotTop: Float, press: Float? = null, height: Float = 100f, headerBottom: Float = 0f) =
        holdFooterTop(slotTop, press, height, areaBottom = 800f, gap = 16f, headerBottom)

    @Test
    fun aPressInTheHeaderOfATallCardKeepsTheFooterBelowTheHeader() {
        assertEquals(172f, top(slotTop = 900f, press = 110f, headerBottom = 172f))
    }

    @Test
    fun aHeaderWithNoRoomBelowItLeavesTheFooterByTheFinger() {
        assertEquals(634f, top(slotTop = 900f, press = 750f, headerBottom = 780f))
    }

    @Test
    fun aDockedFooterSitsInItsSlot() {
        assertEquals(300f, top(slotTop = 300f))
    }

    @Test
    fun aSlotBelowTheScreenKeepsTheFooterAtTheBottomEdge() {
        assertEquals(700f, top(slotTop = 900f))
    }

    @Test
    fun aSlotScrolledAboveTheScreenKeepsTheFooterAtTheTopEdge() {
        assertEquals(0f, top(slotTop = -40f))
    }

    @Test
    fun onATallCardTheFooterComesJustUnderTheFinger() {
        assertEquals(216f, top(slotTop = 900f, press = 200f))
    }

    @Test
    fun aTallCardPressedNearTheBottomGetsTheFooterAboveTheFinger() {
        assertEquals(634f, top(slotTop = 900f, press = 750f))
    }

    @Test
    fun aFooterTallerThanTheScreenStartsAtTheTop() {
        assertEquals(0f, top(slotTop = 300f, press = 400f, height = 900f))
    }
}
