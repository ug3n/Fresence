package app.fresence.client.tiles

import app.fresence.model.AccountContent
import app.fresence.model.StoredTile
import app.fresence.model.heldVersions
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTone
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileOrigin
import fresence.content.v1.TileProgram
import fresence.content.v1.TileVersion
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import fresence.content.v1.TileSetup as StoredSetup

private const val NEW = "tile({ api: 2, name: 'Cups', render: () => ({ nodes: [] }) });"
private const val NEXT = "tile({ api: 2, name: 'More cups', render: () => ({ nodes: [] }) });"
private const val OLD = "tile({ name: 'Cups', sample: {}, render: () => ({ nodes: [] }) });"
private val THEIRS = TileOrigin(author = "them".encodeUtf8(), package_ = "pack".encodeUtf8(), version = 3)
private val ANSWERS = StoredSetup(settings = mapOf("city" to FieldValue(text = "Oslo")), tap_adds = 2.0, day_starts = 240)
private val SMALL = TileSize(1, 1)

class StoredTileWritersTest {
    @BeforeTest
    fun openTheNewApi() = TileApi.builtAs("0-dev")

    private fun tileOf(code: String, origin: TileOrigin? = null): CustomTile =
        assertIs<StoredTile.New>(TileProgram(name = "Cups", code = code).packed()).tile.copy(origin = origin)

    private fun taken(tile: String) = AccountContent(
        custom_tiles = mapOf(tile to tileOf(NEW, THEIRS)),
        tile_versions = mapOf("$tile/00" to TileVersion(tile = tileOf(NEW, THEIRS), number = 1)),
        tile_setups = mapOf(tile to ANSWERS),
    )

    private fun layoutOf(tile: String) =
        Layout(detail = listOf(Widget(id = "w", place = Place(cols = 1, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_$tile")))))

    @Test
    fun aProgramOfTheNewApiGoesToTheNewTablesAndAnOldOneStaysInTheOld() = runTest {
        val held = Workbench(this)

        assertIs<TilePut.Added>(held.bench.put("new", NEW))
        assertIs<TilePut.Added>(held.bench.put("old", OLD))

        val account = held.account.value!!
        assertEquals(listOf("new"), account.tile_versions.keys.map { it.substringBeforeLast('/') })
        assertEquals(setOf("old/1"), account.tile_drafts.keys)
        assertEquals(listOf("new", "old"), held.bench.list().map { it.tile })
        assertEquals(NEW, held.bench.program("new", 1)?.code)
        assertTrue(held.bench.requestIdsNow()!!.live.containsAll(listOf("new", "old")))
    }

    @Test
    fun theBoundsOfAProgramAreThoseOfItsFormat() = runTest {
        val held = Workbench(this)
        val long = "// ${"a".repeat(20_000)}\n"

        assertIs<TilePut.Added>(held.bench.put("new", long + NEW))
        val old = assertIs<TilePut.Refused>(held.bench.put("old", long + OLD))

        assertEquals("tile.js and source.js together are over 16384 bytes", old.reason)
    }

    @Test
    fun aNewVersionOfATakenTileStaysTaken() = runTest {
        val held = Workbench(this)
        held.account.value = taken("cups")

        assertIs<TilePut.Added>(held.bench.put("cups", NEXT))

        val versions = held.account.value!!.tile_versions.values.map { it.tile!! }
        assertEquals(setOf(NEW, NEXT), versions.map { StoredTile.New(it).program().code }.toSet())
        assertEquals(setOf<TileOrigin?>(THEIRS), versions.map { it.origin }.toSet())
    }

    @Test
    fun aVersionPutInPlaceOfTheOneOnTheCardKeepsItsOriginAndItsSettings() = runTest {
        val held = Workbench(this)
        held.bench.wish("cups", "count my cups")
        assertIs<TilePut.Added>(held.bench.put("cups", NEW, session = "run"))
        held.account.update { account ->
            val put = account!!.tile_versions.values.single().tile!!
            account.copy(custom_tiles = mapOf("cups" to put.copy(origin = THEIRS, tone = "green")), tile_setups = mapOf("cups" to ANSWERS))
        }

        assertIs<TilePut.Added>(held.bench.put("cups", NEXT, session = "run"))

        val account = held.account.value!!
        val placed = account.custom_tiles.getValue("cups")
        assertEquals(NEXT, StoredTile.New(placed).program().code)
        assertEquals(THEIRS, placed.origin)
        assertEquals("green", placed.tone)
        assertEquals(ANSWERS, account.tile_setups["cups"])
        assertEquals(THEIRS, account.tile_versions.values.single().tile!!.origin)
    }

    @Test
    fun aTakenTileIsNotRewrittenInTheFormatThatHasNoOrigin() = runTest {
        val held = Workbench(this)
        held.account.value = taken("cups")

        assertIs<TilePut.Refused>(held.bench.put("cups", OLD))

        assertEquals(taken("cups"), held.account.value)
    }

    @Test
    fun placingAVersionOfATakenTileKeepsItTakenAndLeavesTheSettings() = runTest {
        val held = Factory(this)
        held.account.value = taken("cups").let { it.copy(tile_versions = it.tile_versions + ("cups/01" to TileVersion(tile = tileOf(NEXT), number = 2))) }

        held.tiles.placeTile(TileLook("cups", 2, TileSize(2, 2), null, TileSetup(tone = TileTone.Named.GREEN)), emptyList())

        val account = held.account.value!!
        assertEquals(emptyMap(), account.tiles)
        assertEquals(tileOf(NEXT, THEIRS).copy(tone = "green"), account.custom_tiles["cups"])
        assertEquals(ANSWERS, account.tile_setups["cups"])
    }

    @Test
    fun aTileOfTheNewApiPlacedOverAnOldOneTakesItsPlace() = runTest {
        val held = Factory(this)
        held.pasted("cups", "```js\n$OLD\n```")
        held.tiles.placeTile(TileLook("cups", 1, TileSize(2, 2), null, TileSetup()), emptyList())
        assertEquals(setOf("cups"), held.account.value!!.tiles.keys)

        val version = held.pasted("cups", "```js\n$NEW\n```")
        held.tiles.placeTile(TileLook("cups", version, TileSize(2, 2), null, TileSetup()), emptyList())

        assertEquals(2, version)
        assertEquals(emptyMap(), held.account.value!!.tiles)
        assertEquals(setOf("cups"), held.account.value!!.custom_tiles.keys)
    }

    @Test
    fun aRemovedTileLeavesNothingInTheNewTables() = runTest {
        val held = Factory(this)
        held.account.value = taken("cups")

        held.tiles.removeCustomTile("cups")

        assertEquals(AccountContent(), held.account.value)
    }

    @Test
    fun aTakenTileOfACardStaysTakenWithItsSettingsWhenItIsPutAgainOrLeft() = runTest {
        val held = Workbench(this)
        val saved = SavedCard(
            name = "Tea",
            layout = layoutOf("c1-cups"),
            custom_tiles = mapOf("c1-cups" to tileOf(NEW, THEIRS).copy(tone = "green")),
            tile_setups = mapOf("c1-cups" to ANSWERS),
        )
        held.account.value = AccountContent(saved_cards = mapOf("c1" to saved))
        val cards = held.bench.cards
        cards.ask("c1", "tea", CardMakeup.OWN)

        val left = assertIs<CardStored.Stored>(cards.store("c1", "Tea", "a plan", layoutOf("c1-cups"), session = "run")).saved
        assertEquals(saved.custom_tiles to saved.tile_setups, left.custom_tiles to left.tile_setups)

        assertIs<TilePut.Added>(cards.putTile("c1", "cups", SMALL, NEXT, session = "run"))
        val again = assertIs<CardStored.Stored>(cards.store("c1", "Tea", "a plan", layoutOf("c1-cups"), session = "run")).saved

        val tile = again.custom_tiles.getValue("c1-cups")
        assertEquals(NEXT, StoredTile.New(tile).program().code)
        assertEquals(THEIRS, tile.origin)
        assertEquals("green", tile.tone)
        assertEquals(ANSWERS, again.tile_setups["c1-cups"])
        assertEquals(emptyMap(), again.tiles)
    }

    @Test
    fun anOldTileOfACardStaysInTheOldTable() = runTest {
        val held = Workbench(this)
        val cards = held.bench.cards
        cards.ask("c1", "tea", CardMakeup.OWN)
        assertIs<TilePut.Added>(cards.putTile("c1", "cups", SMALL, OLD, session = "run"))

        val saved = assertIs<CardStored.Stored>(cards.store("c1", "Tea", "a plan", layoutOf("c1-cups"), session = "run")).saved

        assertEquals(setOf("c1-cups"), saved.tiles.keys)
        assertEquals(emptyMap(), saved.custom_tiles)
    }

    @Test
    fun anApprovedLineGoesToTheComputerWhereItWasApprovedOfATileOfTheNewApi() = runTest {
        val here = "here".encodeUtf8()
        val program = StoredTile.New(tileOf(NEW, THEIRS))

        val after = taken("cups").withLinesTaken("cups", program, setOf("gpu"), LineComputers(own = here))

        assertEquals(here, after.tile_setups.getValue("cups").choices.getValue("gpu").computer)
        assertEquals(ANSWERS, after.tile_setups.getValue("cups").copy(choices = emptyMap()))
        assertEquals(taken("cups").custom_tiles, after.custom_tiles)
        assertEquals(1, after.heldVersions("cups").size)
    }
}
