package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.desktop.bgra
import app.fresence.desktop.exact
import app.fresence.desktop.settle
import org.jetbrains.skia.ColorType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ExactSurfaceTest {
    private val surfaceColor = 0x13
    private val alphas = 1..254

    private fun fadeOver(exact: Boolean): List<String> {
        val alpha = mutableFloatStateOf(0f)
        val colour = Color(surfaceColor / 255f, surfaceColor / 255f, surfaceColor / 255f)
        val scene = ImageComposeScene(8, 8, Density(1f)) {
            Box(Modifier.fillMaxSize().background(colour)) {
                Box(Modifier.fillMaxSize().background(colour.copy(alpha = alpha.floatValue)))
            }
        }
        if (exact) scene.exact()
        return scene.use { scene ->
            repeat(2) { scene.render(it * 1_000_000L).close() }
            alphas.mapNotNull { step ->
                alpha.floatValue = step / 255f
                val first = scene.render(step * 1_000_000_000L).use { it.bgra().first().toInt() and 0xFF }
                if (first != surfaceColor) "$step:$first" else null
            }
        }
    }

    @Test
    fun aColourFadedOverItselfStaysOneColourAtEveryAlpha() {
        val off = fadeOver(exact = true)
        val n32 = fadeOver(exact = false)
        File(System.getProperty("render.dir"), "exact-surface.txt")
            .writeText("off alphas of 254, exact F16: ${off.size} $off\noff alphas of 254, N32: ${n32.size} ${n32.take(20)}\n")
        assertEquals(emptyList(), off)
    }

    @Test
    fun exactFramesComeOutAsFourBytesPerPixel() {
        val scene = ImageComposeScene(8, 4, Density(1f)) { Box(Modifier.fillMaxSize().background(Color.Red)) }.exact()
        scene.use {
            it.settle(frames = 2, waitMs = 0).use { image ->
                assertEquals(ColorType.RGBA_F16, image.colorType)
                assertEquals(8 * 4 * 4, image.bgra().size)
            }
        }
    }
}
