package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.app.showsText
import app.fresence.ui.model.RoomChoice
import app.fresence.uikit.runComposeUiTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TOGGLES = "toggles"

@OptIn(ExperimentalTestApi::class)
class RoomTogglesTest {
    @Test
    fun choosingARoomDoesNotMoveARoomToAnotherLine() = runComposeUiTest {
        val rooms = listOf("Friends", "Weekend", "Office", "Gym", "a").map { RoomChoice(RoomId(it.encodeUtf8()), it, ready = true) }
        var width by mutableStateOf(200.dp)
        var chosen by mutableStateOf(emptySet<RoomId>())
        setContent {
            MaterialTheme {
                Box(Modifier.width(width).testTag(TOGGLES)) { RoomToggles(rooms, chosen, onToggle = {}) }
            }
        }
        val moved = (200..480 step 4).filter { at ->
            width = at.dp
            val heights = listOf(emptySet(), rooms.map { it.id }.toSet()).map {
                chosen = it
                waitForIdle()
                onNodeWithTag(TOGGLES).fetchSemanticsNode().size.height
            }
            heights.first() != heights.last()
        }

        assertEquals(emptyList(), moved, "choosing rooms rewraps the toggles at these widths")
    }

    @Test
    fun anUnnamedRoomChipReadsAsTheDefaultRoomName() = runComposeUiTest {
        val rooms = listOf(
            RoomChoice(RoomId("a".encodeUtf8()), "", ready = true),
            RoomChoice(RoomId("b".encodeUtf8()), "   ", ready = true),
            RoomChoice(RoomId("c".encodeUtf8()), "Work", ready = true),
        )
        setContent { MaterialTheme { RoomToggles(rooms, chosen = emptySet(), onToggle = {}) } }

        assertEquals(2, onAllNodesWithText("Friends").fetchSemanticsNodes().size)
        onNodeWithText("Work").assertExists()
    }

    @Test
    fun anUnnamedRoomTitleReadsAsTheDefaultRoomName() = runComposeUiTest {
        setContent { MaterialTheme { RoomTitle("", expanded = false, onClick = {}) } }

        assertTrue(showsText("Friends"))
    }
}
