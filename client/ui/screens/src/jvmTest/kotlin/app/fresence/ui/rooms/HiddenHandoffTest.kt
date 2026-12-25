package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.ui.app.TileTime
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Start = Instant.parse("2026-11-08T12:00:00Z")
private const val FRAMES = 40

@OptIn(ExperimentalTestApi::class)
class HiddenHandoffTest {
    private val friend = checkNotNull(roomUi(sampleModel(Start), Sample.friends, Start))
        .cards.filterIsInstance<PersonUi>().first { !it.me && it.card.row.isNotEmpty() }
    private var example = true
    private val hidden get() = SealedUi(friend.account, friend.card.name.value, SealedWhy.Hidden(""), example = example)
    private val shown = mutableStateOf<RoomCardUi>(friend)
    private var height = 0

    private fun ComposeUiTest.cardOnScreen() {
        val ticker = mutableStateOf(Start)
        setContent {
            MaterialTheme {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(ticker, LocalRunner provides runner, LocalMinute provides rememberMinute(ticker), LocalTileMotion provides false) {
                    Column(Modifier.width(360.dp)) {
                        SwappingCard(shown.value, Modifier.onSizeChanged { height = it.height }) { card ->
                            when (card) {
                                is PersonUi -> PersonCard(card.copy(example = example))
                                is SealedUi -> SealedRow(card)
                            }
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.nameDrawings() = onAllNodesWithText(friend.card.name.value, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun aCardTurningHiddenKeepsOneHeaderWithItsNameInPlaceInsteadOfDrawingTwoCopies() = runComposeUiTest {
        cardOnScreen()
        val place = onNodeWithText(friend.card.name.value, useUnmergedTree = true).getUnclippedBoundsInRoot()
        mainClock.autoAdvance = false
        shown.value = hidden
        val copies = mutableListOf<Int>()
        val moved = mutableListOf<String>()
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            copies += nameDrawings()
            val now = onAllNodesWithText(friend.card.name.value, useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
            if (now != place) moved += "$now"
        }
        assertTrue(copies.all { it == 1 }, "name drawings per frame: $copies")
        assertTrue(moved.isEmpty(), "the name left $place: $moved")
    }

    @Test
    fun aCardTurningHiddenFoldsToItsHeaderWithoutAJumpAndUnfoldsBack() = foldsAndUnfolds()

    @Test
    fun aRealFriendTurningHiddenFoldsToItsHeaderWithoutGrowingFirstLikeASampleOne() {
        example = false
        foldsAndUnfolds()
    }

    private fun foldsAndUnfolds() = runComposeUiTest {
        cardOnScreen()
        val full = height
        mainClock.autoAdvance = false
        shown.value = hidden
        val folding = mutableListOf(height)
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            folding += height
        }
        val header = folding.last()
        assertTrue(header < full / 2, "folded to $header from $full")
        assertTrue(folding.zipWithNext().all { (a, b) -> b <= a }, "the height does not shrink steadily: $folding")
        assertTrue(folding.zipWithNext().all { (a, b) -> a - b < full / 2 }, "the height jumped: $folding")
        shown.value = friend
        val unfolding = mutableListOf(height)
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            unfolding += height
        }
        assertTrue(unfolding.zipWithNext().all { (a, b) -> b >= a }, "the height does not grow steadily: $unfolding")
        assertEquals(full, unfolding.last())
    }

    @Test
    fun aHiddenSampleSaysHiddenAndDrawsNoTilesAndComesBackAsAnExample() = runComposeUiTest {
        cardOnScreen()
        onNodeWithText("Example friend").assertExists()
        shown.value = hidden
        waitForIdle()
        onNodeWithText("Hidden").assertExists()
        onAllNodesWithText("Example friend").assertCountEquals(0)
        assertEquals(1, nameDrawings())
        shown.value = friend
        waitForIdle()
        onNodeWithText("Example friend").assertExists()
        onAllNodesWithText("Hidden").assertCountEquals(0)
    }
}
