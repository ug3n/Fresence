package app.fresence.desktop

import app.fresence.card.tile.kind
import app.fresence.card.tile.source
import app.fresence.desktop.audit.AuditTile
import app.fresence.desktop.audit.AuditTiles
import app.fresence.desktop.audit.TilesWithKnownCuts
import app.fresence.ui.editor.offers
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val TileLooks = System.getProperty("fresence.notes")?.let { File(it, "slopdocs/tile-looks.md") }

private fun listed(section: String): Set<String> = TileLooks!!.readText().substringAfter("\n## $section\n").substringBefore("\n## ").lines()
    .mapNotNull { Regex("""^- `([a-z0-9-]+)`""").find(it)?.groupValues?.get(1) }.toSet()

private val AuditTile.offered get() = sizes.any { offers(widget.kind, widget.forms.firstOrNull(), widget.source, it) }

class TileLooksTest {
    private val tiles = AuditTiles + TilesWithKnownCuts

    @BeforeTest
    fun skipWithoutTheList() = assumeTrue("no tile-looks list beside this checkout", TileLooks?.exists() == true)

    @Test
    fun looksWaitingForRedesignAreTheOnesTheEditorDoesNotOffer() {
        assertEquals(tiles.filterNot { it.offered }.map { it.name }.toSet(), listed("Redesign"))
    }

    @Test
    fun everyListedLookHasATileSheet() {
        val names = tiles.map { it.name }.toSet()
        assertEquals(emptySet(), (listed("Approved") + listed("Redesign")) - names)
        assertEquals(emptySet(), listed("Approved") intersect listed("Redesign"))
    }
}
