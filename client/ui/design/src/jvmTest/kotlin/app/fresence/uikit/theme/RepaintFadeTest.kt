package app.fresence.uikit.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_NANOS = 16_000_000L
private const val FRAMES = 60

@OptIn(ExperimentalCoroutinesApi::class)
class RepaintFadeTest {
    @Test
    fun aNewColourComesThroughTheOldOneInsteadOfJumping() {
        val fade = RepaintFade()
        var colour by mutableStateOf(Color.Blue)
        val scene = ImageComposeScene(8, 8, coroutineContext = UnconfinedTestDispatcher()) {
            fade.Frame { Box(Modifier.fillMaxSize().background(colour)) }
        }
        var time = 0L
        fun red(): Float = scene.render(time).toComposeImageBitmap().toPixelMap()[4, 4].red.also { time += FRAME_NANOS }
        try {
            assertEquals(0f, red())
            runBlocking { fade.cover() }
            colour = Color.Red
            val seen = List(FRAMES) { red() }
            assertTrue(seen.first() < 0.2f, "the new colour jumped in: $seen")
            assertTrue(seen.any { it > 0.2f && it < 0.8f }, "no frame between the two colours: $seen")
            assertEquals(1f, seen.last())
            assertTrue(seen.zipWithNext().all { (a, b) -> b >= a }, "the colour went back: $seen")
        } finally {
            scene.close()
        }
    }
}
