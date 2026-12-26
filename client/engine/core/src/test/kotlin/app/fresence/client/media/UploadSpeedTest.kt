package app.fresence.client.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class UploadSpeedTest {
    private val speed = UploadSpeed()
    private val cold = speed.of()

    @Test
    fun aShortSmallSampleMayOnlyRaiseTheSpeed() {
        speed.answered(1024, 1.seconds)
        assertEquals(cold, speed.of())
        speed.answered(100_000, 1.seconds)
        assertEquals(100_000.0, speed.of())
    }

    @Test
    fun aLongOrLargeSampleReplacesTheSpeed() {
        speed.answered(20_000, 2.seconds)
        assertEquals(10_000.0, speed.of())
        speed.answered(512 * 1024, 1.seconds)
        assertEquals(512.0 * 1024, speed.of())
    }

    @Test
    fun aForgottenSpeedIsColdAgain() {
        speed.answered(1 shl 20, 1.seconds)
        speed.forget()
        assertEquals(cold, speed.of())
    }
}
