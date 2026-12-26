package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.app.showsDescription
import app.fresence.ui.app.showsText
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.room.RoomMenu
import app.fresence.ui.room.RoomPanel
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

private const val DOUBLE_FONT = 2f
private val NARROW_PHONE = 360.dp

private class JoinStage(private val clock: DemoClock) : Agent by SampleAgent(clock) {
    val state = MutableStateFlow(sampleModel(clock.now()))
    val cancelled = mutableListOf<PendingWrite>()

    override val model: StateFlow<AppModel> = state

    var refusal: ClientError? = null

    override suspend fun join(link: String): JoinResult = refusal?.let { throw it } ?: JoinResult.Joined(Sample.friends)

    override suspend fun cancelPending(write: PendingWrite) {
        cancelled += write
        state.update { it.copy(pending = it.pending - write) }
    }

    fun remembered(name: String, link: String = "https://fresence.example.com/j#$name", error: ClientError? = null): PendingWrite {
        val target = PendingTarget.Join(link, Sample.weekend, RoomName(name), clock.now() - 5.minutes)
        val write = PendingWrite(PendingKind.Join, target, error?.let(PendingState::Failed) ?: PendingState.Waiting)
        state.update { it.copy(pending = it.pending + write) }
        return write
    }
}

@OptIn(ExperimentalTestApi::class)
class JoinRowsTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = JoinStage(clock)
    private val felt = FeltHaptics()
    private val state by lazy { closing(RoomsState(stage, clock, awaitedJoin = AwaitedJoin())) }

    private fun ComposeUiTest.panel() = setContent {
        WithRunner {
            MaterialTheme {
                val ui by state.uiState.collectAsStateWithLifecycle()
                val menu = RoomMenu(ui.rooms, ui.current, {}, null, {}, ui.joins, state::cancelJoin)
                RoomPanel(menu, onClose = {})
            }
        }
    }

    @Test
    fun aRefusedJoinIsRejectedAndTheRetryThatGetsInConfirms() = runSkikoOnMainClock {
        stage.refusal = ClientError.Offline
        val link = runBlocking { stage.invite(Sample.friends, 1, 7.days) }
        val join = closing(JoinState(stage, link))
        setContent {
            WithRunner {
                CompositionLocalProvider(LocalHaptics provides felt.haptics) { MaterialTheme { JoinSheet(join, BarePlatform(), onLeave = {}) } }
            }
        }
        waitForIdle()
        assertEquals(emptyList(), felt.played)

        runOnIdle { join.join() }
        waitForIdle()
        assertEquals(listOf(Haptic.JOIN_FAILED), felt.played)

        stage.refusal = null
        runOnIdle { join.join() }
        waitForIdle()
        assertEquals(listOf(Haptic.JOIN_FAILED, Haptic.JOINED), felt.played)
    }

    @Test
    fun everyRoomRowKeepsAMuteButtonThatTogglesWithoutSwitchingRooms() = runSkikoOnMainClock {
        val muted = mutableStateOf(emptySet<RoomId>())
        val selected = mutableListOf<RoomId>()
        setContent {
            WithRunner {
                MaterialTheme {
                    val ui by state.uiState.collectAsStateWithLifecycle()
                    val rooms = ui.rooms.map { it.copy(muted = it.id in muted.value) }
                    val menu = RoomMenu(
                        rooms,
                        ui.current,
                        { selected += it },
                        null,
                        {},
                        onMute = { room, on -> muted.value = if (on) muted.value + room else muted.value - room },
                    )
                    CompositionLocalProvider(LocalHaptics provides felt.haptics) { RoomPanel(menu, onClose = {}) }
                }
            }
        }
        waitForIdle()
        val others = state.uiState.value.rooms.filter { it.id != state.uiState.value.current }
        onAllNodesWithContentDescription("Mute").assertCountEquals(others.size)

        onAllNodesWithContentDescription("Mute")[0].performClick()
        waitForIdle()

        assertEquals(setOf(others.first().id), muted.value)
        onAllNodesWithContentDescription("Unmute").assertCountEquals(1)
        onNodeWithContentDescription("Unmute").performClick()
        waitForIdle()
        assertEquals(listOf(Haptic.SWITCH_OFF, Haptic.SWITCH_ON), felt.played)
        assertEquals(emptySet(), muted.value)
        assertEquals(emptyList(), selected)
    }

    @Test
    fun aRememberedJoinShowsAJoinsWhenOnlineRow() = runSkikoOnMainClock {
        stage.remembered("Lisbon trip")
        panel()
        waitForIdle()

        assertTrue(showsText("Joins when online"))
        assertTrue(showsText("Lisbon trip, from the invite"))
        assertTrue(showsDescription("Cancel joining"))
    }

    @Test
    fun theJoinRowTextIsNotCutAtTheLargestFontOnANarrowPhone() = runSkikoOnMainClock {
        stage.remembered("Lisbon trip")
        stage.remembered("Refused trip", error = ClientError.NotAllowed("invite_proof_rejected"))
        setContent {
            WithRunner {
                MaterialTheme {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, DOUBLE_FONT)) {
                        Box(Modifier.width(NARROW_PHONE)) {
                            val ui by state.uiState.collectAsStateWithLifecycle()
                            RoomPanel(RoomMenu(ui.rooms, ui.current, {}, null, {}, ui.joins, state::cancelJoin), onClose = {})
                        }
                    }
                }
            }
        }
        waitForIdle()

        listOf("Joins when online", "The invite no longer works", "Lisbon trip, from the invite", "Refused trip, from the invite").forEach { assertWhole(it) }
    }

    @Test
    fun theLineUnderTheInviterIsNotCutAtTheLargestFontOnANarrowPhone() = runSkikoOnMainClock {
        setContent {
            WithRunner {
                MaterialTheme {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, DOUBLE_FONT)) {
                        Box(Modifier.width(NARROW_PHONE)) { SealedRow(SealedUi(Sample.nora, "Nora", SealedWhy.KeyMissing(online = false))) }
                    }
                }
            }
        }
        waitForIdle()

        assertWhole("Their card opens once they are online")
    }

    @Test
    fun aJoinThatWaitsForItsInviterSaysSoInsteadOfPromisingACard() = runSkikoOnMainClock {
        setContent {
            WithRunner {
                MaterialTheme {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, DOUBLE_FONT)) {
                        Column(Modifier.width(NARROW_PHONE)) {
                            SealedRow(SealedUi(Sample.nora, "Nora", SealedWhy.KeyMissing(online = false, joining = true)))
                            SealedRow(SealedUi(Sample.theo, null, SealedWhy.KeyMissing(online = false, joining = true)))
                        }
                    }
                }
            }
        }
        waitForIdle()

        listOf("You'll join once Nora is online", "You'll join once your friend is online").forEach { assertWhole(it) }
    }

    private fun ComposeUiTest.assertWhole(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        assertFalse(layouts.single().hasVisualOverflow, "$text is cut to ${layouts.single().lineCount} lines")
    }

    @Test
    fun noRememberedJoinShowsNoRow() = runSkikoOnMainClock {
        panel()
        waitForIdle()

        assertFalse(showsText("Joins when online"))
    }

    @Test
    fun cancellingTheJoinRowCancelsThePendingJoin() = runSkikoOnMainClock {
        val write = stage.remembered("Lisbon trip")
        panel()
        waitForIdle()

        onNodeWithContentDescription("Cancel joining").performClick()
        waitForIdle()

        assertEquals(listOf(write), stage.cancelled)
        assertFalse(showsText("Joins when online"))
    }

    @Test
    fun aRefusedJoinRowSaysTheInviteNoLongerWorks() = runSkikoOnMainClock {
        val write = stage.remembered("Lisbon trip", error = ClientError.NotAllowed("invite_proof_rejected"))
        panel()
        waitForIdle()

        assertTrue(showsText("The invite no longer works"))
        assertTrue(showsText("Lisbon trip, from the invite"))
        assertFalse(showsText("Joins when online"))

        onNodeWithContentDescription("Remove").performClick()
        waitForIdle()

        assertEquals(listOf(write), stage.cancelled)
        assertFalse(showsText("The invite no longer works"))
    }

    @Test
    fun aRefusedJoinRowComesBeforeThoseStillWaiting() = runTestOnMain {
        stage.remembered("Waiting trip")
        stage.remembered("Refused trip", error = ClientError.NotAllowed("invite_proof_rejected"))

        runCurrent()
        assertEquals(listOf("Refused trip", "Waiting trip"), state.ui.joins.map { it.roomName })
        assertNull(state.ui.joins.last().refusal)
        assertEquals(JoinProblem.Gone, state.ui.joins.first().refusal)
    }

    @Test
    fun aJoinRowLeavesWhenTheCoreDropsTheJoin() = runTestOnMain {
        val write = stage.remembered("Lisbon trip")
        runCurrent()
        assertEquals(1, state.ui.joins.size)

        stage.state.update { it.copy(pending = it.pending - write) }

        runCurrent()
        assertTrue(state.ui.joins.isEmpty())
    }
}
