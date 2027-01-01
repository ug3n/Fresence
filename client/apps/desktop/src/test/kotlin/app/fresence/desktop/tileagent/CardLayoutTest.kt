package app.fresence.desktop.tileagent

import app.fresence.model.customTiles
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun own(name: String, col: Int, row: Int, cols: Int, rows: Int) = """{"kind":"own","id":"$name","col":$col,"row":$row,"cols":$cols,"rows":$rows}"""

private fun read(row: List<String>, detail: List<String>, makeup: CardMakeup = CardMakeup.MIX) =
    cardLayout(Json.parseToJsonElement("""{"plan":"one story","row":$row,"detail":$detail}""").jsonObject, "c1", makeup)

private val clock = """{"kind":"clock","col":0,"row":0,"cols":1,"rows":1}"""

class CardLayoutTest {
    @Test
    fun aGoodCardHasNothingToSayAndItsOwnTilesAreOfTheCard() {
        val card = read(listOf(clock), listOf(own("main", 0, 0, 4, 2), own("side", 0, 2, 2, 2)))
        assertEquals(emptyList(), card.faults)
        assertEquals(emptyList(), card.notes)
        assertEquals(setOf("c1-main", "c1-side"), card.layout.customTiles)
        assertEquals(mapOf("c1-main" to TileSize(4, 2), "c1-side" to TileSize(2, 2)), card.custom)
    }

    @Test
    fun aCardThatCannotBeShownNamesTheTileAndWhatIsWrong() {
        val card = read(
            emptyList(),
            listOf(own("main", 0, 0, 2, 2), own("over", 1, 1, 2, 2), own("out", 3, 3, 2, 1), own("main", 0, 3, 1, 1)),
        )
        val said = card.faults.joinToString("\n")
        assertTrue("the row is empty" in said, said)
        assertTrue("over 2x2 at 1,1 overlaps main" in said, said)
        assertTrue("out 2x1 at 3,3 goes out of the 4x4 grid" in said, said)
        assertTrue("main stands on the card more than once" in said, said)
    }

    @Test
    fun aHoleOfAWholeRowIsAFault() {
        val card = read(listOf(clock), listOf(own("main", 0, 0, 4, 2), own("low", 0, 3, 4, 1)))
        assertEquals(listOf("detail: row 2 is empty"), card.faults)
    }

    @Test
    fun anAllOwnCardTakesNoBuiltInTile() {
        val card = read(listOf(clock), listOf(own("main", 0, 0, 4, 2)), CardMakeup.OWN)
        assertEquals(listOf("clock is built in, this card has own tiles only"), card.faults)
        assertEquals(listOf("1 own tiles, this card wants at least 4"), card.notes)
    }

    @Test
    fun anUnknownKindFormOrSizeIsRefused() {
        val card = read(
            listOf(clock),
            listOf(
                """{"kind":"horoscope","col":0,"row":0,"cols":1,"rows":1}""",
                """{"kind":"weather","form":"hologram","col":1,"row":0,"cols":1,"rows":1}""",
                """{"kind":"air","col":0,"row":1,"cols":4,"rows":4}""",
            ),
        )
        val said = card.faults.joinToString("\n")
        assertTrue("there is no kind `horoscope`" in said, said)
        assertTrue("weather has no form `hologram`" in said, said)
        assertTrue("air is not made in 4x4, only in" in said, said)
    }

    @Test
    fun aCardPutAgainKeepsTheLookOfABuiltInTileWhileItsProgramIsInTheCard() {
        val put = read(listOf(clock), listOf(own("main", 0, 0, 4, 2))).layout
        val look = SceneTile(ref = ElementRef(element = TILE_PREFIX + "dial"))
        val saved = SavedCard(layout = put.copy(row = put.row.map { it.copy(drawn = look) }), tiles = mapOf("dial" to TileProgram(code = "dial")))

        assertEquals(saved.layout, put.keepingLooks(saved))
        assertEquals(saved.layout, put.keepingLooks(saved.copy(tiles = emptyMap(), custom_tiles = mapOf("dial" to CustomTile(name = "Dial")))))
        assertEquals(put, put.keepingLooks(saved.copy(tiles = emptyMap())))
        assertEquals(put, put.keepingLooks(null))
        assertEquals("material@1", put.keepingLooks(saved.copy(layout = put.copy(style = "material@1"))).style)
    }

    @Test
    fun everyKindIsOfferedWithASize() {
        builtinKinds().lines().forEach { assertTrue(Regex("""\dx\d""").containsMatchIn(it), it) }
    }
}
