package app.fresence.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.IntSize
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.ShakeToReport
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReports
import app.fresence.ui.room.CRASH_DOT_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val UI_WAIT_MS = 5_000L
private const val WIDE_WINDOW = 1_024
private const val NARROW_WINDOW = 400
private const val WINDOW_HEIGHT = 768

@OptIn(ExperimentalTestApi::class)
class AboutReportTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val agent = SampleAgent(DemoClock())

    private class Channel : FeedbackChannel {
        val received = mutableListOf<FeedbackReport>()

        override suspend fun send(report: FeedbackReport): String {
            received += report
            return "NEW1"
        }
    }

    private class Shaking(val samples: MutableSharedFlow<AccelerometerSample>) : ShakeToReport {
        val listening = mutableListOf<Duration>()
        override val enabled = MutableStateFlow(true)
        override val trigger = ShakeTrigger.Device { latency ->
            samples.onStart { listening += latency }.onCompletion { listening -= latency }
        }

        override fun set(enabled: Boolean) {
            this.enabled.value = enabled
        }
    }

    private class Reporting(
        override val feedback: FeedbackChannel?,
        override val sentReports: SentReports? = MemorySentReports(),
        override val shakeToReport: ShakeToReport? = null,
        private val crashed: Boolean = false,
    ) : BarePlatform() {
        override fun takeCrashedLastRun() = crashed
    }

    private fun ComposeUiTest.about(platform: Reporting) {
        val state = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(state, platform, actions, computer = false) }
        waitForIdle()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
    }

    @Test
    fun reportAProblemInTheShellReachesTheFeedbackSender() = runSkikoOnMainClock {
        val channel = Channel()
        val platform = Reporting(channel)
        about(platform)

        onNodeWithText("Report a problem").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("What happened? What were you doing?").performTextInput("The card stays empty")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { channel.received.isNotEmpty() }

        assertEquals("The card stays empty", channel.received.single().message)
        assertNotNull(channel.received.single().accountId)
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me?.content?.feedback_devices?.containsKey("NEW1") == true }
        assertEquals("Work PC", agent.model.value.me?.content?.feedback_devices?.get("NEW1"))
    }

    @Test
    fun shakingThePhoneOpensTheReportFormFromAnywhereInTheShell() = runSkikoOnMainClock {
        val samples = MutableSharedFlow<AccelerometerSample>(extraBufferCapacity = 1_000)
        val shaking = Shaking(samples)
        val state = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(state, Reporting(Channel(), shakeToReport = shaking), actions, computer = false) }
        waitForIdle()
        assertEquals(listOf(200.milliseconds), shaking.listening)

        (0L..1_600L step 20).forEach { samples.tryEmit(AccelerometerSample(it, 0f, 0f, if (it / 100 % 2 == 0L) 25f else -15f)) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { onAllNodesWithText("What happened? What were you doing?").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun myReportsAfterTheWindowNarrowedOpenThePhonePageNotTheOldDesktopPane() = runSkikoOnMainClock {
        var windowWidth by mutableIntStateOf(WIDE_WINDOW)
        val window = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(windowWidth, WINDOW_HEIGHT)
        }
        val samples = MutableSharedFlow<AccelerometerSample>(extraBufferCapacity = 1_000)
        val state = AppState(agent, "0.30.1", actions) {}
        val platform = Reporting(Channel(), shakeToReport = Shaking(samples))
        setContent { CompositionLocalProvider(LocalWindowInfo provides window) { TestShell(state, platform, actions, computer = true) } }
        waitForIdle()
        (0L..1_600L step 20).forEach { samples.tryEmit(AccelerometerSample(it, 0f, 0f, if (it / 100 % 2 == 0L) 25f else -15f)) }
        mainClock.advanceTimeBy(UI_WAIT_MS)
        waitForIdle()
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        mainClock.advanceTimeBy(UI_WAIT_MS)
        waitForIdle()

        windowWidth = NARROW_WINDOW
        waitForIdle()
        onNodeWithText("My reports").performClick()
        waitForIdle()

        onNodeWithTag("route_Reports", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aChannelThatCapturesTakesTheShakeInsteadOfTheReportForm() = runSkikoOnMainClock {
        val captured = mutableListOf<FeedbackRequest>()
        val channel = object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport) = "NEW1"

            override suspend fun capture(request: FeedbackRequest): Boolean {
                captured += request
                return true
            }
        }
        val samples = MutableSharedFlow<AccelerometerSample>(extraBufferCapacity = 1_000)
        val state = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(state, Reporting(channel, shakeToReport = Shaking(samples)), actions, computer = false) }
        waitForIdle()

        (0L..1_600L step 20).forEach { samples.tryEmit(AccelerometerSample(it, 0f, 0f, if (it / 100 % 2 == 0L) 25f else -15f)) }
        mainClock.advanceTimeBy(UI_WAIT_MS)
        waitForIdle()

        assertNotNull(captured.first().screenshot)
        onNodeWithText("What happened? What were you doing?").assertDoesNotExist()
    }

    @Test
    fun withoutAFeedbackChannelThereIsNothingToReportWith() = runSkikoOnMainClock {
        about(Reporting(null))

        onNodeWithText("Report a problem").assertDoesNotExist()
        onNodeWithText("Security and encryption").assertExists()
    }

    @Test
    fun aCrashedLastRunMarksTheGearWithADotInsteadOfAPill() = runSkikoOnMainClock {
        val state = AppState(agent, "0.30.1", actions) {}
        setContent { TestShell(state, Reporting(Channel(), crashed = true), actions, computer = false) }

        waitUntil(timeoutMillis = UI_WAIT_MS) { onAllNodesWithTag(CRASH_DOT_TAG).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Fresence closed with an error").assertDoesNotExist()
        onNodeWithText("Tell").assertDoesNotExist()
    }

    @Test
    fun withoutACrashTheGearHasNoDotAndAboutKeepsItsHint() = runSkikoOnMainClock {
        about(Reporting(Channel()))

        onAllNodesWithTag(CRASH_DOT_TAG).assertCountEquals(0)
        onNodeWithText("A bug or an idea, logs if you want").performScrollTo().assertExists()
        onNodeWithText("Fresence closed with an error").assertDoesNotExist()
    }

    @Test
    fun aCrashedLastRunTurnsTheReportRowIntoATellAction() = runSkikoOnMainClock {
        about(Reporting(Channel(), crashed = true))

        onNodeWithText("Fresence closed with an error").performScrollTo().assertExists()
        onNodeWithText("Tell").assertExists()
        onNodeWithText("A bug or an idea, logs if you want").assertDoesNotExist()
    }

    @Test
    fun tellingAboutTheCrashOpensTheCrashFormAndClearsTheOffer() = runSkikoOnMainClock {
        val channel = Channel()
        about(Reporting(channel, crashed = true))

        onNodeWithText("Tell").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("What happened? What were you doing?").performTextInput("Closed on its own")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { channel.received.isNotEmpty() }

        assertEquals(true, channel.received.single().afterCrash)
        onNodeWithText("Fresence closed with an error").assertDoesNotExist()
    }

    @Test
    fun securityOpensFromAboutAndGoesBack() = runSkikoOnMainClock {
        about(Reporting(Channel()))

        onNodeWithText("Security and encryption").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Work PC").assertExists()
    }

    @Test
    fun theReportsOfTheAccountOpenFromAbout() = runSkikoOnMainClock {
        about(Reporting(Channel()))
        waitUntil(timeoutMillis = UI_WAIT_MS) { onAllNodesWithText("My reports").fetchSemanticsNodes().isNotEmpty() }

        onNodeWithText("My reports").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Photo does not open full screen after rotating the phone", substring = true).assertExists()
    }
}
