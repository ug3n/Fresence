package app.fresence.lab

import org.junit.Assert.assertEquals
import org.junit.Test

class HapticLabSoundTest {
    @Test
    fun everyPresetSurvivesSaving() {
        LabMotor.entries
            .flatMap { motor -> LabEvent.entries.flatMap { it.presets(motor) } }
            .forEach { assertEquals(it, LabSound.parse(it.code)) }
    }
}
