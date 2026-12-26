package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.LinkDeviceScreen
import app.fresence.ui.onboarding.LinkDeviceState
import app.fresence.ui.onboarding.LinkRole
import app.fresence.ui.onboarding.NewShowContent
import app.fresence.ui.onboarding.NewShowUi
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SCAN_FAILED = "Scan failed"
private const val HOLD_MS = 6000L
private const val SETTLE_MS = 600L
private const val LARGE_FONT = 1.3f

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
    private val platform = Scanning { if (broken) error("camera busy") else "https://fresence.example/join#x" }
    private lateinit var runner: Runner

    private fun ComposeUiTest.dock(platform: Platform, fontScale: Float = 1f) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    WithRunner {
                        runner = LocalRunner.current
                        InviteLinkEntry(platform, onLink = { links += it })
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aFailedScanTurnsTheDockScanButtonIntoScanFailedForSixSeconds() = runOnMainClock {
        dock(platform)
        onNodeWithText("Scan").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onNode(hasText(SCAN_FAILED) and hasClickAction()).assertExists()
        onAllNodesWithText("Scan").assertCountEquals(0)
        assertNull(runner.notices.shown)

        mainClock.advanceTimeBy(HOLD_MS)
        onAllNodesWithText(SCAN_FAILED).assertCountEquals(0)
        onNodeWithText("Scan").assertExists()
    }

    @Test
    fun tappingScanFailedScansAgainAndAWorkingScanDeliversTheLink() = runOnMainClock {
        dock(platform)
        onNodeWithText("Scan").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        broken = false

        onNodeWithText(SCAN_FAILED).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onAllNodesWithText(SCAN_FAILED).assertCountEquals(0)
        assertEquals(listOf("https://fresence.example/join#x"), links)
    }

    @Test
    fun aCancelledScanLeavesTheScanButtonAlone() = runOnMainClock {
        dock(Scanning { null })
        onNodeWithText("Scan").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onAllNodesWithText(SCAN_FAILED).assertCountEquals(0)
        onNodeWithText("Scan").assertExists()
        assertEquals(emptyList(), links)
    }

    @Test
    fun scanFailedFitsTheDockAtTheLargestFontScale() = runOnMainClock {
        dock(platform, LARGE_FONT)
        onNodeWithText("Scan").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        assertInsideWindow(hasText(SCAN_FAILED))
        assertTextsLaidOut(hasText(SCAN_FAILED))
    }

    @Test
    fun linkToPhoneDoesNotBreakIntoTwoLinesBesidePasteInviteWhenBothDoNotFit() = runOnMainClock {
        setContent {
            MaterialTheme {
                WithRunner {
                    Box(Modifier.width(240.dp)) { ZeroActions(BarePlatform(), {}, enabled = true, onLink = {}, onShowCode = {}) }
                }
            }
        }
        val paste = onNodeWithText("Paste invite", useUnmergedTree = true).fetchSemanticsNode().size.height
        val code = onNodeWithText("I already use Fresence", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertEquals(paste, code, "the label of I already use Fresence is taller than one line")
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
    fun theButtonsUnderInviteDoNotTouchItOrEachOtherWhenOneIsHovered() = runOnMainClock {
        setContent {
            MaterialTheme {
                WithRunner {
                    Box(Modifier.width(160.dp)) { ZeroActions(BarePlatform(), {}, enabled = true, onLink = {}, onShowCode = {}) }
                }
            }
        }
        val buttons = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals(3, buttons.size)
        val gaps = buttons.zipWithNext { above, below -> below.top - above.bottom }
        assertTrue(gaps.all { it >= with(density) { 8.dp.toPx() } }, "gaps between the buttons: $gaps")
    }

    @Test
    fun pastingAnInviteFromAnEmptyClipboardSaysSoInsteadOfDoingNothing() = runOnMainClock {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalClipboard provides CopiedText("  ")) {
                MaterialTheme {
                    WithRunner {
                        runner = LocalRunner.current
                        InviteLinkEntry(platform, onLink = { links += it })
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Paste invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        assertEquals("No invite in the clipboard", runner.notices.shown?.notice?.message)
        assertEquals(emptyList(), links)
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
                MaterialTheme { WithRunner { ZeroActions(platform, { invites++ }, enabled = true, onLink = { links += it }, onShowCode = null) } }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Paste invite").assertExists()
        onAllNodesWithText("Open invite").assertCountEquals(0)

        copied.value = true
        mainClock.advanceTimeBy(SETTLE_MS)
        onAllNodesWithText("Paste invite").assertCountEquals(0)
        assertEquals(0, clipboard.reads, "the clipboard was read before a tap")
        onNodeWithText("Invite a friend").performClick()
        onNodeWithText("Open invite").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        assertEquals(1, invites)
        assertEquals(1, clipboard.reads)
        assertEquals(listOf("https://fresence.example/join#x"), links)
    }

    @Test
    fun aFailedScanOnTheLinkDeviceScreenTurnsScanQrIntoScanFailed() = runOnMainClock {
        mainClock.autoAdvance = false
        val agent = SampleAgent(DemoClock())
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { closing(LinkDeviceState(agent, LinkRole.ExistingDevice)) }
            MaterialTheme {
                WithRunner {
                    runner = LocalRunner.current
                    LinkDeviceScreen(state, platform, onBack = {}, onDone = {})
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Scan QR").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onNode(hasText(SCAN_FAILED) and hasClickAction()).assertExists()
        onAllNodesWithText("Scan QR").assertCountEquals(0)
        assertNull(runner.notices.shown)
        mainClock.advanceTimeBy(HOLD_MS)
        onNodeWithText("Scan QR").assertExists()
    }
}
