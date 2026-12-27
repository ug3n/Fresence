package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.fresence.demo.demoInviteLink
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.NewShowContent
import app.fresence.ui.onboarding.NewShowUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val SCAN_FAILED = "Scan failed"
private const val SETTLE_MS = 600L
private val INVITE = demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Trip", "Maya")

private class Scanning(private val outcome: () -> String?) : BarePlatform() {
    override val qrScanner = object : QrScanner {
        override suspend fun scan(): String? = outcome()

        @Composable
        override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) = Unit
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private class CopiedText(private val text: String) : Clipboard {
    var reads = 0
        private set

    override val nativeClipboard: NativeClipboard get() = error("only the shared entry is read")

    override suspend fun getClipEntry(): ClipEntry = ClipEntry(StringSelection(text)).also { reads++ }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) = Unit
}

@OptIn(ExperimentalTestApi::class)
class ScanAnswerTest : MainClockTest() {
    private var broken = true
    private val links = mutableListOf<String>()
    private val platform = Scanning { if (broken) error("camera busy") else INVITE }
    private lateinit var runner: Runner

    private fun ComposeUiTest.dock(platform: Platform) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density)) {
                MaterialTheme {
                    WithRunner {
                        runner = LocalRunner.current
                        LinkEntry(platform, onLink = { links += it })
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aFailedScanSaysScanFailedUnderTheField() = runOnMainClock {
        dock(platform)
        onNodeWithContentDescription("Scan QR").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onNodeWithText(SCAN_FAILED).assertExists()
        assertNull(runner.notices.shown)
    }

    @Test
    fun aWorkingScanDeliversTheLink() = runOnMainClock {
        broken = false
        dock(platform)
        onNodeWithContentDescription("Scan QR").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onAllNodesWithText(SCAN_FAILED).assertCountEquals(0)
        assertEquals(listOf(INVITE), links)
    }

    @Test
    fun theServerPickerIsOfferedOnTheCodeScreen() = runOnMainClock {
        var picked = 0
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme { WithRunner { NewShowContent(NewShowUi.Making, computer = true, {}, {}, {}, onServer = { picked++ }) } }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Server").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(1, picked)
    }

    @Test
    fun aCopiedLinkTurnsTheMainButtonIntoOpenInviteAndKeepsInvitingAtHand() = runOnMainClock {
        val copied = MutableStateFlow(false)
        val platform = object : BarePlatform() {
            override val copiedLink = copied
        }
        var invites = 0
        val clipboard = CopiedText(" https://fresence.example/join#x ")
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme { WithRunner { ZeroActions(platform, { invites++ }, enabled = true, onLink = { links += it }, onJoin = {}) } }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("I have an invite").assertExists()
        onAllNodesWithText("Open invite").assertCountEquals(0)

        copied.value = true
        mainClock.advanceTimeBy(SETTLE_MS)
        onAllNodesWithText("I have an invite").assertCountEquals(0)
        assertEquals(0, clipboard.reads, "the clipboard was read before a tap")
        onNodeWithText("Invite a friend").performClick()
        onNodeWithText("Open invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        assertEquals(1, invites)
        assertEquals(1, clipboard.reads)
        assertEquals(listOf("https://fresence.example/join#x"), links)
    }

    @Test
    fun aCopiedInviteOpensWhileThereIsNothingToInviteToYet() = runOnMainClock {
        val platform = object : BarePlatform() {
            override val copiedLink = MutableStateFlow(true)
        }
        val clipboard = CopiedText("https://fresence.example/join#x")
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme { WithRunner { ZeroActions(platform, {}, enabled = false, onLink = { links += it }, onJoin = {}) } }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Invite a friend").assertIsNotEnabled()
        onNodeWithText("Open invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        assertEquals(listOf("https://fresence.example/join#x"), links)
    }
}
