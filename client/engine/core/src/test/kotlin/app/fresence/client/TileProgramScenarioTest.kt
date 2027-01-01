package app.fresence.client

import app.fresence.client.refresh.RefreshHost
import app.fresence.client.tiles.TileApi
import app.fresence.client.tiles.TilePut
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileStatus
import app.fresence.client.tiles.packed
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.StoredTile
import app.fresence.model.scene.FriendTile
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TilePasted
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileTouched
import app.fresence.protocol.TILE_PROGRAMS_MAX
import fresence.content.v1.AllowedHost
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneTile
import fresence.content.v1.TileOrigin
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.first
import org.junit.ClassRule
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private const val SECRET = "owner-only-7f3a"
private const val GPU = "tile({ sample: { load: 99 }, render: ({ data }) => [text(data.load + '%', 0, 0, 20)] });"
private const val GPU_SOURCE = "source({ shell: 'gpu-load' });"
private const val COFFEE =
    "tile({ state: { n: 0 }, on: { cup: { run: s => ({ n: s.n + 1 }) } }, render: ({ data }) => [text(data.n + ' cups', 0, 0, 20)] });"
private const val GOAL =
    "tile({ knobs: { goal: { label: 'Goal', value: 3, min: 1, max: 9 } }, render: ({ knobs }) => [text('goal ' + knobs.goal, 0, 0, 20)] });"

private const val FEEDER =
    "tile({ sample: { load: 0 }, state: { fed: 0 }, on: { feed: { friends: true, label: 'Feed', run: s => ({ fed: s.fed + 1 }) } }, " +
        "render: ({ data }) => [text(data.load + '% ' + data.fed + ' bowls', 0, 0, 20)] });"

private const val BOWLS =
    "tile({ state: { fed: 0 }, on: { feed: { friends: true, label: 'Feed', run: s => ({ fed: s.fed + 1 }) } }, " +
        "render: ({ data }) => [text(data.fed + ' bowls', 0, 0, 20)] });"

private const val WATER =
    "tile({ api: 2, record: { ml: { type: 'number', value: 250 } }, on: { drink: { add: () => ({}) } }, " +
        "sample: { records: [{ ml: 40 }] }, render: t => [text(sum(t.records, 'ml') + ' ml', 0, 0, 20)] });"

private const val CHEERS =
    "tile({ api: 2, name: 'Cheers', record: { word: { type: 'text', label: 'Word', friends: true } }, sample: { records: [] }, " +
        "on: { cheer: { label: 'Cheer', friends: true, add: () => ({ word: 'yay' }) } }, share: t => ({ n: t.records.length }), " +
        "render: t => [text((t.shared.n + t.waiting.length) + ' cheers' + " +
        "t.waiting.map(w => ' ' + w.act + ' ' + w.word + ' ' + t.people[w.by]).join(''), 0, 0, 20)] });"

private const val NICK_CARD =
    "tile({ settings: { nick: { type: 'text', label: 'Nick' } }, sample: {}, render: () => ({ nodes: [] }) });"

private const val NICK_VIEW =
    "tile({ api: 2, settings: { nick: { type: 'text', label: 'Nick' } }, sample: { a: { now: 1 } }, " +
        "render: ({ data }) => [text(String(data.a?.now ?? '-'), 0, 0, 12)] });"

private fun asksByNick(host: String) = "source({ needs: { a: { uses: ['nick'], every: '1h', url: s => 'https://$host/' + s.nick, read: a => a } } });"

private fun TestDevice.petScenes(room: RoomId, owner: AccountId): List<Scene> = core.elements.value[room]?.get(owner).orEmpty().values
    .mapNotNull { it[ElementId("tile_pet")]?.scene }
    .flatMap { sizes -> sizes.drawings.mapNotNull { it.scene } }
    .distinct()

private fun cardWith(vararg tiles: String) = Layout(
    detail = tiles.map { Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_$it"))) },
)

private suspend fun TestDevice.putTile(id: String, code: String, source: String = "") {
    editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = cardWith(id)), tiles = mapOf(id to TileProgram(code = code, source = source))) }
}

private suspend fun TestDevice.takeTile(id: String, code: String, source: String) {
    val taken = assertIs<StoredTile.New>(TileProgram(code = code, source = source).packed()).tile.copy(origin = TileOrigin())
    editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = cardWith(id)), custom_tiles = mapOf(id to taken)) }
}

private suspend fun TestDevice.seesOn(room: RoomId, author: AccountId, text: String) {
    awaitModel(20.seconds) { m ->
        val scenes = m.cards[room]?.get(author)?.elements.orEmpty().values.flatMap { it.values }.mapNotNull { it.scene }
        scenes.any { sizes -> sizes.drawings.any { drawing -> drawing.scene?.nodes.orEmpty().any { it.text?.text == text } } }
    }
}

class TileProgramScenarioTest {
    @Test
    fun aFriendSeesWhatAnApprovedLinePrintsAndNothingBefore() = scenario {
        try {
            val ran = CopyOnWriteArrayList<String>()
            val ann = harness.device("Ann", tileShell = { line, _ -> "41".also { ran += line } })
            val bob = harness.device("Bob")
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

            ann.putTile("gpu", GPU, GPU_SOURCE)
            ann.core.tiles.status.first { it["gpu"] == TileStatus.AwaitsApproval(listOf("gpu-load")) }
            assertEquals(emptyList(), ran.toList())

            ann.editConfig { it.copy(tile_shells = mapOf("gpu" to "gpu-load")) }
            bob.seesOn(room, annId, "41%")
            assertEquals(setOf("gpu-load"), ran.toSet())
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTakenTileIsRefusedAnAddressAtHomeThatAnOwnTileReaches() = scenario {
        val reached = AtomicInteger()
        val home = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!home.isClosed) runCatching { home.accept().use { reached.incrementAndGet() } }
        }
        try {
            val ann = harness.people("Ann").single()
            ann.createRoom("Friends")
            ann.core.setPresent(true)
            val source = "source({ url: 'https://127.0.0.1:${home.localPort}/', every: '1h' });"
            for (tile in listOf("taken", "left~0123abcd")) {
                ann.takeTile(tile, GPU, source)
                ann.core.tiles.status.first { "private network" in it[tile].toString() }
                assertEquals(0, reached.get(), tile)
            }
            ann.editAccount(null) { it.copy(custom_tiles = emptyMap()) }
            ann.core.tiles.status.first { it.isEmpty() }

            ann.putTile("own", GPU, source)
            ann.core.tiles.status.first { it["own"] is TileStatus.NoData }
            assertTrue(reached.get() > 0)
        } finally {
            home.close()
            harness.stopDevices()
        }
    }

    @Test
    fun theFirstPutAllowsTheHostOfEitherFormatAndOnlyAnotherHostWaits() = scenario {
        try {
            val ann = harness.people("Ann").single()
            ann.createRoom("Friends")
            for ((tile, code) in listOf("old" to NICK_CARD, "new" to NICK_VIEW)) {
                if (tile == "old") TileApi.closeAgain() else TileApi.builtAs("0-dev")
                suspend fun putAsking(host: String) = assertIs<TilePut.Added>(ann.core.tileBench.put(tile, code, source = asksByNick(host)))
                fun allowed() = ann.core.model.value.me?.content?.tile_grants?.get(tile)?.hosts
                val first = listOf(AllowedHost(host = "one.invalid", settings = listOf("nick")))

                val put = checkNotNull(putAsking("one.invalid").program)
                assertEquals(first, allowed(), "$tile, right after the first put")

                ann.core.customTiles.setTileSetting(tile, "nick", FieldValue(text = "anna"))
                ann.putTile(tile, put.code, put.source)

                val next = checkNotNull(putAsking("two.invalid").program)
                assertEquals(first, allowed(), "$tile, after another host")
                ann.putTile(tile, next.code, next.source)
                ann.core.tiles.awaitedHosts.first { asked -> asked[tile]?.map { it.host } == listOf("two.invalid") }
            }
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTapThatAddsARecordIsTakenAndUndoingTheSeriesDeletesThemAll() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val ann = harness.people("Ann").single()
            ann.putTile("water", WATER)
            suspend fun drink() = assertIs<TileActed.Taken>(ann.core.customTiles.actOnTile("water", "drink"), "the tap is not taken").undo

            val series = drink().then(drink())
            ann.core.tileRecords.records("water").first { it.size == 2 }
            ann.core.customTiles.undoTile(series)

            ann.core.tileRecords.records("water").first { it.isEmpty() }
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTapReachesAFriendAndOutlivesTheApp() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            ann.putTile("coffee", COFFEE)
            bob.seesOn(room, annId, "0 cups")

            repeat(2) { assertIs<TileResult.Ok<*>>(ann.core.tiles.act("coffee", "cup")) }
            bob.seesOn(room, annId, "2 cups")

            assertIs<TileResult.Ok<*>>(ann.core.tiles.act("coffee", "cup"))
            ann.stop()
            harness.device("Ann", home = ann.home)
            bob.seesOn(room, annId, "3 cups")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTapIsKeptWhenTheAppLeavesTheScreenOfAnUnlockedPhone() = scenario {
        try {
            val ann = harness.people("Ann").single()
            fun kept() = ann.core.model.value.me?.content?.tile_states?.get("coffee")?.keys?.get("n")
            ann.core.setPresent(true)
            ann.core.setRefreshHost(RefreshHost.Foreground)
            ann.putTile("coffee", COFFEE)
            assertIs<TileResult.Ok<*>>(ann.core.tiles.act("coffee", "cup"))
            ann.awaitModel("the first series") { kept() == 1.0 }

            assertIs<TileResult.Ok<*>>(ann.core.tiles.act("coffee", "cup"))
            ann.core.setRefreshHost(RefreshHost.Background)
            ann.awaitModel("the second series with no minute of waiting", 20.seconds) { kept() == 2.0 }
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aFriendSeesAnAskedTileOnTheCardAndTheTurnOfItsKnob() = scenario {
        try {
            TileApi.closeAgain()
            val (ann, bob) = harness.people("Ann", "Bob")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val tile = ann.core.customTiles.newCustomTile()

            ann.core.customTiles.askForTile(tile, "my goal for the day")
            assertIs<TilePasted.Added>(ann.core.customTiles.pasteTile(tile, GOAL))
            val look = TileLook(tile, 1, TileSize(2, 1), null, TileSetup())
            val widget = Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ann.core.customTiles.placeTile(look, approvedLines = emptyList())))
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(widget)))) }
            bob.seesOn(room, annId, "goal 3")

            ann.core.customTiles.tuneTile(look.copy(setup = TileSetup(knobs = mapOf("goal" to KnobValue.Amount(7.0)))))
            bob.seesOn(room, annId, "goal 7")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun theVersionOnTheCardIsKnownWhateverItsKnobsAreSetTo() = scenario {
        try {
            val (ann) = harness.people("Ann")
            ann.createRoom("Friends")
            ann.awaitModel { it.me != null }
            val tile = ann.core.customTiles.newCustomTile()
            ann.core.customTiles.askForTile(tile, "my goal for the day")
            assertIs<TilePasted.Added>(ann.core.customTiles.pasteTile(tile, GOAL))
            ann.core.customTiles.askForTile(tile, "count sips instead")
            assertIs<TilePasted.Added>(ann.core.customTiles.pasteTile(tile, GOAL.replace("'goal ' +", "'sips ' +")))
            suspend fun onCard(expected: Int?) = ann.core.customTiles.view.first { view -> view.tiles.any { it.id == tile && it.onCard == expected } }
            val first = TileLook(tile, 1, TileSize(2, 1), null, TileSetup())

            onCard(null)
            ann.core.customTiles.placeTile(first, approvedLines = emptyList())
            onCard(1)
            ann.core.customTiles.tuneTile(first.copy(setup = TileSetup(knobs = mapOf("goal" to KnobValue.Amount(7.0)))))
            onCard(1)
            ann.core.customTiles.placeTile(first.copy(version = 2), approvedLines = emptyList())
            onCard(2)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aFriendGetsTheCardOfATileAndNothingOfItsProgram() = scenario {
        try {
            val layout = Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_gpu")))))
            val ann = harness.device("Ann", start = false, starterLayout = { layout })
            val bob = harness.device("Bob", start = false, starterLayout = { layout })
            for (d in listOf(ann, bob)) {
                d.core.setPresent(true)
                d.core.start()
            }
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            val program = TileProgram(name = "$SECRET name", request = "$SECRET request", code = "// $SECRET code", source = "// $SECRET source")
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout), tiles = mapOf("gpu" to program)) }
            val room = ann.createRoom("Friends")
            bob.join(ann.invite(room, 1, 1.days))
            bob.core.rooms.refresh()
            bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            ann.core.rooms.refresh()

            val annAccount = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val seen = bob.awaitModel(45.seconds) { "tile_gpu" in it.cards[room]?.get(annAccount).toString() }

            assertFalse(SECRET in seen.cards.toString())
            assertEquals(emptyMap(), checkNotNull(seen.me).content.tiles)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aFriendHoldsTheStateOfATileTheOwnerTappedAndNothingOfItsSource() = scenario {
        try {
            val line = "load-$SECRET"
            val ann = harness.device("Ann", tileShell = { _, _ -> "41" })
            val bob = harness.device("Bob")
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val program = TileProgram(name = "$SECRET name", request = "$SECRET request", code = FEEDER, source = "source({ shell: '$line' });")
            ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = cardWith("pet")), tiles = mapOf("pet" to program)) }
            ann.editConfig { it.copy(tile_shells = mapOf("pet" to line)) }
            bob.seesOn(room, annId, "41% 0 bowls")
            suspend fun heldByBob() = bob.held(room, annId)
            bob.awaitPasses(pass = {}, probe = { heldByBob().snapshot }, done = { it != null })

            assertIs<TileResult.Ok<*>>(ann.core.tiles.act("pet", "feed"))

            bob.seesOn(room, annId, "41% 1 bowls")
            val held = bob.awaitPasses(pass = {}, probe = { heldByBob() }, done = { held -> held.touches.any { it.touches.isNotEmpty() } })
            val view = checkNotNull(held.view)
            val state = checkNotNull(held.snapshot)
            assertEquals(FEEDER to view.rev, view.code to state.rev)
            assertEquals(listOf("feed"), held.touches.flatMap { list -> list.touches.map { it.act } })
            val left = "$view $state ${held.touches.flatMap { it.touches }} ${bob.core.model.value.cards}"
            assertFalse(SECRET in left, left)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun friendsFeedATileWhileItsOwnerIsAwayAndAllThreeEndWithTheSameScene() = scenario {
        try {
            val (ann, bob, cara) = harness.people("Ann", "Bob", "Cara")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val friends = listOf(bob, cara)
            for (friend in friends) friend.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            ann.putTile("pet", BOWLS)
            val pet = FriendTile(room, annId, "pet")
            for (friend in friends) {
                friend.core.setPresent(true)
                friend.core.setRefreshHost(RefreshHost.Foreground)
                friend.seesOn(room, annId, "0 bowls")
                friend.awaitPasses(pass = {}, probe = { friend.held(room, annId) }, done = { it.view != null && it.snapshot != null })
            }

            ann.stop()
            for (friend in friends) assertIs<TileTouched.Taken>(friend.core.customTiles.touchTile(pet, "feed"))
            for (friend in friends) friend.seesOn(room, annId, "2 bowls")
            val whileAway = bob.petScenes(room, annId)
            assertEquals(whileAway, cara.petScenes(room, annId))
            assertEquals(listOf(true, true), friends.map { pet in it.core.tiles.friends.pictures.value })

            val owner = harness.device("Ann", home = ann.home)
            owner.seesOn(room, annId, "2 bowls")
            for (friend in friends) {
                friend.awaitPasses(pass = {}, probe = { friend.held(room, annId).snapshot?.folded?.size }, done = { it == 2 })
                friend.awaitPasses(pass = {}, probe = { friend.core.tiles.friends.pictures.value }, done = { it.isEmpty() })
                assertEquals(emptyMap(), friend.core.tiles.friends.pictures.value, friend.name)
                friend.seesOn(room, annId, "2 bowls")
            }
            for (device in friends + owner) assertEquals(whileAway, device.petScenes(room, annId), device.name)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun anActOnATileWithShareShowsAtTheFriendWhileItsOwnerIsAwayAndBecomesOneRecord() = scenario {
        try {
            TileApi.builtAs("0-dev")
            val (ann, bob) = harness.people("Ann", "Bob")
            val room = ann.createRoom("Friends")
            val annId = checkNotNull(ann.awaitModel { it.me != null }.me).account
            val bobId = checkNotNull(bob.awaitModel { it.me != null }.me).account
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            ann.putTile("pet", CHEERS)
            bob.core.setPresent(true)
            bob.core.setRefreshHost(RefreshHost.Foreground)
            bob.seesOn(room, annId, "0 cheers")
            bob.awaitPasses(pass = {}, probe = { bob.held(room, annId) }, done = { it.view != null && it.snapshot?.shared != null })

            ann.stop()
            assertIs<TileTouched.Taken>(bob.core.customTiles.touchTile(FriendTile(room, annId, "pet"), "cheer"))
            bob.seesOn(room, annId, "1 cheers cheer yay Bob")

            val owner = harness.device("Ann", home = ann.home)
            val made = owner.core.tileRecords.records("pet").first { it.isNotEmpty() }
            assertEquals(listOf(bobId.bytes to "yay"), made.map { it.by_ to it.fields["word"]?.text })
            bob.awaitPasses(pass = {}, probe = { bob.core.tiles.friends.pictures.value }, done = { it.isEmpty() })
            bob.seesOn(room, annId, "1 cheers")
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aTilePastTheLimitIsRefusedAndTheHeldOnesStay() = scenario {
        try {
            val (ann) = harness.people("Ann")
            val full = (1..TILE_PROGRAMS_MAX).associate { "t$it" to TileProgram(name = "tile $it", code = "tile({})") }
            ann.editAccount(null) { it.copy(tiles = full) }

            val refused = assertFailsWith<ClientError.Limit> {
                ann.editAccount(null) { it.copy(tiles = it.tiles + ("one_more" to TileProgram(code = "tile({})"))) }
            }

            assertEquals("tiles_full", refused.reason)
            assertEquals(full.keys, checkNotNull(ann.awaitModel { it.me?.content?.tiles?.size == TILE_PROGRAMS_MAX }.me).content.tiles.keys)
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
