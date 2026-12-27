package app.fresence.ui.feedback

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.Recreation
import app.fresence.ui.app.SlidingKeyboard
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.showsDescription
import app.fresence.ui.app.showsText
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.LogSharing
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.ScreenshotSource
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.FeedbackRequest
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.Haptics
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalKeyboardInsets
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

private val KEYBOARD_OPEN_HEIGHT = 300.dp
private const val PICKED_SIDE = 16
private const val SHOT_WIDTH = 200
private const val SHOT_HEIGHT = 100
private const val SWAP_SETTLED_MS = 1000L
private const val SEND_FRAMES = 20
private const val SHORT_OF_THE_WAIT_MS = 800L
private const val KEYBOARD_PX = 1

private fun openKeyboard() = SlidingKeyboard().apply { stand(KEYBOARD_PX) }

@Suppress("ktlint:standard:max-line-length")
private class SendingPlatform(
    private val failure: Exception? = null,
    canShareLogs: Boolean = false,
    canAttachScreenshot: Boolean = false,
    picked: ImageBitmap? = null,
    override val sentReports: SentReports = MemorySentReports(),
    private val gate: CompletableDeferred<Unit>? = null,
) : BarePlatform() {
    val sent = mutableListOf<String>()
    val sentWithLog = mutableListOf<Boolean>()
    val sentScreenshots = mutableListOf<ImageBitmap?>()
    var attempts = 0
    val errors = mutableListOf<String>()
    override val feedback = object : FeedbackChannel {
        override suspend fun send(report: FeedbackReport): String {
            attempts++
            failure?.let { throw it }
            gate?.await()
            sent += report.message
            sentWithLog += report.attachLog
            sentScreenshots += report.screenshot
            return "CODE"
        }
    }
    override val photoSources = object : PhotoSources {
        override val sources = listOf(PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }
    override val logSharing: LogSharing? = if (canShareLogs) {
        object : LogSharing {
            override suspend fun logs(): String = ""

            override suspend fun share(description: String) = Unit
        }
    } else {
        null
    }
    override val screenshots: ScreenshotSource? = if (canAttachScreenshot) {
        object : ScreenshotSource {
            override suspend fun pick(): ImageBitmap? = picked

            override fun pasted(): ImageBitmap? = null
        }
    } else {
        null
    }

    override fun logError(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
        errors += event
    }
}

private class UnwritableSentReports : SentReports by MemorySentReports() {
    override suspend fun update(transform: (List<SentReport>) -> List<SentReport>) = throw IOException("disk full")
}

@OptIn(ExperimentalTestApi::class)
class FeedbackFormTest : MainClockTest() {
    private val felt = mutableListOf<HapticFeedbackType>()
    private val haptics = Haptics(
        null,
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        },
    )

    @Suppress("ktlint:standard:max-line-length")
    private fun ComposeUiTest.form(
        platform: SendingPlatform,
        shown: State<Boolean> = mutableStateOf(true),
        onReports: () -> Unit = {},
        onDone: () -> Unit = {},
        height: Dp = Dp.Unspecified,
        keyboard: SlidingKeyboard = SlidingKeyboard(comesOnFocus = false),
        agent: SampleAgent = SampleAgent(DemoClock()),
        request: FeedbackRequest = FeedbackRequest(),
        host: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) = setContent {
        @Suppress("ktlint:standard:max-line-length")
        val state = androidx.compose.runtime.remember(agent, platform) { FeedbackState(agent, platform.sentReports, "test") }
        androidx.compose.runtime.DisposableEffect(state) { onDispose { state.close() } }
        WithRunner {
            TileTime(Instant.parse("2026-10-06T10:00:00Z"), LocalHaptics provides haptics, LocalKeyboardInsets provides keyboard.insets) {
                MaterialTheme {
                    Column(Modifier.height(height)) {
                        host {
                            if (shown.value) {
                                FeedbackForm(state, platform, request, onDone = onDone, onReports = onReports)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.reopen(shown: MutableState<Boolean>) {
        shown.value = false
        waitForIdle()
        shown.value = true
        waitForIdle()
    }

    @Test
    fun aReportThatLandsAfterTheScreenIsRecreatedStillThanks() = runOnMainClock {
        val gate = CompletableDeferred<Unit>()
        val screen = Recreation()
        form(SendingPlatform(gate = gate), host = screen::Host)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitForIdle()

        screen.recreate(this)
        gate.complete(Unit)
        waitForIdle()

        onNodeWithContentDescription("Number CODE").assertExists()
    }

    @Test
    fun aSentReportDoesNotReturnAsADraftWhenTheScreenIsRecreated() = runOnMainClock {
        val platform = SendingPlatform()
        val screen = Recreation()
        form(platform, host = screen::Host)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitForIdle()

        screen.recreate(this)

        onNodeWithContentDescription("Number CODE").assertExists()
        assertNull(platform.sentReports.draft.value)
        assertEquals(listOf(HapticFeedbackType.Confirm), felt)
    }

    @Test
    fun enterSendsTheMessage() = runOnMainClock {
        val platform = SendingPlatform()
        form(platform)
        onNodeWithText("What happened? What were you doing?").performTextInput("Cannot send")
        onNodeWithText("Cannot send").performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }
        assertEquals(listOf("Cannot send"), platform.sent)
    }

    @Test
    fun shiftEnterBreaksTheLine() = runOnMainClock {
        val platform = SendingPlatform()
        form(platform)
        onNodeWithText("What happened? What were you doing?").performTextInput("first")
        onNodeWithText("first").performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        onNodeWithText("first\n").performTextInput("second")
        onNodeWithText("first\nsecond").assertExists()
        waitForIdle()
        assertEquals(emptyList(), platform.sent)
    }

    @Test
    fun enterOnAnEmptyMessageSendsNothing() = runOnMainClock {
        val platform = SendingPlatform()
        form(platform)
        onNodeWithText("What happened? What were you doing?").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(emptyList(), platform.sent)
    }

    @Test
    fun aClosedFormKeepsTheTextForNextTime() = runOnMainClock {
        val platform = SendingPlatform()
        val shown = mutableStateOf(true)
        form(platform, shown)
        onNodeWithText("Idea").performClick()
        onNodeWithText("What to add or change?").performTextInput("Card stuck")
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sentReports.draft.value != null }

        reopen(shown)

        onNodeWithText("Card stuck").assertExists()
        onNodeWithText("Idea").assertIsSelected()
    }

    @Test
    fun typingIntoARestoredDraftDoesNotLandBeforeIt() = runOnMainClock {
        val platform = SendingPlatform()
        val shown = mutableStateOf(true)
        form(platform, shown)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card")
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sentReports.draft.value != null }
        reopen(shown)

        onNodeWithText("Card").performTextInput(" stuck")

        onNodeWithText("Card stuck").assertExists()
    }

    @Test
    fun aCaretInTheMiddleOfTheMessageStaysThereWhenTheScreenIsRecreated() = runOnMainClock {
        val screen = Recreation()
        form(SendingPlatform(), host = screen::Host)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Card stuck").performTextInputSelection(TextRange(4))

        screen.recreate(this)
        onNodeWithText("Card stuck").performTextInput(" is")

        onNodeWithText("Card is stuck").assertExists()
    }

    @Test
    fun aSentMessageDoesNotComeBack() = runOnMainClock {
        val platform = SendingPlatform()
        val shown = mutableStateOf(true)
        form(platform, shown)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }
        waitForIdle()
        assertEquals(listOf(HapticFeedbackType.Confirm), felt)

        reopen(shown)

        onNodeWithText("What happened? What were you doing?").assertExists()
        assertNull(platform.sentReports.draft.value)
    }

    @Test
    fun aReportThatCannotBeKeptLocallyStillCountsAsSent() = runOnMainClock {
        val platform = SendingPlatform(sentReports = UnwritableSentReports())
        form(platform)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsDescription("Number CODE") }

        assertEquals(1, platform.attempts)
        assertEquals(listOf("feedback_sent_unrecorded"), platform.errors)
    }

    @Test
    fun theThanksShowTheNumberAndLeadToTheReports() = runOnMainClock {
        var opened = false
        form(SendingPlatform(), mutableStateOf(true), onReports = { opened = true })
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("My reports") }

        onNodeWithContentDescription("Number CODE").assertExists()
        onNodeWithText("My reports").performClick()
        assertTrue(opened)
    }

    @Test
    fun atScaleZeroTheSendEndsOnTheThanksAndFocusesDone() = runOnMainClock(effectContext = NoMotion) {
        var done = false
        form(SendingPlatform(), mutableStateOf(true), onDone = { done = true })
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Done") }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        assertTrue(done)
    }

    @Test
    fun enterOnTheThanksClosesTheForm() = runOnMainClock {
        var done = false
        form(SendingPlatform(), onDone = { done = true })
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Card stuck").performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = UI_WAIT_MS) { showsText("Done") }
        waitForIdle()
        assertFalse(done)

        onRoot().performKeyInput { pressKey(Key.Enter) }
        assertTrue(done)
    }

    @Test
    fun aFailedSendBringsTheFormBackForAnotherTry() = runOnMainClock {
        val platform = SendingPlatform(failure = IllegalStateException("offline"))
        form(platform, mutableStateOf(true))
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.attempts == 1 }
        waitForIdle()

        onNodeWithText("Card stuck").assertExists()
        onNodeWithText("Send").assertIsEnabled()
        assertEquals(listOf(HapticFeedbackType.Reject), felt)
    }

    @Test
    fun withTheKeyboardOpenEveryControlStaysInViewInOneCompactRow() = runOnMainClock {
        form(
            SendingPlatform(canShareLogs = true, canAttachScreenshot = true),
            mutableStateOf(true),
            height = KEYBOARD_OPEN_HEIGHT,
            keyboard = openKeyboard(),
        )

        onNodeWithText("Last day of logs").assertIsDisplayed()
        onNodeWithText("Add a screenshot").assertIsDisplayed()
        onNodeWithText("Send").assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Without titles, tracks or names").fetchSemanticsNodes().size)
    }

    @Test
    fun theRowsTurnIntoChipsGraduallyWhileTheKeyboardMoves() = runOnMainClock {
        val keyboard = SlidingKeyboard(comesOnFocus = false)
        form(SendingPlatform(canShareLogs = true), mutableStateOf(true), keyboard = keyboard)
        mainClock.autoAdvance = false

        for (open in listOf(true, false)) {
            keyboard.stand(if (open) KEYBOARD_PX else 0)
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            onNodeWithText("Without titles, tracks or names").assertExists()
            assertEquals(2, onAllNodesWithText("Last day of logs").fetchSemanticsNodes().size)

            mainClock.advanceTimeBy(SWAP_SETTLED_MS)
            assertEquals(1, onAllNodesWithText("Last day of logs").fetchSemanticsNodes().size)
        }
        onNodeWithText("Without titles, tracks or names").assertExists()
    }

    @Test
    fun theRowsDoNotSwapWhileTheFormLeavesBehindTheHidingKeyboard() = runOnMainClock {
        val keyboard = openKeyboard()
        val gate = CompletableDeferred<Unit>()
        form(SendingPlatform(canShareLogs = true, gate = gate), mutableStateOf(true), keyboard = keyboard)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        keyboard.stand(0)

        repeat(SEND_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(1, onAllNodesWithText("Last day of logs").fetchSemanticsNodes().size)
            assertEquals(0, onAllNodesWithText("Without titles, tracks or names").fetchSemanticsNodes().size)
        }
        gate.complete(Unit)
    }

    @Test
    fun theRowsComeBackOnceTheAwaitedKeyboardCloses() = runOnMainClock {
        val keyboard = SlidingKeyboard()
        form(SendingPlatform(canShareLogs = true), keyboard = keyboard)
        assertEquals(0, onAllNodesWithText("Without titles, tracks or names").fetchSemanticsNodes().size)

        keyboard.stand(KEYBOARD_PX)
        waitForIdle()
        keyboard.stand(0)
        waitForIdle()

        onNodeWithText("Without titles, tracks or names").assertExists()
    }

    @Test
    fun theRowsUnfoldWhenTheAwaitedKeyboardNeverShows() = runOnMainClock {
        mainClock.autoAdvance = false
        form(SendingPlatform(canShareLogs = true), keyboard = SlidingKeyboard())
        mainClock.advanceTimeBy(SHORT_OF_THE_WAIT_MS)
        onNodeWithText("Without titles, tracks or names").assertDoesNotExist()

        mainClock.advanceTimeBy(SWAP_SETTLED_MS)

        onNodeWithText("Without titles, tracks or names").assertExists()
        assertEquals(1, onAllNodesWithText("Last day of logs").fetchSemanticsNodes().size)
    }

    @Test
    fun withTheKeyboardClosedTheFullRowsExplainTheirChoices() = runOnMainClock {
        form(SendingPlatform(canShareLogs = true, canAttachScreenshot = true), mutableStateOf(true))

        onNodeWithText("Without titles, tracks or names").assertExists()
        onNodeWithText("Pick one from the gallery").assertExists()
    }

    @Test
    fun theLogIsNotAttachedUnlessAsked() = runOnMainClock {
        val platform = SendingPlatform(canShareLogs = true)
        form(platform, mutableStateOf(true), keyboard = openKeyboard())
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }

        assertEquals(listOf(false), platform.sentWithLog)
    }

    @Test
    fun theLogChipSwitchesTheLogOnForTheSentReport() = runOnMainClock {
        val platform = SendingPlatform(canShareLogs = true)
        form(platform, mutableStateOf(true), keyboard = openKeyboard())
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Last day of logs").performClick()
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }

        assertEquals(listOf(true), platform.sentWithLog)
    }

    @Test
    fun aPickedImageGoesWithTheReport() = runOnMainClock {
        val picked = ImageBitmap(PICKED_SIDE, PICKED_SIDE)
        val platform = SendingPlatform(canAttachScreenshot = true, picked = picked)
        form(platform, mutableStateOf(true))
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Pick one from the gallery").assertExists()
        onNodeWithText("Add a screenshot").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { onAllNodesWithText("Add a screenshot").fetchSemanticsNodes().isEmpty() }
        onNodeWithText("Screenshot").assertExists()
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }

        assertSame(picked, platform.sentScreenshots.single())
    }

    @Test
    fun aShakeScreenshotGoesOutWithFriendsTilesAndStatusCoveredAndOwnReadable() = runOnMainClock {
        val shot = ImageBitmap(SHOT_WIDTH, SHOT_HEIGHT).also { image ->
            Canvas(image).drawRect(0f, 0f, SHOT_WIDTH.toFloat(), SHOT_HEIGHT.toFloat(), Paint().apply { color = Color.White })
        }
        val half = SHOT_WIDTH / 2
        val row = SHOT_HEIGHT / 2
        fun area(own: Boolean, grid: String, left: Int, top: Int) = InspectedTile(
            device = if (own) "mine" else "friend",
            own = own,
            grid = grid,
            index = 0,
            type = "status",
            place = "",
            bounds = listOf(left, top, left + half, top + row),
        )
        val friendStatus = area(own = false, grid = "header", left = 0, top = 0)
        val friendTile = area(own = false, grid = "row", left = 0, top = row)
        val ownStatus = area(own = true, grid = "header", left = half, top = 0)
        val ownTile = area(own = true, grid = "row", left = half, top = row)
        val platform = SendingPlatform()
        form(platform, request = FeedbackRequest(screenshot = shot, tiles = listOf(friendStatus, friendTile, ownStatus, ownTile)))
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Screenshot").performClick()
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { platform.sent.isNotEmpty() }

        val sent = checkNotNull(platform.sentScreenshots.single()).toPixelMap()
        fun center(area: InspectedTile) = sent[area.rect.center.x.toInt(), area.rect.center.y.toInt()]
        assertTrue(center(friendStatus) != Color.White, "a friend's status line is covered")
        assertTrue(center(friendTile) != Color.White, "a friend's tile is covered")
        assertEquals(Color.White, center(ownStatus), "the own status line stays readable")
        assertEquals(Color.White, center(ownTile), "an own tile stays readable")
    }

    @Test
    fun aCancelledPickLeavesTheFormAsItWas() = runOnMainClock {
        form(SendingPlatform(canAttachScreenshot = true), mutableStateOf(true))
        onNodeWithText("Add a screenshot").performClick()
        waitForIdle()

        onNodeWithText("Add a screenshot").assertExists()
    }

    @Test
    fun aSentReportRemembersTheDeviceItCameFrom() = runOnMainClock {
        val agent = SampleAgent(DemoClock())
        val before = agent.model.value.me?.content?.feedback_devices.orEmpty()
        val device = checkNotNull(agent.model.value.me).let { me -> me.devices.first { it.id == me.device }.name }
        form(SendingPlatform(), mutableStateOf(true), agent = agent)
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        onNodeWithText("Send").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { "CODE" in agent.model.value.me?.content?.feedback_devices.orEmpty() }

        assertEquals(before + ("CODE" to checkNotNull(device).value), agent.model.value.me?.content?.feedback_devices.orEmpty())
    }
}
