package app.fresence.ui.editor

import androidx.compose.ui.unit.dp
import app.fresence.model.scene.TileWishView
import app.fresence.ui.editor.shell.PanelPlaces
import app.fresence.ui.editor.shell.PanelTab
import app.fresence.ui.editor.shell.PanelView
import app.fresence.ui.editor.shell.panelView
import app.fresence.ui.factory.AskKind
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskRequest
import app.fresence.ui.factory.AskedTile
import app.fresence.ui.platform.layoutClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

class ZonesPanelTest {
    @Test
    fun aComputerHasTwoZonesAsSoonAsItIsDesktopAndAPhoneOnlyWhenWide() {
        assertFalse(hasTwoZones(layoutClass(computer = true, 839.dp), 839.dp))
        assertTrue(hasTwoZones(layoutClass(computer = true, 840.dp), 840.dp))
        assertFalse(hasTwoZones(layoutClass(computer = false, 1199.dp), 1199.dp))
        assertTrue(hasTwoZones(layoutClass(computer = false, 1200.dp), 1200.dp))
    }

    @Test
    fun aSelectedTileShowsItsSettingsOverWhicheverTabWasOpen() {
        for (tab in PanelTab.entries) assertEquals(PanelView.Tile("clock"), panelView("clock", tab))
    }

    @Test
    fun theRequestTheFieldShowsAtWorkIsNotAlsoAnEmptyTileInYours() {
        val wish = TileWishView.Waiting("a clock", Instant.fromEpochSeconds(1))
        val asked = listOf(AskedTile("shown", wish), AskedTile("queued", wish))
        val inWork = AskMiddle.InWork(AskRequest("shown", AskKind.TILE, wish))

        assertEquals(listOf("queued"), asked.besides(inWork).map { it.tile })
        assertEquals(listOf("shown", "queued"), asked.besides(AskMiddle.Own).map { it.tile })
    }

    @Test
    fun theTileBeingDrawnKeepsItsCellInYours() {
        val wish = TileWishView.Working("a clock")
        val asked = listOf(AskedTile("shown", wish, drawing = true))

        assertEquals(listOf("shown"), asked.besides(AskMiddle.InWork(AskRequest("shown", AskKind.TILE, wish))).map { it.tile })
    }

    @Test
    fun closingTheTileReturnsToTheTabThatWasOpen() {
        for (tab in PanelTab.entries) assertEquals(PanelView.Tab(tab), panelView(null, tab))
    }

    @Test
    fun aTabComesBackWhereItWasScrolledAndATileOpensAtItsTop() {
        val places = PanelPlaces()
        val tiles = PanelView.Tab(PanelTab.TILES)
        val clock = PanelView.Tile("clock")

        assertSame(places.list(tiles, null), places.list(tiles, null))
        assertNotSame(places.list(tiles, null), places.list(PanelView.Tab(PanelTab.SETS), null))
        assertNotSame(places.list(clock, null), places.list(clock, null))
    }
}
