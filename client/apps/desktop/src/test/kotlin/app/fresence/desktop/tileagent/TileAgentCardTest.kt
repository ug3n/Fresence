package app.fresence.desktop.tileagent

import app.fresence.client.tiles.TileGuide
import app.fresence.model.scene.CardMakeup
import app.fresence.model.tileVersions
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import okio.DeflaterSink
import okio.buffer
import java.util.zip.Deflater
import javax.imageio.ImageIO
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val LAYOUT_HEAD = "Layout, as card_put takes it:\n"
private val MAIN = """{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2}"""

internal class TileAgentCardTest : ServedAgent() {
    private val session = listOf("Mcp-Session-Id: first")
    private val code = JsonPrimitive(OLD_DRAWS).toString()

    @BeforeTest
    fun ask() {
        connect()
        runBlocking { bench.cards.ask("c1", "tea", CardMakeup.MIX) }
    }

    private fun answer(tool: String, arguments: String) = call(tool, arguments, session).answer()

    private fun putMain() = answer("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code}""")

    private fun putCard(row: String, vararg detail: String) =
        answer("card_put", """{"id":"c1","name":"Tea","plan":"cups","row":[$row],"detail":[${detail.joinToString()}]}""").text

    /** A built-in tile in the last of the forms that stands one row high, so it is not the one taken by default. */
    private fun otherClock(): String {
        val forms = builtinKinds().lines().first { it.startsWith("- `clock`") }.substringAfter(". ").split("; ")
        assertTrue(forms.size > 1, forms.toString())
        val (form, size) = forms.drop(1).firstNotNullOf { Regex("`(\\w+)`.*?(\\dx1)").find(it) }.destructured
        val (cols, rows) = size.split("x")
        return """{"kind":"clock","form":"$form","col":0,"row":0,"cols":$cols,"rows":$rows}"""
    }

    @Test
    fun theGuideOfACardNamesItsIdAndTheKindsOnOffer() {
        val guide = answer("card_guide", """{"id":"c1"}""").text

        assertTrue("This card is `c1`" in guide, guide)
        assertTrue(builtinKinds() in guide, guide)
        assertTrue("No card `zz`" in answer("card_guide", """{"id":"zz"}""").text)
    }

    @Test
    fun aTilePutIntoACardIsDrawnAndKeptWithTheCardOnly() {
        val put = putMain()

        assertTrue("Put tile c1-main for card c1, 4x2" in put.text, put.text)
        assertNotNull(put.png)
        assertEquals(emptyList(), account.value!!.tileVersions("c1-main"))
        val listed = answer("tile_list", """{"id":"c1"}""").text
        assertTrue("Put and not stored in the card yet: c1-main 4x2" in listed, listed)
    }

    @Test
    fun theShellLineOfACardTileRunsBeforeTheCardIsOffered() {
        allows = true
        val source = JsonPrimitive("source({ shell: 'cups-today', read: printed => ({ cups: +printed }) });")

        val put = answer("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code,"source":$source}""")

        assertTrue("""reads its output as {"cups":5}""" in put.text, put.text)
    }

    @Test
    fun theAgentIsToldAboutEveryLineTheUserDidNotAllow() {
        val source = JsonPrimitive("source({ needs: { gpu: { shell: 'gpu-load' }, fan: { shell: 'fan-speed' } } });")

        val put = answer("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code,"source":$source}""")

        for (line in listOf("gpu-load", "fan-speed")) assertTrue("The user did not allow the shell line `$line`" in put.text, put.text)
    }

    @Test
    fun theLayoutOfAStoredCardGoesBackIntoCardPutUnchanged() {
        putMain()
        val stored = putCard(otherClock(), MAIN)
        assertTrue("Stored card c1" in stored, stored)
        val layout = account.value!!.saved_cards.getValue("c1").layout

        val listed = answer("tile_list", """{"id":"c1"}""").text
        assertTrue("Put and not stored" !in listed, listed)
        val line = listed.substringAfter(LAYOUT_HEAD).lineSequence().first()
        val again = answer("card_put", """{"id":"c1",${line.removePrefix("{")}""").text

        assertTrue("Stored card c1" in again, again)
        assertEquals(layout, account.value!!.saved_cards.getValue("c1").layout)
        assertNotEquals(emptyList(), layout!!.row.single().forms)
    }

    @Test
    fun theAgentSetsTheStyleOfACardAndOnlyOneThereIs() {
        putMain()
        fun put(style: String) = answer("card_put", """{"id":"c1","name":"Tea"$style,"row":[${otherClock()}],"detail":[$MAIN]}""").text
        fun kept() = account.value!!.saved_cards["c1"]?.layout?.style

        val refused = put(""","style":"manga@9"""")
        assertTrue("there is no style `manga@9`; `style` is one of " in refused, refused)
        assertTrue("material@1" in TileGuide.styles, TileGuide.styles.toString())
        assertTrue(TileGuide.styles.all { it in refused }, refused)
        assertEquals(null, kept())

        put(""","style":"material@1"""")
        assertEquals("material@1", kept())
        put("")
        assertEquals("material@1", kept())
    }

    @Test
    fun theGuidesBringTheSamplePicturesOfTheStyleOfTheCard() {
        val drawn = TileGuide.samples("drawn@1").map { it.label to it.webp.toList() }
        assertEquals(2, drawn.size)
        assertEquals(emptyList(), answer("tile_guide", "{}").references)
        account.update { it!!.copy(main_card = Card(layout = Layout(style = "drawn@1"))) }
        assertEquals(drawn, answer("tile_guide", "{}").references)

        putMain()
        answer("card_put", """{"id":"c1","name":"Tea","style":"drawn@1","row":[${otherClock()}],"detail":[$MAIN]}""")
        assertEquals(drawn, answer("card_guide", """{"id":"c1"}""").references)

        val manga = TileGuide.samples("manga@1").map { it.label to it.webp.toList() }
        assertEquals(2, manga.size)
        answer("card_put", """{"id":"c1","name":"Tea","style":"manga@1","row":[${otherClock()}],"detail":[$MAIN]}""")
        assertEquals(manga, answer("card_guide", """{"id":"c1"}""").references)
    }

    @Test
    fun aRefusedCardLeavesItsReasonOnTheRequest() {
        val refused = putCard("", MAIN)

        assertTrue("Not stored" in refused, refused)
        val problem = account.value!!.tile_wishes.getValue("c1").problem
        assertTrue("the row is empty" in problem, problem)
        assertEquals(null, account.value!!.saved_cards["c1"])
    }

    @Test
    fun anAgentConnectedByHandNamesTheKindOfARequest() {
        runBlocking { bench.open.ask("r1", "tea", null, "My card", CardMakeup.MIX) }

        val wishes = answer("tile_wishes", "{}").text
        val early = listOf(answer("card_guide", """{"id":"r1"}"""), answer("tile_list", """{"id":"r1"}""")).map { it.text }
        val named = answer("request_kind", """{"id":"r1","kind":"card"}""").text
        val again = answer("request_kind", """{"id":"r1","kind":"tile"}""").text

        (early + wishes).forEach { assertTrue("request_kind with id r1" in it || "call request_kind" in it, it) }
        assertTrue("a new card r1" in named && "card_put with id r1" in named, named)
        assertTrue("named already" in again, again)
        assertTrue("This card is `r1`" in answer("card_guide", """{"id":"r1"}""").text)
    }

    private fun askAbout(tile: Widget) = runBlocking {
        bench.open.ask("r1", "bars", Layout(detail = listOf(Widget(id = "other"), tile)), "My card", CardMakeup.MIX, remakes = tile.id)
    }

    @Test
    fun aRemakeOfABatteryTileTellsItsSettingsAndRowsUntilItIsDone() {
        val rows = BatteryTile(devices = listOf("a", "b").map { it.encodeUtf8() }, accessories = listOf(ElementRef(element = "accessory:m:battery")))
        askAbout(Widget(id = "w", place = Place(cols = 2, rows = 2), label = "Power", color = Color.COLOR_TERTIARY, battery = rows))

        val open = answer("tile_wishes", "{}").text
        val named = answer("request_kind", """{"id":"r1","kind":"tile"}""").text
        val refused = answer("tile_put", """{"id":"r1","code":"tile("}""")
        val again = answer("tile_wishes", "{}").text

        assertEquals("true", refused.result.getValue("isError").toString(), refused.text)
        for (told in listOf(open, named, again)) {
            assertTrue("""{"kind":"battery","size":"2x2","label":"Power","color":"tertiary"}""" in told, told)
            assertTrue("""source({ look: "battery" })""" in told, told)
            assertEquals(3, told.split(""""level":""").size - 1, told)
        }
        assertTrue("request_kind with id r1 and kind tile." in open, open)
    }

    @Test
    fun aRemakeOfAComputerTileTellsTheRowsItShows() {
        askAbout(Widget(id = "w", place = Place(cols = 2, rows = 1), computer = ComputerTile(elements = listOf("cpu", "disk"))))

        val open = answer("tile_wishes", "{}").text

        assertTrue("""source({ look: "computer" })""" in open, open)
        assertEquals(listOf("cpu", "disk"), Regex(""""kind":"(\w+)","load":""").findAll(open).map { it.groupValues[1] }.toList(), open)
    }

    @Test
    fun aRemakeOfAKindWithNoLookIsToldToStandBesideItsTile() {
        askAbout(Widget(id = "w", place = Place(cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = "time_zone"))))

        val open = answer("tile_wishes", "{}").text

        assertTrue("""{"kind":"time_zone","size":"2x1"}""" in open && "stands beside it" in open, open)
        assertTrue("source({ look" !in open, open)
    }

    @Test
    fun aRemakeOfAStepsTileCarriesASampleOfItsOneReading() {
        askAbout(Widget(id = "w", place = Place(cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = "steps"))))

        val open = answer("tile_wishes", "{}").text

        assertTrue("""source({ look: "measure" })""" in open && "4200" in open, open)
    }

    @Test
    fun theIdOfACardTakesNoTileOfItsOwn() {
        val put = answer("tile_put", """{"id":"c1","code":$code}""")

        assertEquals("true", put.result.getValue("isError").toString(), put.text)
        assertEquals(emptyList(), account.value!!.tileVersions("c1"))
    }

    @Test
    fun anAgentAtWorkOnAWithdrawnCardIsToldItWasTakenBack() {
        answer("tile_wishes", "{}")
        runBlocking { bench.stop("c1") }

        val tile = putMain().text
        val card = putCard(otherClock(), MAIN)
        val next = answer("tile_wishes", """{"wait":true}""").text

        assertTrue("took back the request for card c1" in tile, tile)
        assertTrue("took back the request for card c1" in card, card)
        assertTrue("took back the request for c1." in next, next)
    }

    @Test
    fun aTileThatWasNeverPutRefusesTheCardByName() {
        val refused = putCard(otherClock(), MAIN)

        assertTrue("c1-main is on the card and was not put" in refused, refused)
        assertEquals(null, account.value!!.saved_cards["c1"])
    }

    @Test
    fun aSavedTileThatNoLongerDrawsRefusesTheCardByName() {
        putMain()
        putCard(otherClock(), MAIN)
        val saved = account.value!!.saved_cards.getValue("c1")
        val broken = saved.tiles.mapValues { it.value.copy(code = OLD_DRAWS.replace("render: () => (", "render: () => missing(")) }
        account.update { it!!.copy(saved_cards = mapOf("c1" to saved.copy(tiles = broken))) }

        val refused = putCard(otherClock(), MAIN)

        assertTrue("c1-main does not draw in 4x2" in refused, refused)
        assertEquals(broken, account.value!!.saved_cards.getValue("c1").tiles)
    }

    @Test
    fun tooMuchCodeOnACardIsRefusedWithTheLargestTileAndTheLimit() {
        val tiles = (0..4).map { index ->
            val padded = JsonPrimitive(OLD_DRAWS + "\n//" + "x".repeat(14_000 + index))
            answer("tile_put", """{"id":"t$index","card":"c1","size":"1x1","code":$padded}""")
            """{"kind":"own","id":"t$index","col":${index % 4},"row":${index / 4},"cols":1,"rows":1}"""
        }

        val refused = putCard(otherClock(), *tiles.toTypedArray())

        assertTrue("at most 65536; c1-t4 is the largest" in refused, refused)
        assertEquals(null, account.value!!.saved_cards["c1"])
    }

    @Test
    fun aNameOrPlanTooLongIsRefusedWithItsLimit() {
        putMain()

        val refused = answer(
            "card_put",
            """{"id":"c1","name":"${"n".repeat(41)}","plan":"${"p".repeat(2001)}","row":[${otherClock()}],"detail":[$MAIN]}""",
        ).text

        assertTrue("the `name` is 41 characters, at most 40" in refused, refused)
        assertTrue("the `plan` is 2001 characters, at most 2000" in refused, refused)
        assertEquals(null, account.value!!.saved_cards["c1"])
    }

    @Test
    fun aCorrectionWithoutAPlanKeepsTheSavedOne() {
        putMain()
        putCard(otherClock(), MAIN)
        time.advanceTimeBy(60_000)
        runBlocking { bench.cards.ask("c1", "bigger", CardMakeup.MIX) }
        answer("tile_wishes", "{}")

        val stored = answer("card_put", """{"id":"c1","row":[${otherClock()}],"detail":[$MAIN]}""").text

        assertTrue("Stored card c1" in stored, stored)
        assertTrue("there is no `plan`" !in stored, stored)
        assertEquals("cups", account.value!!.saved_cards.getValue("c1").plan)
    }

    @Test
    fun aStoredCardComesBackAsAPictureAndARefusedOneDoesNot() {
        putMain()

        val refused = answer("card_put", """{"id":"c1","name":"Tea","row":[],"detail":[$MAIN]}""")
        val stored = answer("card_put", """{"id":"c1","name":"Tea","row":[${otherClock()}],"detail":[$MAIN]}""")

        assertEquals(null, refused.png)
        val picture = assertNotNull(ImageIO.read(assertNotNull(stored.png, stored.text).inputStream()))
        assertEquals(tileSchemes.size * 588 to 990, picture.width to picture.height)
    }

    private fun put(id: String, size: String, code: String) = answer("tile_put", """{"id":"$id","card":"c1","size":"$size","code":${JsonPrimitive(code)}}""")

    private fun own(id: String, col: Int, row: Int) = """{"kind":"own","id":"$id","col":$col,"row":$row,"cols":1,"rows":1}"""

    @Test
    fun aStoredCardNotesItsFaintTextAndThatMoreThanOneTileMoves() {
        val moving = OLD_DRAWS.replace("sample: {},", "living: true, sample: {},")
        val faint = """{ k: "text", id: "load", text: "12", x: 16, y: 44, size: 20, fill: "#333333" }"""
        put("main", "4x2", moving.replace("nodes: []", "nodes: [$faint]"))

        val one = putCard(otherClock(), MAIN)
        put("side", "1x1", moving)
        val two = putCard(otherClock(), MAIN, own("side", 0, 2))

        assertTrue("move by themselves" !in one, one)
        assertTrue("c1-main, c1-side all move by themselves" in two, two)
        assertEquals(1, Regex("c1-main: text `load` is 1\\.\\d:1 on \\w+").findAll(two).count(), two)
    }

    @Test
    fun theCodeOfATileOfTheNewApiIsReadWithItsCardAndNamedOnceItIsNew() {
        putMain()
        putCard(otherClock(), MAIN)
        account.update { held ->
            val card = held!!.saved_cards.getValue("c1")
            val packed = Buffer().also { out -> DeflaterSink(out, Deflater(Deflater.BEST_COMPRESSION, true)).buffer().use { it.writeUtf8(OLD_DRAWS) } }
            val main = CustomTile(name = "Main", code = packed.readByteString())
            held.copy(saved_cards = mapOf("c1" to card.copy(tiles = emptyMap(), custom_tiles = mapOf("c1-main" to main))))
        }
        val listed = answer("tile_list", """{"id":"c1"}""").text
        assertTrue(listed.endsWith("$OLD_DRAWS\n\nNext: " + listed.substringAfterLast("Next: ")), listed)

        time.advanceTimeBy(60_000)
        runBlocking { bench.cards.ask("c1", "bigger", CardMakeup.MIX) }
        answer("tile_wishes", "{}")
        put("main", "4x2", "$OLD_DRAWS\n// again")
        val stored = putCard(otherClock(), MAIN)

        assertTrue("\n- new code: c1-main\n" in stored, stored)
    }

    @Test
    fun theAnswerToACorrectionListsWhatChangedAgainstTheCardBefore() {
        putMain()
        put("side", "1x1", OLD_DRAWS)
        val first = putCard(otherClock(), MAIN, own("side", 0, 2))
        assertTrue("Against the card before" !in first, first)
        time.advanceTimeBy(60_000)
        runBlocking { bench.cards.ask("c1", "bigger", CardMakeup.MIX) }
        answer("tile_wishes", "{}")

        put("main", "4x2", "$OLD_DRAWS\n// again")
        put("extra", "1x1", OLD_DRAWS)
        val moved = """{"kind":"own","id":"main","col":0,"row":1,"cols":4,"rows":2}"""
        val stored = putCard(otherClock(), moved, own("extra", 0, 0))

        val changes = "Against the card before:\n- added: c1-extra\n- removed: c1-side\n- moved: c1-main\n- new code: c1-main\n"
        assertTrue(changes in stored, stored)
    }
}
