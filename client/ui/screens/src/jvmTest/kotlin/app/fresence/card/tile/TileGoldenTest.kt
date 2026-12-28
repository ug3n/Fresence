package app.fresence.card.tile

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TileGoldenTest {
    private fun measure() = MeasureFact(
        fits = true,
        lines = 2,
        sizeSp = 14.5f,
        weight = 500,
        letterSpacing = 0.1.sp,
        features = "tnum",
        lineHeight = 18.sp,
        align = 1,
        maxLines = 2,
        softWrap = true,
        constraints = Constraints(0, 120, 0, 60),
        plainText = true,
        shape = StyleShape(1, 2, 0, 0),
        flex = FlexAxes(80f, 800f, 100f),
    )

    private fun tile(
        name: String,
        text: String = "Playing",
        width: Float = 120f,
        numeral: Boolean = false,
        shift: Float = 0f,
        top: Float = 0f,
        sp: Float = 14.5f,
    ) = TileFact(
        name = name,
        bounds = Rect(0f, top, width, 60f + top),
        box = Rect(0f, top, width, 60f + top),
        shown = setOf("title", "value"),
        texts = listOf(
            TextFact(
                slot = "title",
                text = text,
                bounds = Rect(4f + shift, 4f + top, 100f + shift, 20f + top),
                box = Rect(4f, 4f + top, 110f, 24f + shift + top),
                sp = sp,
                cutTag = false,
                numeral = numeral,
                measure = measure(),
            ),
        ),
    )

    private fun tiles(count: Int, text: String = "Playing") = (1..count).map { tile("tile $it", text) }

    private fun reject(verdict: GoldenVerdict) = assertIs<GoldenVerdict.Reject>(verdict).message

    @Test
    fun aGoldenWithOnlyItsKeyMovedKeepsWithoutWriting() {
        assertEquals(GoldenVerdict.Keep, TileGolden.verdict("Rig", tiles(3), tiles(3), record = false))
    }

    @Test
    fun aKeyOnlyMoveKeepsEvenWhenRecordingIsOn() {
        assertEquals(GoldenVerdict.Keep, TileGolden.verdict("Rig", tiles(3), tiles(3), record = true))
    }

    @Test
    fun aStoredGoldenReadBackFromItsFileEqualsTheFactsItWasWrittenFrom() {
        val written = tiles(3).plus(tile("a\ttab\nline \\ slash", text = "a\tb\\c"))
        val stored = TileGolden.parse(TileGolden.render("old-key", written).lines().filter { it.isNotEmpty() })
        assertEquals(emptyList(), TileGolden.changedTiles(stored.tiles, written))
    }

    @Test
    fun aGoldenRewrittenUnderANewKeyChangesNothingButItsKeyLine() {
        val written = tiles(3).plus(tile("a\ttab\nline \\ slash", text = "a\tb\\c"))
        val old = TileGolden.render("old-key", written)
        val rewritten = TileGolden.render("new-key", TileGolden.parse(old.lines().filter { it.isNotEmpty() }).tiles)
        assertEquals(old.lines().drop(1), rewritten.lines().drop(1))
        assertEquals("key\tnew-key", rewritten.lines().first())
    }

    @Test
    fun aChangedFactIsRejectedAndNamesItsTile() {
        val fresh = tiles(3).map { if (it.name == "tile 2") tile("tile 2", width = 125f) else it }
        val message = reject(TileGolden.verdict("Rig", tiles(3), fresh, record = false))
        assertTrue("differs in 1 tiles" in message, message)
        assertTrue("  tile 2\n" in message, message)
        assertTrue("tile 1" !in message && "tile 3" !in message, message)
        assertTrue("FRESENCE_RECORD_TILEFIT=1" in message && "Rig.tsv.gz" in message, message)
    }

    @Test
    fun aOnePixelRoundingShiftOfARecordedTextOnAnotherHostKeeps() {
        val fresh = listOf(tile("tile 1", shift = 1f))
        assertEquals(GoldenVerdict.Keep, TileGolden.verdict("Rig", listOf(tile("tile 1")), fresh, record = false))
    }

    @Test
    fun aTileFurtherDownTheColumnOnAnotherHostKeeps() {
        val fresh = listOf(tile("tile 1", top = 3f))
        assertEquals(GoldenVerdict.Keep, TileGolden.verdict("Rig", listOf(tile("tile 1")), fresh, record = false))
    }

    @Test
    fun aTwoPixelShiftOfARecordedTextIsRejected() {
        val message = reject(TileGolden.verdict("Rig", listOf(tile("tile 1")), listOf(tile("tile 1", shift = 2f)), record = false))
        assertTrue("  tile 1\n" in message, message)
        assertTrue("first difference in tile 1:\n  golden: X" in message, message)
    }

    @Test
    fun aTextOfAFallbackFontWithOtherBoundsOnAnotherHostKeeps() {
        val stored = listOf(tile("tile 1", text = "0 из 256 ГБ", numeral = true))
        val fresh = listOf(tile("tile 1", text = "0 ГБ", numeral = true, shift = 3f))
        assertEquals(GoldenVerdict.Keep, TileGolden.verdict("Rig", stored, fresh, record = false))
    }

    @Test
    fun aChangedTextOfOneTileIsRejected() {
        val message = reject(TileGolden.verdict("Rig", tiles(2), tiles(2).map { tile(it.name, text = "Paused") }, record = false))
        assertTrue("differs in 2 tiles" in message, message)
    }

    @Test
    fun anAddedAndARemovedTileAreBothNamed() {
        val message = reject(TileGolden.verdict("Rig", tiles(2), listOf(tile("tile 1"), tile("new tile")), record = false))
        assertTrue("  new tile\n" in message && "  tile 2\n" in message, message)
    }

    @Test
    fun moreThanTenChangedTilesAreCutWithACount() {
        val message = reject(TileGolden.verdict("Rig", tiles(25), tiles(25, text = "Paused"), record = false))
        assertTrue("differs in 25 tiles" in message, message)
        assertEquals(10, message.lines().count { it.startsWith("  tile ") }, message)
        assertTrue("and 15 more" in message, message)
    }

    @Test
    fun aChangeIsRecordedOnlyWhenRecordingIsOn() {
        val fresh = tiles(2, text = "Paused")
        assertEquals(GoldenVerdict.Record, TileGolden.verdict("Rig", tiles(2), fresh, record = true))
        assertIs<GoldenVerdict.Reject>(TileGolden.verdict("Rig", tiles(2), fresh, record = false))
    }

    @Test
    fun aMissingGoldenIsRejectedUnlessRecording() {
        assertTrue("no golden for Rig" in reject(TileGolden.verdict("Rig", null, tiles(2), record = false)))
        assertEquals(GoldenVerdict.Record, TileGolden.verdict("Rig", null, tiles(2), record = true))
    }

    @Test
    fun aSizeChosenWithAHostFontIsNoSlotDifferenceOnAnotherHost() {
        fun dial(text: String, sp: Float) = listOf(tile("dial", text, numeral = true, sp = sp))
        assertEquals(emptyList(), slotDifferences(dial("0 из 256 ГБ", 8.5f), dial("0 из 256 ГБ", 8.8f)))
        assertEquals(1, slotDifferences(dial("0 of 256 GB", 8.5f), dial("0 of 256 GB", 8.8f)).size)
    }

    @Test
    fun aRussianAppNameIsSetInABundledFontThatHasItsLetters() {
        val names = TileGolden.names().filter { "Russian" in it }.flatMap { name -> TileGolden.read(name)!!.tiles }
            .filter { it.name.startsWith("measure/app/") }.flatMap { it.texts }
        assertTrue(names.any { it.text == "Ничего не открыто" })
        val inHostFont = names.filter { text -> text.text.any { it in 'а'..'я' } && text.measure?.let { fitsBundledFont(it, text.text) } == false }
        assertEquals(emptyList(), inHostFont.map { it.text }.distinct())
    }
}
