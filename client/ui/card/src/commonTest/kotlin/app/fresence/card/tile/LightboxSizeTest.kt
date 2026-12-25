package app.fresence.card.tile

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.lightboxSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LightboxSizeTest {
    private val wide = DpSize(1707.dp, 960.dp)

    @Test
    fun aWideWindowGetsABoxOfEightyPercentOfTheWindowHeightAtTheFixedRatio() {
        val box = assertNotNullBox(lightboxSize(wide))
        assertNear(768f, box.height.value)
        assertNear(768f * 560f / 760f, box.width.value)
    }

    @Test
    fun theBoxGrowsWithTheWindow() {
        val small = assertNotNullBox(lightboxSize(DpSize(1280.dp, 800.dp)))
        val large = assertNotNullBox(lightboxSize(DpSize(2560.dp, 1440.dp)))
        assertTrue(large.height > small.height && large.width > small.width, "$small then $large")
    }

    @Test
    fun aPhoneAndANarrowOrLowWindowKeepTheFullWindowViewer() {
        assertNull(lightboxSize(DpSize(412.dp, 915.dp)))
        assertNull(lightboxSize(DpSize(915.dp, 412.dp)))
        assertNull(lightboxSize(DpSize(800.dp, 900.dp)))
    }

    private fun assertNotNullBox(box: DpSize?): DpSize = box ?: throw AssertionError("a wide window got no lightbox")

    private fun assertNear(expected: Float, actual: Float) = assertTrue(abs(expected - actual) < 0.5f, "expected $expected, got $actual")
}
