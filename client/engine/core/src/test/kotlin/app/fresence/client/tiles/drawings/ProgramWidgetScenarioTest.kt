package app.fresence.client.tiles.drawings

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.delivery.ContentStore
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.tiles.TileApi
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.resolveCard
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.asOwnTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.ProgramTile
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private fun program(text: String) = TileProgram(
    name = "Water",
    code = "tile({ api: 2, name: 'Water', render() { return { nodes: [text('$text', 0, 0, 12)] }; } });",
)

private val shellProgram = TileProgram(
    name = "Gpu",
    code = "tile({ api: 2, name: 'Gpu', sample: { load: 99 }, render({ data }) { return { nodes: [text(data.load + '%', 0, 0, 12)] }; } });",
    source = "source({ shell: 'gpu-load' });",
)

private val oldProgram = TileProgram(code = "tile({ render: () => [text('old', 0, 0, 12)] });")

private val layout = Layout(
    detail = listOf(
        Widget(place = Place(cols = 2, rows = 1), label = "Water", program = ProgramTile(tile = "new")),
        Widget(place = Place(row = 1, cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_old"))),
    ),
)

private fun AppModel.drawnOn(room: RoomId, owner: AccountId, now: Instant): List<String?> {
    val member = cards[room]?.get(owner) ?: return emptyList()
    return resolveCard(member.card, member.elements.keys, member.elements, now).detail.map { view ->
        val shown = view.state as? WidgetState.Shown
        shown?.elements?.values?.firstNotNullOfOrNull { it.element.scene }?.drawings?.firstOrNull()?.scene?.nodes?.singleOrNull()?.text?.text
    }
}

private fun TestDevice.sceneTiles(room: RoomId): Set<String> = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes)
    .mapNotNullTo(HashSet()) { it.content.scene?.tile ?: it.content.scene_patch?.tile }

class ProgramWidgetScenarioTest {
    @Test
    fun aFriendSeesAPlacedTileUnderItsNameAndFollowsItsNextVersion() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val ann = harness.device("Ann", tileDrawingGap = { 100.milliseconds }).apply { createAccount("Ann") }
            val bob = harness.people("Bob").single()
            val room = ann.createRoom("Friends")
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val owner = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val tiles = ann.core.customTiles
            val tile = tiles.newCustomTile()
            assertIs<TilePasted.Added>(tiles.pasteTile(tile, program("one").code))
            val first = TileLook(tile, 1, TileSize(2, 1), null, TileSetup())

            val place = Place(cols = 2, rows = 1)
            val widget = Widget(place = place).asOwnTile(tiles.placeTile(first, approvedLines = emptyList()), tiles.programName(first))
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(widget)))) }

            val seen = bob.awaitModel { it.drawnOn(room, owner, bob.core.serverClock.now()) == listOf("one") }
            val published = Widget(
                place = place,
                label = "Water",
                program = ProgramTile(tile = tile),
                fallback = Fallback(icon = "widgets", label = "Water"),
            )
            assertEquals(listOf(published), seen.cards.getValue(room).getValue(owner).card.layout?.detail)
            assertEquals(emptySet(), bob.sceneTiles(room))

            assertIs<TilePasted.Added>(tiles.pasteTile(tile, program("two").code))
            tiles.placeTile(first.copy(version = 2), approvedLines = emptyList())

            bob.awaitModel { it.drawnOn(room, owner, bob.core.serverClock.now()) == listOf("two") }
            assertEquals(emptySet(), bob.sceneTiles(room))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aProgramWidgetIsDrawnOnBothCardsFromItsDrawingAndSendsNoScene() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val ann = harness.device("Ann", tileDrawingGap = { 100.milliseconds }).apply { createAccount("Ann") }
            val bob = harness.people("Bob").single()
            val room = ann.createRoom("Friends")
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val owner = checkNotNull(ann.awaitModel { it.me != null }.me).account
            ann.editAccount(null) {
                it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("new" to program("one"), "old" to oldProgram))
            }

            ann.awaitModel { it.drawnOn(room, owner, ann.core.serverClock.now()) == listOf("one", "old") }
            val seen = bob.awaitModel { it.drawnOn(room, owner, bob.core.serverClock.now()) == listOf("one", "old") }

            assertEquals("Water", seen.cards.getValue(room).getValue(owner).card.layout?.detail?.first()?.fallback?.label)
            assertEquals(setOf("old"), bob.sceneTiles(room))

            ann.editAccount(null) { it.copy(tiles = it.tiles + ("new" to program("two"))) }

            bob.awaitModel { it.drawnOn(room, owner, bob.core.serverClock.now()) == listOf("two", "old") }
            assertEquals(setOf("old"), bob.sceneTiles(room))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aProgramWidgetIsNotEmptyOnTheOwnersSecondDeviceOrAfterARestart() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val ann = harness.device("Ann", tileDrawingGap = { 100.milliseconds }).apply { createAccount("Ann") }
            val room = ann.createRoom("Friends")
            val owner = checkNotNull(ann.awaitModel { it.me != null }.me).account
            ann.editAccount(null) {
                it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("new" to program("one"), "old" to oldProgram))
            }
            ann.awaitModel { it.drawnOn(room, owner, ann.core.serverClock.now()) == listOf("one", "old") }

            val desk = harness.device("desk", tileDrawingGap = { 100.milliseconds })
            desk.joinAccountOf(ann)
            desk.awaitModel { it.drawnOn(room, owner, desk.core.serverClock.now()) == listOf("one", "old") }

            ann.stop()
            val again = harness.device("Ann", home = ann.home, tileDrawingGap = { 100.milliseconds })
            again.awaitModel { it.drawnOn(room, owner, again.core.serverClock.now()) == listOf("one", "old") }
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aShellTileIsNotEmptyOnTheOwnersDeviceThatCannotRunIt() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val ann = harness.device("Ann", tileShell = { _, _ -> "41" }, tileDrawingGap = { 100.milliseconds }).apply { createAccount("Ann") }
            val bob = harness.people("Bob").single()
            val room = ann.createRoom("Friends")
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val owner = checkNotNull(ann.awaitModel { it.me != null }.me).account
            ann.editAccount(null) {
                it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("new" to shellProgram, "old" to oldProgram))
            }
            ann.editConfig { it.copy(tile_shells = mapOf("new" to "gpu-load")) }
            bob.awaitModel { it.drawnOn(room, owner, bob.core.serverClock.now()) == listOf("41%", "old") }

            val phone = harness.device("phone", tileDrawingGap = { 100.milliseconds })
            phone.joinAccountOf(ann)

            phone.awaitModel { it.drawnOn(room, owner, phone.core.serverClock.now()) == listOf("41%", "old") }
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
