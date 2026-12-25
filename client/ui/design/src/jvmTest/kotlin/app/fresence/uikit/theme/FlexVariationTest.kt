@file:OptIn(ExperimentalTestApi::class, InternalResourceApi::class, ExperimentalResourceApi::class)

package app.fresence.uikit.theme

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.fresence.uikit.captureToImage
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.google_sans_flex
import app.fresence.uikit.runSkikoComposeUiTest
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceCaches
import org.jetbrains.compose.resources.ResourceReader
import org.jetbrains.compose.resources.clearBlocking
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private data class FlexSetting(val width: Float, val weight: Int, val round: Float = 0f) {
    val settings = FontVariation.Settings(FontVariation.width(width), FontVariation.weight(weight), FontVariation.Setting("ROND", round))
}

private val TileSettings = listOf(
    FlexSetting(100f, 600, 100f),
    FlexSetting(80f, 600, 100f),
    FlexSetting(62f, 600, 100f),
    FlexSetting(80f, 800),
    FlexSetting(90f, 700),
)

class FlexVariationTest {
    @Test
    fun everyAxisSettingDoesNotKeepItsOwnCopyOfTheFontFile() = runSkikoComposeUiTest {
        val reads = CopyOnWriteArrayList<String>()
        ResourceCaches.clearBlocking()
        setContent {
            val base = LocalResourceReader.current
            val counting = object : ResourceReader by base {
                override suspend fun read(path: String): ByteArray = base.read(path).also { reads += path }
            }
            CompositionLocalProvider(LocalResourceReader provides counting) {
                TileSettings.forEach { Digits(flexFamily(it.width, it.weight, it.round), it.weight) }
            }
        }
        waitForIdle()
        assertTrue(reads.count { "google_sans_flex" in it } <= 1, "font file reads: $reads")
    }

    @Test
    fun aSharedTypefaceDrawsTheSamePixelsAsItsOwnFontFile() {
        val shared = TileSettings.map { axes -> pixels(axes.weight) { flexFamily(axes.width, axes.weight, axes.round) } }
        val own = TileSettings.map { axes ->
            pixels(axes.weight) { FontFamily(Font(Res.font.google_sans_flex, FontWeight(axes.weight), variationSettings = axes.settings)) }
        }
        TileSettings.indices.forEach { assertContentEquals(own[it], shared[it], TileSettings[it].toString()) }
        assertNotEquals(shared[0].toList(), shared[2].toList())
    }

    private fun pixels(weight: Int, family: @Composable () -> FontFamily): IntArray {
        var drawn = IntArray(0)
        runSkikoComposeUiTest {
            setContent { Digits(family(), weight) }
            waitForIdle()
            drawn = onRoot().captureToImage().toPixelMap().buffer
        }
        return drawn
    }
}

@Composable
private fun Digits(family: FontFamily, weight: Int) =
    BasicText("0123456789 Ag", style = TextStyle(fontFamily = family, fontWeight = FontWeight(weight), fontSize = 40.sp))
