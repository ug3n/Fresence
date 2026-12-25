package app.fresence.card.sky

import androidx.compose.ui.graphics.ImageBitmap
import fresence.content.v1.WeatherCondition
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration

private const val ROUNDING = 1.01f

class SpriteBakeTest {
    private val key = SpriteKey(assertNotNull(bankDeck(WeatherCondition.WEATHER_CONDITION_RAIN)).near, cellsTall = 0.5f, tear = 0.4f)

    @Test
    fun aBakeLetsAFrameInAfterEveryRow() = runBlocking {
        var pauses = 0
        val image = bakeSpriteInTurns(key, Duration.ZERO) { pauses++ }
        assertTrue(pauses >= image.height, "$pauses pauses for ${image.height} rows")
    }

    @Test
    fun aBakeInTurnsDrawsTheSameSprite() = runBlocking {
        val whole = bakeSprite(key).pixels()
        val inTurns = bakeSpriteInTurns(key, Duration.ZERO) {}.pixels()
        val far = whole.indices.count { alphaAndLight(whole[it]).zip(alphaAndLight(inTurns[it])).any { (a, b) -> abs(a - b) > ROUNDING } }
        assertEquals(0, far, "pixels that differ")
    }

    private fun alphaAndLight(pixel: Int): List<Float> {
        val alpha = pixel ushr 24
        return listOf(alpha.toFloat(), (pixel and 0xFF) * alpha / 255f)
    }

    private fun ImageBitmap.pixels() = IntArray(width * height).also { readPixels(it) }
}
