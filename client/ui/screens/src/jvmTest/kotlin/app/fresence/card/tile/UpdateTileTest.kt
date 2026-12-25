package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Element
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val LONG_TITLE = "Second song with a rather long title that does not fit one line"

@OptIn(ExperimentalTestApi::class)
class UpdateTileTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val newTile = tile(WidgetKind.UNKNOWN, Place(col = 0, row = 0, cols = 1, rows = 1))
    private val newForm = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 2, rows = 1), form = Form.FORM_UNSPECIFIED, source = "cpu")
    private val cpu = elements { fraction("cpu", "23%", 0.23) }

    private fun ComposeUiTest.show(widget: Widget, update: AgentUpdate?, state: Map<String, Element> = emptyMap()) = setContent {
        TileTime(now, LocalAppUpdate provides update) {
            MaterialTheme { CardGrid(listOf(widget).views(state), GridKind.DETAIL, null, null) }
        }
    }

    @Test
    fun aTileOfAnUnknownKindWithoutFallbackDrawsNothing() = runComposeUiTest {
        show(newTile, AgentUpdate(running = false) {})
        onNodeWithText("Update").assertDoesNotExist()
        onNodeWithText("Update the app").assertDoesNotExist()
    }

    @Test
    fun aNewFormKeepsTheFallbackAndTheBadgeStartsTheUpdate() = runComposeUiTest {
        var started = 0
        show(newForm, AgentUpdate(running = false) { started++ }, cpu)
        onNodeWithText("23%").assertIsDisplayed()
        onNodeWithContentDescription("Update the app").assertHasClickAction().performClick()
        assertEquals(1, started)
    }

    @Test
    fun aLongPlayerTitleEndsBeforeTheNewerFormBadge() = runComposeUiTest {
        val player = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 4, rows = 1), form = Form.FORM_UNSPECIFIED)
        val views = listOf(player).views(elements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = LONG_TITLE, artist = "Artist")) })
        setContent {
            TileTime(now) { MaterialTheme { CardGrid(views, GridKind.DETAIL, null, null, Modifier.width(336.dp)) } }
        }
        waitForIdle()
        val title = onNodeWithText(LONG_TITLE).fetchSemanticsNode().boundsInRoot
        val badge = onNodeWithContentDescription("Update the app").fetchSemanticsNode().boundsInRoot
        assertTrue(title.right <= badge.left, "the title ends at ${title.right}, the badge starts at ${badge.left}")
    }

    @Test
    fun aKnownFormHasNoBadge() = runComposeUiTest {
        show(newForm.copy(forms = listOf(Form.FORM_RING)), AgentUpdate(running = false) {}, cpu)
        onNodeWithContentDescription("Update the app").assertDoesNotExist()
    }

    @Test
    fun aSavedBarTileShowsTheValueWithoutTheUpdateBadge() = runComposeUiTest {
        show(newForm.copy(forms = listOf(Form.FORM_BAR)), AgentUpdate(running = false) {}, cpu)
        onNodeWithText("23%").assertIsDisplayed()
        onNodeWithContentDescription("Update the app").assertDoesNotExist()
    }
}
