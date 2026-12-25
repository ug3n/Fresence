package app.fresence.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.UpdateDownload
import app.fresence.model.Updater
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.feedback.FeedbackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AboutUpdateCancelTest : MainClockTest() {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class InstallerOpens : Updater {
        override val download = MutableStateFlow<UpdateDownload?>(null)

        override suspend fun update(): String = "1.1.0"
    }

    private class Updating(base: Agent) : Agent by base {
        override val updater: Updater = InstallerOpens()
    }

    @Test
    fun aboutNoLongerSaysUpdatingAfterTheInstallerIsCancelled() = runSkikoOnMainClock {
        val owner = Owner()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val agent = Updating(SampleAgent(DemoClock()))
        val settings = closing(SettingsState(agent, "1.0.0"))
        val feedback = closing(FeedbackState(agent, null, "1.0.0"))
        about(owner, settings, feedback)

        settings.update()
        waitForIdle()
        onNodeWithText("Updating to version 1.1.0").assertExists()

        runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        waitForIdle()
        runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        waitForIdle()

        assertEquals(null, settings.ui.updatingTo)
        onNodeWithText("Updating to version 1.1.0").assertDoesNotExist()
    }

    private class NothingNewer : Updater {
        override val download = MutableStateFlow<UpdateDownload?>(null)

        override suspend fun update(): String = "1.0.0"
    }

    @Test
    fun aboutDoesNotSayUpdatingToTheRunningVersionWhenNothingIsNewer() = runSkikoOnMainClock {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val base = SampleAgent(DemoClock())
        val agent = object : Agent by base {
            override val updater: Updater = NothingNewer()
        }
        val settings = closing(SettingsState(agent, "1.0.0"))
        val feedback = closing(FeedbackState(agent, null, "1.0.0"))
        about(Owner(), settings, feedback)

        settings.update()
        waitForIdle()

        assertEquals(null, settings.ui.updatingTo)
        onNodeWithText("Updating to version 1.0.0").assertDoesNotExist()
    }

    private fun ComposeUiTest.about(owner: Owner, settings: SettingsState, feedback: FeedbackState) {
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                AboutPage(settings, feedback, BarePlatform(), onSecurity = {}, onEnergy = {}, onLicenses = {}, onReports = {}, onBack = {})
            }
        }
        waitForIdle()
    }
}
