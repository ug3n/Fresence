package app.fresence.ui.editor

import app.fresence.card.resources.tile_unrecognized
import app.fresence.card.resources.type_computer
import app.fresence.card.sky.symbol
import app.fresence.card.tile.UNRECOGNIZED_SYMBOL
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.label
import app.fresence.card.tile.symbol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import app.fresence.card.resources.Res as CardRes

class KindLabelsTest {
    @Test
    fun aComputerTileSheetIsTitledComputerNotUpdateTheApp() {
        assertNotEquals(CardRes.string.tile_unrecognized, WidgetKind.COMPUTER.galleryLabel)
        assertEquals(CardRes.string.type_computer, WidgetKind.COMPUTER.galleryLabel)
    }

    @Test
    fun noKnownTileKindIsTitledUpdateTheApp() {
        val known = WidgetKind.entries - WidgetKind.UNKNOWN
        known.forEach { kind ->
            assertNotEquals(CardRes.string.tile_unrecognized, kind.label, "$kind label")
            assertNotEquals(CardRes.string.tile_unrecognized, kind.galleryLabel, "$kind gallery label")
            assertNotEquals(UNRECOGNIZED_SYMBOL, kind.symbol, "$kind symbol")
        }
    }

    @Test
    fun anUnknownTileKindIsTheOnlyOneTitledUpdateTheApp() {
        assertEquals(CardRes.string.tile_unrecognized, WidgetKind.UNKNOWN.label)
        assertEquals(UNRECOGNIZED_SYMBOL, WidgetKind.UNKNOWN.symbol)
    }

    @Test
    fun aComputerTileHasItsOwnSymbolNotTheUpdateOne() {
        assertNotEquals(UNRECOGNIZED_SYMBOL, WidgetKind.COMPUTER.symbol)
    }
}
