package app.fresence.ui.platform

import app.fresence.demo.DEMO_START
import app.fresence.demo.withSceneTiles
import app.fresence.model.AppModel
import app.fresence.model.MemberCard
import app.fresence.model.scene.TileSize
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.regularModel
import fresence.content.v1.Card
import fresence.content.v1.Incognito
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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

    @Test
    fun withoutAnAccountThereIsNothingToShowYet() {
        assertEquals(HomeTileView.Joining, model.copy(me = null).homeTile(commits, now))
    }
}
