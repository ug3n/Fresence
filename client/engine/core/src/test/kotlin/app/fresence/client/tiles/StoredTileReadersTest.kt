package app.fresence.client.tiles

import app.fresence.model.AccountContent
import app.fresence.model.StoredTile
import app.fresence.model.toWire
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.TileVersion
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

private const val CUPS = "tile({ name: 'Cups', sample: {}, render: () => ({ nodes: [] }) });"

class StoredTileReadersTest {
    private val cups: CustomTile = assertIs<StoredTile.New>(TileProgram(name = "Cups", code = CUPS).packed()).tile

    @Test
    fun aSavedCardDrawsItsTilesOfTheNewApi() = runTest {
        val held = Workbench(this)
        val widget = Widget(id = "w", place = Place(cols = 1, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_cups")))
        val card = SavedCard(name = "Tea", layout = Layout(detail = listOf(widget)), custom_tiles = mapOf("cups" to cups))
        held.account.value = AccountContent(saved_cards = mapOf("c1" to card))
        val cards = OwnCards(held.env, held.account, held.bench.cards) { }

        assertEquals(setOf("cups"), cards.cardDrawings("c1").first().keys)
    }

    @Test
    fun aWishWhoseTileHasAVersionOfTheNewApiIsNoLongerInWork() {
        val now = Instant.fromEpochSeconds(1_800_000_000)
        val asked = AccountContent(tile_wishes = mapOf("cups" to TileWish(text = "count my cups", made_at = now.toWire())))
        assertNotNull(asked.wishInWork("cups", now, emptySet()))

        val made = asked.copy(tile_versions = mapOf("cups/00" to TileVersion(tile = cups, number = 1, put_at = now.toWire())))
        assertNull(made.wishInWork("cups", now, emptySet()))
    }
}
