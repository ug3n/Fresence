package app.fresence.ui.rooms

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.model.Connection
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.flow.update
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoomsContentTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = RoomlessStage(clock).apply {
        state.update { it.copy(connection = Connection.Connected, config = it.config.copy(samples_gone = false)) }
    }
    private val state by lazy { closing(RoomsState(stage, clock, awaitedJoin = AwaitedJoin())) }

    @Test
    fun theHomeRendersTheSamplesFromStateValuesAlone() = runOnMainClock {
        val ui = state.uiState.value
        val sampleCards = state.sampleHome.cardsState.value
        val overlay = state.overlayState.value
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                val zone = LocalZone.current
                val status = remember { closing(StatusState(stage, clock, zone)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                ) {
                    MediaScreenLayout(Modifier.size(400.dp, 760.dp)) {
                        RoomsContent(
                            ui, sampleCards, { overlay }, state, { null }, null, null, BarePlatform(),
                            onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {},
                        )
                    }
                }
            }
        }
        waitForIdle()

        assertTrue(onAllNodesWithText("Example friend").fetchSemanticsNodes().isNotEmpty(), "the sample card is drawn from the given state")
    }
}
