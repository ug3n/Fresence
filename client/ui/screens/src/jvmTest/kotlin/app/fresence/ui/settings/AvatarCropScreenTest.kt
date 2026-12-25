package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.model.CropRect
import app.fresence.ui.app.WithRunner
import app.fresence.uikit.runComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AvatarCropScreenTest {
    @Test
    fun rotatingTurnsTheSourceSquareAndSavesTheTurn() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = {}) }
            }
        }
        onNodeWithContentDescription("Rotate").performClick()
        onNodeWithText("Save").performClick()
        waitForIdle()
        assertEquals(listOf(CropRect(0, 500, 3000, quarterTurns = 1)), saved)
    }

    @Test
    fun fourTurnsReturnToTheUnturnedPhoto() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = {}) }
            }
        }
        repeat(4) { onNodeWithContentDescription("Rotate").performClick() }
        onNodeWithText("Save").performClick()
        waitForIdle()
        assertEquals(listOf(CropRect(500, 0, 3000)), saved)
    }

    @Test
    fun backCancelsWithoutSaving() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        var cancelled = 0
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = { cancelled++ }) }
            }
        }
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(1, cancelled)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun savePassesTheInitialCenteredSourceSquare() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        var cancelled = 0
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = { cancelled++ }) }
            }
        }
        onNodeWithText("Save").performClick()
        waitForIdle()
        assertEquals(listOf(CropRect(500, 0, 3000)), saved)
        assertEquals(0, cancelled)
    }

    @Test
    fun wheelZoomsAroundThePointerBeforeSaving() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = {}) }
            }
        }
        onNodeWithContentDescription("Drag to move. Pinch or scroll to zoom.").performMouseInput {
            moveTo(center)
            scroll(-10f, ScrollWheel.Vertical)
        }
        onNodeWithText("Save").performClick()
        waitForIdle()
        val rect = saved.single()
        assertTrue(rect.size < 3000)
        assertTrue(abs(rect.left + rect.size / 2f - 2000f) <= 1f)
        assertTrue(abs(rect.top + rect.size / 2f - 1500f) <= 1f)
    }

    @Test
    fun draggingThePhotoRightSelectsAnAreaToTheLeft() = runComposeUiTest {
        val saved = mutableListOf<CropRect>()
        val preview = ImageBitmap(1024, 768)
        setContent {
            MaterialTheme {
                WithRunner { AvatarCropScreen(preview, 4000f / 1024f, onSave = { saved += it }, onCancel = {}) }
            }
        }
        onNodeWithContentDescription("Drag to move. Pinch or scroll to zoom.").performTouchInput {
            swipe(center, center + Offset(120f, 0f))
        }
        onNodeWithText("Save").performClick()
        waitForIdle()
        val rect = saved.single()
        assertTrue(rect.left < 500)
        assertEquals(0, rect.top)
        assertEquals(3000, rect.size)
    }
}
