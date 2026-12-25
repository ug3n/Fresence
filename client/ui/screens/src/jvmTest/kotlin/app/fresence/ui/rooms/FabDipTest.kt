package app.fresence.ui.rooms

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.ui.app.TileTime
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.room.clip.FabDip
import app.fresence.ui.room.clip.FabDipGap
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Start = Instant.parse("2026-11-08T12:00:00Z")
private val VIEWPORT = 600.dp
private const val FRAME_MS = 16L
private const val FRAMES = 60
private const val ROOMY = 10_000f
private const val SLACK_PX = 1f
private const val SMOOTH_STEP = 0.2f
private const val DIP_ROOM = 40f

@OptIn(ExperimentalTestApi::class)
class FabDipTest {
    private class Stage(val dip: FabDip, val scroll: ScrollState, val card: SemanticsNodeInteraction, val chevron: SemanticsNodeInteraction)

    private fun ComposeUiTest.stage(room: Float, homeAbove: Float = 0f): Stage {
        val ui = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        lateinit var dip: FabDip
        lateinit var scroll: ScrollState
        setContent {
            MaterialTheme {
                scroll = rememberScrollState()
                val scope = rememberCoroutineScope()
                dip = remember { FabDip(scope) }
                val runner = rememberRunner(scope)
                val ticker = remember { mutableStateOf(Start) }
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    RoomCards(ui, onUpdate = {}, onLeave = {}, Modifier.height(VIEWPORT), PaddingValues(bottom = VIEWPORT), scroll = scroll, fabDip = dip)
                }
            }
        }
        waitForIdle()
        val chevron = onAllNodesWithContentDescription("Details").onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("card $cardId") { it.id == cardId })
        val edge = with(density) { (FabDipGap - CardPadding).toPx() }
        runOnIdle {
            dip.room = room
            dip.homeTop = card.bottomPx() + edge - homeAbove
        }
        return Stage(dip, scroll, card, chevron)
    }

    private fun SemanticsNodeInteraction.bottomPx(): Float = getUnclippedBoundsInRoot().bottom.value * fetchSemanticsNode().layoutInfo.density.density

    private fun ComposeUiTest.frames(block: () -> Float): List<Float> = List(FRAMES) {
        mainClock.advanceTimeBy(FRAME_MS)
        block()
    }

    private fun Stage.clearance(): Float {
        val edge = with(card.fetchSemanticsNode().layoutInfo.density) { (FabDipGap - CardPadding).toPx() }
        return dip.homeTop + dip.value - (card.bottomPx() + edge)
    }

    @Test
    fun aCardOpeningAboveTheRecordButtonDipsTheButtonAndLeavesTheListInPlace() = runComposeUiTest {
        val stage = stage(ROOMY)
        val closed = stage.card.bottomPx()
        mainClock.autoAdvance = false
        stage.chevron.performSemanticsAction(SemanticsActions.OnClick)
        val clear = frames { stage.clearance() }
        val grown = stage.card.bottomPx() - closed
        assertTrue(grown > 0f, "the card did not open")
        assertEquals(0, stage.scroll.value, "the list scrolled while the button had room to dip")
        assertTrue(abs(stage.dip.value - grown) <= SLACK_PX, "the button dipped ${stage.dip.value} for a card that grew $grown")
        assertTrue(clear.all { it >= -SLACK_PX }, "the button covered the opening card: $clear")
    }

    @Test
    fun aCardGrowingPastTheDipRoomScrollsOnlyTheRest() = runComposeUiTest {
        val room = 20f
        val stage = stage(room)
        val closed = stage.card.bottomPx()
        mainClock.autoAdvance = false
        stage.chevron.performSemanticsAction(SemanticsActions.OnClick)
        val clear = frames { stage.clearance() }
        val grown = stage.card.bottomPx() + stage.scroll.value - closed
        assertEquals(room, stage.dip.value, "the button did not use all its room")
        assertTrue(abs(stage.scroll.value - (grown - room)) <= SLACK_PX, "the list scrolled ${stage.scroll.value} for ${grown - room} past the dip")
        assertTrue(clear.all { it >= -SLACK_PX }, "the button covered the opening card: $clear")
    }

    @Test
    fun aClosingCardLetsTheButtonRiseSmoothlyWithoutCatchingItsEdge() = runComposeUiTest {
        val stage = stage(DIP_ROOM)
        stage.chevron.performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        val dipped = stage.dip.value
        assertEquals(DIP_ROOM, dipped, "the button did not dip all its room")
        mainClock.autoAdvance = false
        stage.chevron.performSemanticsAction(SemanticsActions.OnClick)
        val clear = mutableListOf<Float>()
        val values = listOf(dipped) + frames { stage.dip.value.also { clear += stage.clearance() } }
        assertEquals(0f, values.last(), "the button did not come back home: $values")
        assertTrue(values.zipWithNext().all { (a, b) -> b <= a }, "the button went back down while rising: $values")
        assertTrue(values.zipWithNext().all { (a, b) -> a - b <= dipped * SMOOTH_STEP }, "the button jumped while rising: $values")
        assertTrue(clear.all { it >= -SLACK_PX }, "the rising button caught the closing card: $clear")
    }

    @Test
    fun scrollingTheListDownWhileDippedSendsTheButtonHome() = runComposeUiTest {
        val stage = stage(ROOMY, homeAbove = 200f)
        stage.chevron.performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertTrue(stage.dip.value > 0f, "the button did not dip")
        runOnIdle { runBlocking { stage.scroll.scrollTo(stage.scroll.value + 100) } }
        waitForIdle()
        val up = stage.dip.value
        assertTrue(abs(stage.clearance()) <= SLACK_PX, "the dipped button left the card edge when the list moved up: ${stage.clearance()}")
        runOnIdle { runBlocking { stage.scroll.scrollTo(stage.scroll.value - 60) } }
        waitForIdle()
        assertTrue(up > 0f, "the button rose fully on a small move up")
        assertEquals(0f, stage.dip.value, "the button stayed dipped after the list moved down")
    }
}
