package app.fresence.ui.room.clip

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class ClipTopRowTest {
    @Test
    fun theDotDoesNotPulseWhileNothingIsRecorded() = runComposeUiTest {
        setContent { MaterialTheme { ClipTopRow(false, { 3.seconds }, ClipLevels(), Modifier) } }
        onNodeWithTag(PULSING_DOT).assertDoesNotExist()
    }

    @Test
    fun theDotPulsesWhileRecordingAndStopsWhenTheRecordingEnds() = runComposeUiTest {
        val recording = mutableStateOf(true)
        setContent { MaterialTheme { ClipTopRow(recording.value, { 3.seconds }, ClipLevels(), Modifier) } }
        onNodeWithTag(PULSING_DOT).assertIsDisplayed()
        recording.value = false
        mainClock.advanceTimeBy(1000)
        onNodeWithTag(PULSING_DOT).assertDoesNotExist()
    }

    @Test
    fun theTimerStaysPutWhenTheMicDiesAndMicOffShows() = runComposeUiTest {
        val levels = ClipLevels()
        levels.sample(3.seconds, 0.2f)
        setContent { MaterialTheme { ClipTopRow(true, { 3.seconds }, levels, Modifier.width(360.dp)) } }
        val alive = onNodeWithTag(CLIP_TIMER_TAG).getBoundsInRoot()
        levels.sample(3.seconds, 0.2f, blocked = true)
        mainClock.advanceTimeBy(1000)
        assertEquals(alive, onNodeWithTag(CLIP_TIMER_TAG).getBoundsInRoot(), "the timer moved when mic_off showed")
    }

    @Test
    fun theDotFadesOutWithTheClockWhenTheRecordingStopsInsteadOfVanishing() = runComposeUiTest {
        mainClock.autoAdvance = false
        val recording = mutableStateOf(true)
        setContent { MaterialTheme { ClipTopRow(recording.value, { 3.seconds }, ClipLevels(), Modifier) } }
        mainClock.advanceTimeBy(500)
        recording.value = false
        repeat(3) {
            mainClock.advanceTimeByFrame()
            onNodeWithTag(PULSING_DOT).assertExists("the dot is gone ${it + 1} frames after the recording stopped")
        }
        mainClock.advanceTimeBy(1000)
        onNodeWithTag(PULSING_DOT).assertDoesNotExist()
    }
}
