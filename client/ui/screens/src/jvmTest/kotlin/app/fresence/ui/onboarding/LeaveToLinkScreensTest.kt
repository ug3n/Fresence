@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountLeaving
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.REASON_DELETION_EXPIRED
import app.fresence.model.wire
import app.fresence.ui.LeavingAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.EndedLeaveNotice
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.Runner
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.rememberRunner
import fresence.errors.v1.ErrorReason
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val SETTLE = 40
private const val SHEET = "leave_sheet"
private const val WAITING = "Waiting for connection"
private const val WAITING_HINT = "Continues when you're back online"
private const val SENT = "Request sent, waiting for the server"
private val NarrowPhone = Size(320f, 640f)
private val LongRooms = listOf("Футбол по субботам", "Семья", "Ночная смена", "Настолки")

class LeaveToLinkScreensTest {
    private val account = SampleAgent(DemoClock())
    private val alone = object : Agent by account {
        override val model = MutableStateFlow(account.model.value.let { m -> m.copy(me = m.me?.let { it.copy(devices = it.devices.take(1)) }) })
    }
    private val leaving = LeavingAgent(alone)
    private var left = 0

    private fun ComposeUiTest.page(fontScale: Float = 1f, content: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            MaterialTheme { WithRunner { Box(Modifier.fillMaxSize()) { content() } } }
        }
    }

    private fun ComposeUiTest.settle() {
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private fun ComposeUiTest.moves(step: AccountLeaving) {
        runOnIdle { leaving.moves(step) }
        settle()
    }

    private suspend fun ComposeUiTest.scanned(agent: Agent = leaving): NewScanState<Agent> {
        val code = assertIs<AccountCodeStep.Code>(account.accountCode().first()).code
        val state = closing(NewScanState(agent, carry = LinkCarry().apply { open = true }, logWarn = { _, _, _ -> }))
        page { NewScanScreen(state, BarePlatform(), onBack = { left++ }, onDone = {}) }
        settle()
        runOnIdle { state.scanned(code) }
        settle()
        return state
    }

    private suspend fun ComposeUiTest.scannedWithoutRooms(): NewScanState<Agent> {
        leaving.model.update { it.copy(rooms = emptyList()) }
        return scanned()
    }

    @Test
    fun theLeaveSheetKeepsItsHeightAndOffersCancelOnlyWhileItWaits() = runOnMainClock {
        var step by mutableStateOf<AccountLeaving?>(null)
        page { LeaveRoomsSheet(listOf("Family"), step, dialog = false, {}, {}, {}, Modifier.testTag(SHEET)) }
        settle()
        val asked = onNodeWithTag(SHEET).getUnclippedBoundsInRoot().height

        AccountLeaving.entries.forEach { next ->
            step = next
            repeat(SETTLE) {
                mainClock.advanceTimeByFrame()
                assertEquals(asked, onNodeWithTag(SHEET).getUnclippedBoundsInRoot().height, "$next")
            }
            onAllNodesWithText("Cancel").assertCountEquals(if (next == AccountLeaving.WAITING) 1 else 0)
            onAllNodesWithText("Leave and join").assertCountEquals(0)
        }
    }

    @Test
    fun theRussianLeaveSheetFitsANarrowPhoneInEveryState() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            runSkikoOnMainClock(NarrowPhone) {
                var step by mutableStateOf<AccountLeaving?>(null)
                page(fontScale = 1.3f) { LeaveRoomsSheet(LongRooms, step, dialog = false, {}, {}, {}) }
                (listOf(null) + AccountLeaving.entries).forEach {
                    step = it
                    settle()
                    assertTextsLaidOut()
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun aScannedCodeWithNoRoomsTellsHowFarTheLeaveIsAndBlocksBackOnlyOnceSent() = runOnMainClock {
        scannedWithoutRooms()
        moves(AccountLeaving.WAITING)
        onNodeWithText(WAITING).assertExists()
        onNodeWithContentDescription("Back").assertIsEnabled()

        moves(AccountLeaving.SENT)
        onNodeWithText(SENT).assertExists()
        onAllNodesWithText("Cancel").assertCountEquals(0)
        onNodeWithContentDescription("Back").assertIsNotEnabled()

        moves(AccountLeaving.WAITING)
        onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals(1, left)
        assertEquals(AccountLeaving.WAITING, leaving.model.value.accountLeaving, "Back cancelled the leave")
        runOnIdle { leaving.deletes() }
    }

    @Test
    fun cancelWhileTheScannedCodeWaitsReturnsToTheScanner() = runOnMainClock {
        val state = scannedWithoutRooms()
        moves(AccountLeaving.WAITING)

        onNodeWithText("Cancel").performClick()
        settle()

        assertEquals(null, assertIs<NewScanUi.Scanning>(state.ui.value).problem)
        assertEquals(null, leaving.model.value.accountLeaving)
        onAllNodesWithText(WAITING).assertCountEquals(0)
        assertEquals(0, left)
    }

    @Test
    fun aCodeThatExpiresWhileWaitingIsSaidOnTheScanner() = runOnMainClock {
        scannedWithoutRooms()
        moves(AccountLeaving.WAITING)

        runOnIdle { leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED)) }
        settle()

        onNodeWithText("Code expired", substring = true).assertExists()
    }

    @Test
    fun aCodeThatExpiresInThePocketIsToldOnceWhenTheAppIsBack() = runOnMainClock {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.STARTED }
        }
        leaving.model.update { it.copy(rooms = emptyList()) }
        val carry = LinkCarry()
        lateinit var runner: Runner
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            runner = rememberRunner(scope)
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { WithRunner(runner) { EndedLeaveNotice(carry) } }
        }
        settle()
        val waits = scope.launch { carry.leaving(leaving, LinkLeave(code = "code"), logWarn = { _, _, _ -> }) }
        settle()
        runOnIdle { leaving.ends(ClientError.NotAllowed(REASON_DELETION_EXPIRED)) }
        settle()
        assertEquals(null, runner.notices.shown?.notice?.message, "told with nobody looking")

        runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        settle()
        val told = assertNotNull(runner.notices.shown)
        assertEquals("Code expired", told.notice.message)
        assertTrue(told.notice.mustBeRead)

        listOf(Lifecycle.State.STARTED, Lifecycle.State.RESUMED).forEach { step ->
            runOnIdle { owner.lifecycle.currentState = step }
            settle()
            assertSame(told, runner.notices.shown, "a pause took the notice away or told it again")
        }
        assertEquals(null, carry.takeUntold())
        assertTrue(waits.isCompleted)
    }

    @Test
    fun aCodeOfTheSameAccountIsSaidOnTheScanner() = runOnMainClock {
        scannedWithoutRooms()

        runOnIdle { leaving.ends(ClientError.Failed(ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire)) }
        settle()

        onNodeWithText("This is a code of this same account").assertExists()
    }

    @Test
    fun theRoomsSheetOfAScannedCodeStaysThroughTheLeaveAndCancelClosesIt() = runOnMainClock {
        val state = scanned()
        onNodeWithText("Leave and join").performClick()
        settle()
        moves(AccountLeaving.WAITING)
        onAllNodesWithText(WAITING).assertCountEquals(2)

        onAllNodesWithText("Cancel").onLast().performClick()
        settle()

        assertIs<NewScanUi.Scanning>(state.ui.value)
        assertEquals(null, leaving.model.value.accountLeaving)
        onAllNodesWithText(WAITING).assertCountEquals(0)
    }

    @Test
    fun theRoomsSheetClosedJustAsTheRequestLeavesUncoversTheLeaveNotTheScanner() = runOnMainClock {
        scanned()
        onNodeWithText("Leave and join").performClick()
        settle()
        moves(AccountLeaving.WAITING)

        onAllNodesWithText(WAITING_HINT, substring = true).onLast().performTouchInput { swipeDown(endY = bottom + 2000f) }
        settle()
        assertEquals(1, left)
        onAllNodesWithText("Paste your other device's code").assertCountEquals(0)
        onNodeWithContentDescription("Back").assertIsEnabled()

        moves(AccountLeaving.SENT)
        onNodeWithContentDescription("Back").assertIsNotEnabled()
        runOnIdle { leaving.deletes() }
    }

    @Test
    fun aRequestThatLeavesWhileTheRoomsSheetGoesDownUncoversTheLeaveWithBackClosed() = runOnMainClock {
        scanned()
        onNodeWithText("Leave and join").performClick()
        settle()
        moves(AccountLeaving.WAITING)

        onAllNodesWithText(WAITING_HINT, substring = true).onLast().performTouchInput { swipeDown(endY = bottom + 2000f) }
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertEquals(0, left, "the sheet is already gone, so nothing raced")
        moves(AccountLeaving.SENT)

        onAllNodesWithText(SENT).onFirst().assertExists()
        onAllNodesWithText("Paste your other device's code").assertCountEquals(0)
        onNodeWithContentDescription("Back").assertIsNotEnabled()
        runOnIdle { leaving.deletes() }
    }

    @Test
    fun cancelIsDeadFromTheMomentLeaveIsPressedUntilTheWaitOffersItsOwn() = runOnMainClock {
        val starts = CompletableDeferred<Unit>()
        val slowToStart = object : Agent by leaving {
            override suspend fun editConfig(edit: (Config) -> Config) {
                starts.await()
                leaving.editConfig(edit)
            }
        }
        scanned(slowToStart)
        onNodeWithText("Leave and join").performClick()
        settle()
        try {
            onNodeWithText("Leave and join").assertIsNotEnabled()
            onNodeWithText("Cancel").assertIsNotEnabled()

            runOnIdle { starts.complete(Unit) }
            settle()
            moves(AccountLeaving.WAITING)
            onAllNodesWithText("Cancel").onLast().assertIsEnabled()
        } finally {
            starts.complete(Unit)
            settle()
            runOnIdle { leaving.deletes() }
        }
    }

    @Test
    fun aLeaveThatStartsWhileTheCodeIsShownTakesThePageOfTheCode() = runOnMainClock {
        var step by mutableStateOf<AccountLeaving?>(null)
        val state = closing(NewShowState(OnboardingAgent(DemoClock())))
        page { NewShowScreen(state, computer = true, {}, {}, leaving = step) }
        settle()
        assertIs<NewShowUi.Showing>(state.ui.value)

        step = AccountLeaving.WAITING
        settle()
        onNodeWithText(WAITING).assertExists()
        onNodeWithText("Cancel").assertExists()

        step = null
        settle()
        onAllNodesWithText(WAITING).assertCountEquals(0)
    }

    @Test
    fun aDeviceThatShowsItsCodeTellsHowFarTheLeaveIsBeforeTheCode() = runOnMainClock {
        var step by mutableStateOf<AccountLeaving?>(AccountLeaving.WAITING)
        var cancelled = 0
        val state = closing(NewShowState(leaving))
        page { NewShowScreen(state, computer = true, {}, {}, leaving = step, onCancelLeaving = { cancelled++ }) }
        settle()
        onNodeWithText(WAITING).assertExists()
        onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)

        step = AccountLeaving.SENT
        settle()
        onNodeWithText(SENT).assertExists()
        onNodeWithContentDescription("Back").assertIsNotEnabled()

        step = null
        settle()
        onAllNodesWithText(SENT).assertCountEquals(0)
    }
}
