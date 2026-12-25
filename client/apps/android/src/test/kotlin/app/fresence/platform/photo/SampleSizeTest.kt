package app.fresence.platform.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class SampleSizeTest {
    @Test
    fun sampleKeepsTheDecodedSideAtLeastTheLimit() {
        val cases = mapOf(800 to 1, 1280 to 1, 2559 to 1, 2560 to 2, 4032 to 2, 5120 to 4, 12800 to 8)
        cases.forEach { (side, sample) -> assertEquals(sample, sampleSize(side, 1280), "side $side") }
    }
}
