package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.LinkDeviceScreen
import app.fresence.ui.onboarding.LinkDeviceState
import app.fresence.ui.onboarding.LinkRole
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class CameraPlatform(private val scans: String?) : BarePlatform() {
    override val qrScanner = object : QrScanner {
        override suspend fun scan(): String? = scans

        @Composable
        override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
    }
}

@OptIn(ExperimentalTestApi::class)
class LinkDeviceTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val felt = FeltHaptics()

    private fun ComposeUiTest.linkDevice(platform: Platform) {
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { closing(LinkDeviceState(agent, LinkRole.ExistingDevice)) }
            MaterialTheme {
                WithRunner {
                    CompositionLocalProvider(LocalHaptics provides felt.haptics) {
                        LinkDeviceScreen(state, platform, onBack = {}, onDone = {})
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun copyingTheNewDeviceCodeTurnsItsIconIntoACheckInsteadOfACopiedPill() = runOnMainClock {
        lateinit var runner: Runner
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { closing(LinkDeviceState(OnboardingAgent(clock), LinkRole.NewDevice)) }
            MaterialTheme {
                WithRunner {
                    runner = LocalRunner.current
                    LinkDeviceScreen(state, BarePlatform(), onBack = {}, onDone = {})
                }
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Copy").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Copied").fetchSemanticsNodes().isNotEmpty() }

        assertNull(runner.notices.shown)
    }

    @Test
    fun aScannedCodeAddsTheNewDevice() = runOnMainClock {
        val code = runBlocking { OnboardingAgent(clock).newDeviceCode().first() }
        val before = agent.model.value.me!!.devices.size
        linkDevice(CameraPlatform(code))
        onNodeWithText("Scan QR").performClick()
        waitForIdle()
        onNodeWithText("Device added").assertExists()
        assertEquals(before + 1, agent.model.value.me!!.devices.size)
        assertEquals(listOf(Haptic.JOINED), felt.played)
    }

    @Test
    fun aCancelledScannerKeepsCodeEntryAvailable() = runOnMainClock {
        val before = agent.model.value.me!!.devices.size
        linkDevice(CameraPlatform(null))
        onNodeWithText("Scan QR").performClick()
        waitForIdle()
        onNodeWithText("Device added").assertDoesNotExist()
        onNodeWithText("Paste").assertExists()
        assertEquals(before, agent.model.value.me!!.devices.size)
    }

    @Test
    fun aForeignCodeIsRejectedWithoutAddingADevice() = runOnMainClock {
        val before = agent.model.value.me!!.devices.size
        linkDevice(CameraPlatform("https://example.com/menu"))
        onNodeWithText("Scan QR").performClick()
        waitForIdle()
        onNodeWithText("This code does not work").assertExists()
        assertEquals(listOf(Haptic.JOIN_FAILED), felt.played)
        assertEquals(before, agent.model.value.me!!.devices.size)
    }

    @Test
    fun aDesktopCanEnterACodeWithoutACamera() = runOnMainClock {
        val code = runBlocking { OnboardingAgent(clock).newDeviceCode().first() }
        val before = agent.model.value.me!!.devices.size
        linkDevice(BarePlatform())
        onNodeWithText("Scan QR").assertDoesNotExist()
        onNode(hasSetTextAction()).performTextInput(code)
        onNodeWithText("Add device").performClick()
        waitForIdle()
        onNodeWithText("Device added").assertExists()
        assertEquals(before + 1, agent.model.value.me!!.devices.size)
    }
}
