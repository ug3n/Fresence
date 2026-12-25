package app.fresence.desktop.api

import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileTrouble
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneTile
import fresence.content.v1.Tap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

private const val DONE = """{"Ok":{}}"""

internal object Now : Clock {
    override fun now() = NOW_KOTLIN
}

private val room = model().rooms.single().id.bytes.hex()

private val counter = Scene(nodes = listOf(dot(add, x = 1f)))

private fun mine(scene: Scene = counter) = model().withMyTile(scene)

private fun act(value: String? = "1", act: String = "add", tile: String = "w1", inRoom: String = room): String {
    val given = value?.let { ""","value":$it""" }.orEmpty()
    return """{"act":{"room":"$inRoom","tile":"$tile","act":"$act"$given}}"""
}

private fun TestScope.requests(tiles: FakeTiles, model: AppModel = mine()) =
    ApiRequests(MutableStateFlow(model), FakePushed(), tiles, "1.2.3", SilentLog, backgroundScope, Now)

private suspend fun ApiRequests.line(request: String) = (answer(request) as ApiAnswer.Line).json

private fun String.code() = substringAfter("\"code\":\"", "").substringBefore('"')

class ApiActsTest {
    @Test
    fun theCounterGrowsAndAFollowingLineShowsIt() {
        val tiles = FakeTiles()
        served(start = mine(), tiles = tiles) {
            tiles.onAct = { model.value = mine(Scene(nodes = listOf(dot(add, x = 2f)))) }
            Client(path).use { watcher ->
                assertTrue(watcher.ask("""{"watch":{"scenes":true}}""")!!.contains("\"x\":1.0"))

                Client(path).use { assertEquals(DONE, it.ask(act())) }

                assertTrue(watcher.read()!!.contains("\"x\":2.0"))
            }
        }
        val taken = tiles.acted.single()
        assertEquals(listOf("cup", "add", KnobValue.Amount(1.0), room), listOf(taken.tile, taken.act, taken.value, taken.room.bytes.hex()))
    }

    @Test
    fun fiveActsFromFiveConnectionsAllRun() {
        val tiles = FakeTiles()
        served(start = mine(), tiles = tiles) {
            val clients = List(5) { Client(path) }
            try {
                clients.forEach { it.send(act()) }
                assertEquals(List(5) { DONE }, clients.map { it.read() })
            } finally {
                clients.forEach { it.close() }
            }
        }
        assertEquals(5, tiles.acted.size)
    }

    @Test
    fun actsOfOneTileRunInTheOrderTheyCame() = runTest {
        val tiles = FakeTiles()
        val first = CompletableDeferred<Unit>()
        tiles.onAct = { first.await() }
        val values = (1..5).map { it.toDouble() }
        val requests = requests(tiles, mine(Scene(nodes = values.map { dot(Tap(act = "add", number = it)) })))

        val replies = values.map { async(start = CoroutineStart.UNDISPATCHED) { requests.line(act("$it")) } }
        val whileTheFirstRuns = tiles.acted.size
        first.complete(Unit)

        assertEquals(List(5) { DONE }, replies.awaitAll())
        assertEquals(1, whileTheFirstRuns)
        assertEquals(values.map(KnobValue::Amount), tiles.acted.map { it.value })
    }

    @Test
    fun anActOrAValueTheSceneDoesNotOfferIsRefused() = runTest {
        val tiles = FakeTiles()
        val requests = requests(tiles)

        val refused = listOf(act("2"), act("\"1\""), act(null), act(act = "reset")).map { requests.line(it).code() }
        val malformed = listOf(act("true"), act("null"), act("[1]")).map { requests.line(it).code() }

        assertEquals(List(4) { "act_refused" }, refused)
        assertEquals(List(3) { "bad_request" }, malformed)
        assertEquals(emptyList(), tiles.acted.toList())
    }

    @Test
    fun theTileItsBackAClipAndAGroupOfferTheirTaps() = runTest {
        val whole = Scene(
            nodes = listOf(
                SceneNode(group = SceneGroup(children = listOf(dot(Tap(act = "grouped"))))),
                dot().copy(clip = dot(Tap(act = "clipped"))),
            ),
            tap = Tap(act = "whole", text = "tea"),
        )
        val turnable = Scene(nodes = listOf(dot()), back = SceneBack(nodes = listOf(dot(Tap(act = "turned")))))
        val tiles = FakeTiles()
        val front = requests(tiles, mine(whole))
        val back = requests(tiles, mine(turnable))

        val replies = listOf(act(null, "grouped"), act(null, "clipped"), act("\"tea\"", "whole")).map { front.line(it) } +
            back.line(act(null, "turned"))

        assertEquals(List(4) { DONE }, replies)
        assertEquals(listOf(null, null, KnobValue.Word("tea"), null), tiles.acted.map { it.value })
    }

    @Test
    fun aTileWithTroubleOrNotSetUpIsRefused() = runTest {
        val broken = FakeTiles(customTile("cup", trouble = TileTrouble.Failed("boom")))
        val bare = FakeTiles(customTile("cup", setup = null))

        val replies = listOf(broken, bare).map { requests(it).line(act()).code() }

        assertEquals(List(2) { "act_refused" }, replies)
        assertEquals(emptyList(), broken.acted + bare.acted)
    }

    @Test
    fun aHiddenTileIsRefusedAndNotUnknown() = runTest {
        val tiles = FakeTiles()

        val reply = requests(tiles, mine().copy(roomlessReadings = emptyMap())).line(act())

        assertEquals("act_refused", reply.code())
        assertEquals(emptyList(), tiles.acted.toList())
    }

    @Test
    fun anActForAFriendsTileOrAnUnknownRoomFindsNoTile() = runTest {
        val tiles = FakeTiles()
        val theirs = requests(tiles, model(theirCard(cup, elements = listOf(drawn(counter)))))
        val own = requests(tiles)

        val replies = listOf(theirs.line(act()), own.line(act(tile = "w2")), own.line(act(tile = "")), own.line(act(inRoom = "00")))

        assertEquals(List(4) { "unknown_tile" }, replies.map { it.code() })
        assertEquals(emptyList(), tiles.acted.toList())
    }

    @Test
    fun aTileBoundToAnotherDeviceTakesTheActAndSaysSo() = runTest {
        val tiles = FakeTiles()
        fun boundTo(drawnBy: DeviceId) = model().withMyTile(
            counter,
            widget = cup.copy(scene = SceneTile(ref = ElementRef(element = "tile_cup", device = drawnBy.bytes))),
            drawnBy = drawnBy,
        )

        val elsewhere = requests(tiles, boundTo(THEIRS)).line(act())
        val here = requests(tiles, boundTo(checkNotNull(model().me).device)).line(act())

        assertEquals(listOf("""{"Ok":{"drawn_elsewhere":true}}""", DONE), listOf(elsewhere, here))
        assertEquals(2, tiles.acted.size)
    }

    @Test
    fun inIncognitoTheAppDecidesAsForATap() = runTest {
        val open = mine()
        val hidden = open.copy(me = checkNotNull(open.me).copy(incognito = Incognito()))
        val shared = FakeTiles().apply { takes = false }
        val own = FakeTiles()

        val refused = requests(shared, hidden).line(act())
        val run = requests(own, hidden).line(act())

        assertEquals("act_refused", refused.code())
        assertEquals(DONE, run)
        assertEquals(1 to 1, shared.acted.size to own.acted.size)
    }

    @Test
    fun aFailureInTheAppIsAnErrorReplyAndTheNextActRuns() = runTest {
        val tiles = FakeTiles()
        tiles.onAct = { check(tiles.acted.size > 1) }
        val requests = requests(tiles)

        val replies = listOf(requests.line(act()).code(), requests.line(act()))

        assertEquals(listOf("internal", DONE), replies)
    }
}
