package app.fresence.ui.room

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.demo.demoInviteLink
import app.fresence.model.AccountName
import app.fresence.model.InviterView
import app.fresence.model.JoinResult
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.RoomCards
import app.fresence.ui.rooms.RoomState
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.settings.RecordingClipboard
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.runBlocking
import java.awt.datatransfer.DataFlavor
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class JoiningTest : MainClockTest() {
    @Test
    fun joiningShowsMyCardAndTheInvitersRowUntilTheirCardOpens() = runOnMainClock {
        val clock = DemoClock()
        val agent = OnboardingAgent(clock)
        val room = runBlocking {
            agent.createAccount("Nika")
            (agent.join(demoInviteLink(Sample.SERVER, Sample.weekend.bytes, 1, "Maya's room", "Maya")) as JoinResult.Joined).room
        }
        setContent {
            val state = androidx.compose.runtime.remember { closing(RoomState(agent, room, clock)) }
            WithRunner {
                TileTime(clock.now()) {
                    state.uiState.collectAsStateWithLifecycle().value?.let { RoomCards(it, onUpdate = {}, onLeave = {}) }
                }
            }
        }
        onNodeWithText("Nika").assertExists()
        onNodeWithText("Maya").assertExists()
        onNodeWithText(WAITING_LINE).assertExists()
        onNodeWithText("Leave Maya's room").assertDoesNotExist()
        assertTrue(agent.model.value.rooms.single().joining)
        agent.advance(4.seconds)
        waitUntil(timeoutMillis = UI_WAIT_MS) { !showsText(WAITING_LINE) }
        onNodeWithText("Nika").assertExists()
        onNodeWithText("Maya").assertExists()
    }

    @Test
    fun theInvitersCardOpensInTheirRowWithoutMovingMine() = runOnMainClock {
        val clock = DemoClock()
        val sample = SampleAgent(clock).model.value
        fun friends(joining: Boolean) = sample.copy(
            rooms = sample.rooms.map { room ->
                val pair = room.members.filter { it.account == Sample.me || it.account == Sample.nora }
                room.copy(members = pair, joining = joining, inviter = InviterView(Sample.nora, AccountName("Nora")))
            },
        ).let { checkNotNull(roomUi(it, Sample.friends, clock.now())) }
        val shown = mutableStateOf(friends(joining = true))
        setContent {
            WithRunner {
                TileTime(clock.now()) { RoomCards(shown.value, onUpdate = {}, onLeave = {}) }
            }
        }
        waitForIdle()
        onNodeWithText(WAITING_LINE).assertExists()
        fun top(name: String) = onAllNodesWithText(name).fetchSemanticsNodes().minOfOrNull { it.boundsInRoot.top }
        val mine = top("Nika")
        val row = checkNotNull(top("Nora"))
        mainClock.autoAdvance = false
        shown.value = friends(joining = false)

        val tops = List(ARRIVAL_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(mine, top("Nika"), "my card moved at frame $it")
            checkNotNull(top("Nora")) { "the inviter is gone at frame $it" }
        }

        assertTrue(tops.zipWithNext().all { (a, b) -> abs(a - b) <= MAX_STEP_PX }, "the inviter jumped: $tops")
        assertTrue(abs(tops.last() - row) <= MAX_STEP_PX * 2, "the card opened away from its row: $row to ${tops.last()}")
        onNodeWithText(WAITING_LINE).assertDoesNotExist()
        onAllNodesWithText("Nora").assertCountEquals(1)
    }

    @Test
    fun aPersonWaitingToBeLetInCanRemindTheInviterOrLeave() = runOnMainClock {
        val clock = DemoClock()
        val waiting = SealedUi(Sample.nora, "Nora", SealedWhy.KeyMissing(online = false, joining = true))
        val sample = roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now())!!
        val room = sample.copy(joining = true, cards = sample.cards.take(1) + waiting)
        val sent = mutableListOf<String>()
        var left = false
        setContent {
            WithRunner(rememberRunner(rememberCoroutineScope(), send = { sent += it })) {
                TileTime(clock.now()) { RoomCards(room, onUpdate = {}, onLeave = { left = true }) }
            }
        }
        waitForIdle()

        onNodeWithText("Remind").performScrollTo().performClick()
        assertEquals(1, sent.size)
        assertTrue("let" in sent.single() && "Fresence" in sent.single(), sent.single())

        onNodeWithText("Leave").performScrollTo().performClick()
        waitForIdle()
        assertFalse(left, "the waiting room was left before the confirm")
        onNodeWithText("Leave Friends?").assertExists()
        onNode(hasText("Leave") and hasAnyAncestor(isDialog())).performClick()
        assertTrue(left)
    }

    @Test
    fun withNoWayToShareTheReminderIsCopied() = runOnMainClock {
        val clock = DemoClock()
        val waiting = SealedUi(Sample.nora, "Nora", SealedWhy.KeyMissing(online = false, joining = true))
        val sample = roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now())!!
        val clipboard = RecordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                WithRunner {
                    TileTime(clock.now()) { RoomCards(sample.copy(joining = true, cards = listOf(waiting)), onUpdate = {}, onLeave = {}) }
                }
            }
        }
        waitForIdle()

        onNodeWithText("Remind").performScrollTo().performClick()
        waitForIdle()

        val copied = clipboard.entry?.asAwtTransferable?.getTransferData(DataFlavor.stringFlavor) as String?
        assertTrue(copied.orEmpty().startsWith("I am waiting to get into your room"), "copied: $copied")
    }

    @Test
    fun aRefusedJoinAsksForANewLinkAndCanStillBeLeft() = runOnMainClock {
        val clock = DemoClock()
        val room = roomUi(SampleAgent(clock).model.value, Sample.friends, clock.now())!!
        var left = false
        setContent {
            WithRunner {
                TileTime(clock.now()) { RoomCards(room.copy(joining = true, refused = true), onUpdate = {}, onLeave = { left = true }) }
            }
        }
        waitForIdle()
        onNodeWithText("Couldn't join").assertExists()
        onNodeWithText("Ask for a new link").assertExists()
        onNodeWithText("Leave Friends").performClick()
        waitForIdle()
        assertFalse(left, "the refused join was left before the confirm")
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertFalse(left, "Cancel left the refused join")
        onNodeWithText("Leave Friends").performClick()
        waitForIdle()
        onNodeWithText("Leave").performClick()
        assertTrue(left)
    }

    private companion object {
        const val WAITING_LINE = "Opening their card"
        const val ARRIVAL_FRAMES = 90
        const val MAX_STEP_PX = 12f
    }
}
