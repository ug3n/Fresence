package app.fresence.service

import android.app.Application
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BackgroundSharingTest {
    private val keep = MutableStateFlow(true)
    private val visible = MutableStateFlow(true)

    private fun TestScope.wanted(): List<Boolean> {
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { serviceWanted(keep, visible, stopDelay = 1.seconds).collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test
    fun withTheSettingOnTheServiceStaysWhenTheAppLeavesTheForeground() = runTest {
        val seen = wanted()
        visible.value = false
        advanceTimeBy(5.seconds)

        assertEquals(listOf(true), seen)
    }

    @Test
    fun withTheSettingOffTheServiceStopsOnceTheAppLeavesTheForeground() = runTest {
        keep.value = false
        val seen = wanted()
        assertEquals(listOf(true), seen)

        visible.value = false
        advanceTimeBy(5.seconds)

        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun withTheSettingOffAShortHiddenGapKeepsTheService() = runTest {
        keep.value = false
        val seen = wanted()

        visible.value = false
        advanceTimeBy(500.milliseconds)
        visible.value = true
        advanceTimeBy(5.seconds)

        assertEquals(listOf(true), seen)
    }

    @Test
    fun turningTheSettingOffWhileTheAppIsOpenKeepsTheServiceUntilItLeaves() = runTest {
        val seen = wanted()

        keep.value = false
        advanceTimeBy(5.seconds)
        assertEquals(listOf(true), seen)

        visible.value = false
        advanceTimeBy(5.seconds)
        assertEquals(listOf(true, false), seen)
    }

    @Test
    fun bootStartsTheServiceOnlyWithTheSettingOn() {
        assertTrue(shouldRunService(keepSharing = true, appVisible = false))
        assertFalse(shouldRunService(keepSharing = false, appVisible = false))
    }

    @Test
    fun theSettingIsOnByDefaultAndSurvivesARestart() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(BackgroundSharingSetting(context).enabled.value)

        BackgroundSharingSetting(context).set(false)

        assertFalse(BackgroundSharingSetting(context).enabled.value)
    }
}
