package app.fresence.lab

import org.junit.Assert.assertEquals
import org.junit.Test

class PixelSoundTest {
    @Test
    fun everyPresetSurvivesSaving() {
        PixelEvent.entries.flatMap { it.presets }.forEach { assertEquals(it, PixelSound.parse(it.code)) }
    }
}
