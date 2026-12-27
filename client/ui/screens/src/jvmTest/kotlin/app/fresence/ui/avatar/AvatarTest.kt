package app.fresence.ui.avatar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.media.LocalLogWarn
import app.fresence.ui.model.Presence
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val FADE_UNDERWAY_MS = 48L
private const val FADE_DONE_MS = 1000L

@OptIn(ExperimentalTestApi::class)
class AvatarTest {
    private fun redImage() = ImageBitmap(32, 32).also {
        Canvas(it).drawRect(0f, 0f, 32f, 32f, Paint().apply { color = Color.Red })
    }

    private fun ComposeUiTest.pixels(tag: String): List<Int> {
        val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
        return (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y].toArgb() } }
    }

    private fun assertSameUpToEdgeAntialiasing(expected: List<Int>, actual: List<Int>) {
        assertEquals(expected.size, actual.size)
        val apart = expected.indices.count { i ->
            (0 until 32 step 8).any { shift -> abs((expected[i] ushr shift and 0xFF) - (actual[i] ushr shift and 0xFF)) > 16 }
        }
        assertEquals(0, apart)
    }

    @Test
    fun undecodableBytesShowTheInitial() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Avatar("Nika", Presence.Online, image = rememberAvatarImage(byteArrayOf(1, 2, 3, 4).toByteString()))
            }
        }
        onNodeWithText("N").assertIsDisplayed()
    }

    @Test
    fun incognitoKeepsTheCrossedEyeEvenWithAnImage() = runComposeUiTest {
        val image = redImage()
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    Row {
                        Box(Modifier.size(64.dp).testTag("glyph")) { Avatar("Nika", Presence.Incognito(null, null), size = 64.dp) }
                        Box(Modifier.size(64.dp).testTag("image")) { Avatar("Nika", Presence.Incognito(null, null), size = 64.dp, image = image) }
                    }
                }
            }
        }
        onNodeWithText("N").assertDoesNotExist()
        assertSameUpToEdgeAntialiasing(pixels("glyph"), pixels("image"))
        assertNotEquals(List(64 * 64) { Color.Red.toArgb() }, pixels("image"))
    }

    @Test
    fun sealedKeepsTheLockEvenWithAnImage() = runComposeUiTest {
        val image = redImage()
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    Row {
                        Box(Modifier.size(64.dp).testTag("glyph")) { Avatar("Nika", Presence.Online, size = 64.dp, sealed = true) }
                        Box(Modifier.size(64.dp).testTag("image")) { Avatar("Nika", Presence.Online, size = 64.dp, sealed = true, image = image) }
                    }
                }
            }
        }
        onNodeWithText("N").assertDoesNotExist()
        assertSameUpToEdgeAntialiasing(pixels("glyph"), pixels("image"))
    }

    @Test
    fun onlineImageReplacesTheInitialAndIsClippedToTheCircle() = runComposeUiTest {
        val image = redImage()
        var dot = Color.Unspecified
        setContent {
            MaterialTheme {
                dot = MaterialTheme.colorScheme.primary
                Box(Modifier.size(64.dp).testTag("avatar")) { Avatar("Nika", Presence.Online, size = 64.dp, image = image) }
            }
        }
        onNodeWithText("N").assertDoesNotExist()
        val pixels = onNodeWithTag("avatar").captureToImage().toPixelMap()
        assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 2])
        assertNotEquals(Color.Red, pixels[0, 0])
        assertEquals(dot, pixels[(pixels.width * 0.835f).toInt(), (pixels.height * 0.835f).toInt()])
    }

    @Test
    fun doNotDisturbIsADarkMoonInsideTheOnlineDot() = runComposeUiTest {
        val image = redImage()
        var dot = Color.Unspecified
        var moon = Color.Unspecified
        setContent {
            MaterialTheme {
                dot = MaterialTheme.colorScheme.primary
                moon = MaterialTheme.colorScheme.onPrimary
                Box(Modifier.size(64.dp).testTag("avatar")) { Avatar("Nika", Presence.Online, size = 64.dp, dnd = true, image = image) }
            }
        }
        val pixels = onNodeWithTag("avatar").captureToImage().toPixelMap()
        assertEquals(Color.Red, pixels[pixels.width / 2, pixels.height / 2])
        assertEquals(dot, pixels[(pixels.width * 0.9f).toInt(), (pixels.height * 0.76f).toInt()])
        assertEquals(moon, pixels[(pixels.width * 0.78f).toInt(), (pixels.height * 0.88f).toInt()])
    }

    @Test
    fun goingOfflineFadesTheImageAndRemovesTheDot() = runComposeUiTest {
        val image = redImage()
        var presence by mutableStateOf<Presence>(Presence.Online)
        var background = Color.Unspecified
        setContent {
            MaterialTheme {
                background = MaterialTheme.colorScheme.surfaceContainer
                Box(Modifier.size(64.dp).testTag("avatar")) { Avatar("Nika", presence, size = 64.dp, image = image) }
            }
        }
        mainClock.autoAdvance = false
        runOnIdle { presence = Presence.Offline(null) }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(FADE_UNDERWAY_MS)
        val halfway = onNodeWithTag("avatar").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        mainClock.advanceTimeBy(FADE_DONE_MS)
        val pixels = onNodeWithTag("avatar").captureToImage().toPixelMap()
        val faded = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue(halfway.green > 0f && halfway.green < faded.green)
        assertNotEquals(background, faded)
        assertEquals(faded, pixels[(pixels.width * 0.835f).toInt(), (pixels.height * 0.835f).toInt()])
    }

    @Test
    fun equalBytesAfterARepublishReuseTheDecodedBitmap() = runComposeUiTest {
        val bytes = Surface.makeRasterN32Premul(16, 16).use { surface ->
            surface.canvas.clear(org.jetbrains.skia.Color.RED)
            surface.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.PNG)!!.use { data -> data.bytes } }
        }
        var republish by mutableStateOf(false)
        var decoded: ImageBitmap? = null
        setContent {
            key(republish) { decoded = rememberAvatarImage(bytes.toByteString()) }
        }
        waitForIdle()
        val first = assertNotNull(decoded)
        runOnIdle { republish = true }
        waitForIdle()
        assertSame(first, decoded)
    }

    @Test
    fun undecodableBytesAreTriedAndLoggedOncePerContent() = runComposeUiTest {
        val broken = "not an image ${System.nanoTime()}".encodeToByteArray()
        val failures = mutableListOf<String>()
        var republish by mutableIntStateOf(0)
        var shown: ImageBitmap? = null
        setContent {
            CompositionLocalProvider(LocalLogWarn provides { event, _, _ -> failures += event }) {
                key(republish) { shown = rememberAvatarImage(broken.toByteString()) }
            }
        }
        waitForIdle()
        repeat(2) {
            runOnIdle { republish++ }
            waitForIdle()
        }
        assertNull(shown)
        assertEquals(listOf("avatar_decode_failed"), failures)
    }
}
