package app.fresence.desktop.tileagent

import app.fresence.model.AppModel
import app.fresence.model.scene.CardMakeup
import app.fresence.ui.model.cardOnShow
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import javax.imageio.ImageIO
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import fresence.content.v1.ElementRef as Ref

private const val LAYOUT = "Layout, as card_put takes it:\n"

private val BUILTINS = """{"row":[{"kind":"clock","col":0,"row":0,"cols":1,"rows":1}],
    "detail":[{"kind":"weather","col":0,"row":0,"cols":2,"rows":2},{"kind":"text","col":2,"row":0,"cols":2,"rows":1,"text":"Back at six"}]}"""

internal class TileAgentCardLookTest : ServedAgent() {
    private var model: AppModel = sampleModel(Clock.System.now())
    private val tools by lazy { TileAgentTools(bench, log, offscreenPainter, { model }) }

    @BeforeTest
    fun ask() {
        connect()
        runBlocking { bench.cards.ask("c1", "tea", CardMakeup.MIX) }
        show(builtins())
    }

    private fun builtins(): Layout = cardLayout(Json.parseToJsonElement(BUILTINS).jsonObject, "c1", CardMakeup.MIX).layout

    private fun show(layout: Layout) {
        val me = model.me!!
        model = model.copy(me = me.copy(content = me.content.copy(main_card = me.content.main_card!!.copy(layout = layout))))
    }

    private fun look(run: RunPass? = null) = runBlocking { tools.call(CARD_LOOK_TOOL, Json.parseToJsonElement("{}").jsonObject, "first", run)!! }

    @Test
    fun theLayoutOfTheCardOnShowIsTakenByCardPut() {
        val line = look().text.substringAfter(LAYOUT).lineSequence().first()

        val put = """{"id":"c1","name":"Tea","plan":"p",${line.removePrefix("{")}"""
        val again = call("card_put", put, listOf("Mcp-Session-Id: first")).answer()

        assertTrue("Stored card c1" in again.text, again.text)
        assertEquals(builtins(), account.value!!.saved_cards.getValue("c1").layout)
    }

    @Test
    fun photosAndClipsArePlaceholders() {
        show(
            Layout(
                detail = listOf(
                    Widget(photos = PhotosTile(), place = Place(col = 0, row = 0, cols = 2, rows = 2)),
                ),
            ),
        )

        val seen = look()

        assertTrue("- photos, 2x2 at 0,0 in detail" in seen.text, seen.text)
        assertEquals(emptyList(), cardOnShow(model, Clock.System.now())!!.card.posts)
        assertNotNull(seen.image)
    }

    @Test
    fun incognitoLeavesNoValueInTheTextOrThePicture() {
        val me = model.me!!
        model = model.copy(me = me.copy(content = me.content.copy(incognito = Incognito(note = "away"))))

        val seen = look()
        val card = cardOnShow(model, Clock.System.now())!!.card

        assertTrue("Incognito is on" in seen.text, seen.text)
        assertNotNull(card.sealed)
        assertEquals(emptyList(), card.row + card.detail)
    }

    @Test
    fun anEmptyCardIsSaidToBeEmpty() {
        show(Layout())

        val seen = look()

        assertTrue("empty" in seen.text, seen.text)
        assertNull(seen.image)
    }

    @Test
    fun aRunStartedByTheAppMayLookAtTheCard() {
        val run = RunPass(runBlocking { bench.take("c1", "first")!! }, "secret", scope)

        val seen = look(run)

        assertTrue(!seen.failed && LAYOUT in seen.text, seen.text)
    }

    @Test
    fun nothingOfAFriendsCardIsInTheAnswer() {
        val own = Widget(scene = SceneTile(ref = Ref(element = "tile_pet")), place = Place(col = 0, row = 2, cols = 2, rows = 2))
        show(builtins().let { it.copy(detail = it.detail + own) })

        val seen = look()

        val friends = model.cards.getValue(Sample.friends).filterKeys { it != model.me!!.account }.values.map { it.card.name }
        assertTrue(friends.isNotEmpty() && friends.none { it in seen.text }, seen.text)
        assertTrue("own tile pet, drawn with friends' names" in seen.text, seen.text)
        assertEquals(model.me!!.account, cardOnShow(model, Clock.System.now())!!.account)
    }

    @Test
    fun theCardIsPicturedInBothThemes() {
        model = sampleModel(Clock.System.now())

        val picture = assertNotNull(look().image)

        assertEquals(tileSchemes.size * 588, ImageIO.read(picture.inputStream()).width)
    }
}
