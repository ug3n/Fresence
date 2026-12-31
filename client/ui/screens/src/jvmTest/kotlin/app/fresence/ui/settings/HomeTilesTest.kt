package app.fresence.ui.settings

import app.fresence.card.scene.sceneSpan
import app.fresence.demo.DEMO_START
import app.fresence.demo.withSceneTiles
import app.fresence.model.AppModel
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.LookValues
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookRows
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.regularModel
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneSizes
import fresence.content.v1.SceneTile
import fresence.content.v1.TileArt
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant
import fresence.content.v1.TileSize as ArtSize

class HomeTilesTest {
    private val now = DEMO_START
    private val model = regularModel(now).withSceneTiles(now)
    private val commits = "${Sample.anton.bytes.hex()}/commits"

    private fun AppModel.anton(change: MemberCard.() -> MemberCard): AppModel {
        val office = cards.getValue(Sample.office)
        return copy(cards = cards + (Sample.office to office + (Sample.anton to office.getValue(Sample.anton).change())))
    }

    private fun AppModel.withOwnTiles(incognito: Incognito? = null): AppModel {
        val me = checkNotNull(me)
        val drawn = cards.getValue(Sample.office).getValue(Sample.anton)
        val content = me.content.copy(main_card = Card(name = "Eva", layout = drawn.card.layout), room_cards = emptyMap(), incognito = incognito)
        val own = MemberCard(Card(), seq = 0, elements = mapOf(me.device to drawn.elements.getValue(Sample.antonPc)))
        return copy(me = me.copy(content = content), cards = cards.mapValues { (_, members) -> members + (me.account to own) })
    }

    @Test
    fun aTileOfAFriendIsOfferedWithItsOwnerRoomAndSize() {
        val tile = model.homeTiles(now).first { it.key == commits }

        assertEquals(Sample.office to Sample.anton, tile.room to tile.owner)
        assertEquals("Anton", tile.ownerName)
        assertEquals(TileSize(4, 2), tile.size)
    }

    @Test
    fun ownTilesComeFirstAndOnceForAllRooms() {
        val tiles = model.withOwnTiles().homeTiles(now)

        assertEquals(listOf("commits" to true, "gpu" to true, "commits" to false, "gpu" to false), tiles.map { it.tile to it.me })
    }

    @Test
    fun everyOfferedTileIsFoundAgainByItsKey() {
        val all = model.withOwnTiles()

        for (tile in all.homeTiles(now)) assertEquals(tile, assertIs<HomeTileView.Shown>(all.homeTile(tile.key, now)).tile)
    }

    @Test
    fun aTileTakenOffTheCardIsGone() {
        val taken = model.anton { copy(card = card.copy(layout = null)) }

        assertEquals(HomeTileView.Gone, taken.homeTile(commits, now))
        assertEquals(HomeTileView.Gone, model.homeTile("${Sample.anton.bytes.hex()}/other", now))
        assertEquals(HomeTileView.Gone, model.homeTile(null, now))
    }

    @Test
    fun aPersonWhoLeftTakesTheirTilesAlong() {
        val left = model.copy(rooms = model.rooms.filterNot { room -> room.members.any { it.account == Sample.anton } })

        assertEquals(HomeTileView.Gone, left.homeTile(commits, now))
    }

    @Test
    fun aCardNotReadYetIsWaitedForInsteadOfCalledGone() {
        assertEquals(HomeTileView.Waiting, model.anton { copy(elements = emptyMap()) }.homeTile(commits, now))
        assertEquals(HomeTileView.Waiting, model.anton { MemberCard(Card(), seq, emptyMap(), sealed = true) }.homeTile(commits, now))
    }

    @Test
    fun incognitoHidesTheTileOfAFriendAndOnesOwn() {
        val own = "${Sample.me.bytes.hex()}/commits"

        assertEquals(HomeTileView.Incognito, model.anton { copy(card = card.copy(incognito = Incognito())) }.homeTile(commits, now))
        assertEquals(HomeTileView.Incognito, model.withOwnTiles(Incognito()).homeTile(own, now))
    }

    private val charge = "${Sample.anton.bytes.hex()}/charge"
    private val square = SceneDrawing(cols = 2, rows = 2, scene = Scene(version = 1, width = sceneSpan(2), height = sceneSpan(2)))
    private val wide = SceneDrawing(cols = 4, rows = 2, scene = Scene(version = 1, width = sceneSpan(4), height = sceneSpan(2)))

    /** Anton's battery tile at 2x2 with a look, whose drawings named in [behind] differ from the charge for too long. */
    private fun withLook(vararg behind: SceneDrawing): AppModel = model.anton {
        val pc = Sample.antonPc
        val ref = ElementRef(element = "tile_charge", device = pc.bytes)
        val tile = Widget(battery = BatteryTile(devices = listOf(pc.bytes)), drawn = SceneTile(ref = ref), place = Place(cols = 2, rows = 2))
        val reading = Element(id = "battery", observed_at = now.toJavaInstant(), valid_for = 1.hours.toJavaDuration(), battery = Battery(level = 0.5f))
        val rows = checkNotNull(lookRows(checkNotNull(tile.lookRefs), now) { reading })
        val drawings = listOf(square, wide).map { if (it in behind) it.copy(look = rows.copy(values = rows.values + 1)) else it.copy(look = rows) }
        val drawn = Element(id = ref.element, observed_at = now.toJavaInstant(), scene = SceneSizes(drawings))
        copy(
            card = card.copy(layout = Layout(detail = listOf(tile))),
            elements = elements + (pc to listOf(reading, drawn).associateBy { ElementId(it.id) }),
            behind = setOf(LookValues(pc, ElementId(ref.element), rows.values + 1)),
        )
    }

    private fun AppModel.chargeDrawing() = assertIs<HomeTileView.Shown>(homeTile(charge, now)).tile.drawing

    @Test
    fun aLookIsOfferedInItsSizesWithNoTaps() {
        assertEquals(listOf(charge), withLook().homeTiles(now).filter { it.owner == Sample.anton }.map { it.key })
        assertEquals(
            HomeTileDrawing.Drawn(checkNotNull(square.scene), listOfNotNull(square.scene, wide.scene), takesTaps = false),
            withLook().chargeDrawing(),
        )
    }

    @Test
    fun aSizeThatIsBehindIsLeftOut() {
        assertEquals(listOf(square.scene), assertIs<HomeTileDrawing.Drawn>(withLook(wide).chargeDrawing()).scenes)
    }

    @Test
    fun theWidgetTurnsPlainTogetherWithTheCard() {
        val plain = assertIs<HomeTileDrawing.Builtin>(withLook(square).chargeDrawing())

        assertEquals(0.5f, plain.view.batteries.single().element?.element?.battery?.level)
    }

    @Test
    fun aTileCarriesTheCanvasArtOfItsSize() {
        val plain = model.homeTiles(now).first { it.key == commits }
        val art = TileArt(sizes = listOf(ArtSize()))
        val canvases = mapOf(CanvasSlot("commits", plain.size, plain.room, plain.owner) to art)

        val drawing = assertIs<HomeTileDrawing.Drawn>(model.homeTiles(now, canvases).first { it.key == commits }.drawing)

        assertEquals(art, drawing.art[drawing.scene])
    }

    @Test
    fun withoutAnAccountThereIsNothingToShowYet() {
        assertEquals(HomeTileView.Joining, model.copy(me = null).homeTile(commits, now))
    }
}
