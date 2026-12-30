package app.fresence.client

import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.delivery.ContentStore
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.RoomId
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.size
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Color
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.LookRows
import fresence.content.v1.Num
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import fresence.rooms.v1.SendMessageRequest
import kotlinx.coroutines.flow.emptyFlow
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val SMALL = TileSize(2, 1)
private val WIDE = TileSize(4, 1)
private val BIG = TileSize(4, 2)

private fun widget(size: TileSize) = Widget(place = Place(cols = size.cols, rows = size.rows), scene = SceneTile(ref = ElementRef(element = "tile_gpu")))

private val withTile = Layout(detail = listOf(widget(SMALL)))

private fun gpu(load: String, size: TileSize = SMALL) = Scene(
    version = 1,
    width = size.cols * 80f - 8f,
    height = size.rows * 80f - 8f,
    plate = "surfaceContainerHigh",
    nodes = listOf("title" to "GPU", "load" to load).mapIndexed { i, (id, text) ->
        SceneNode(id = id, y = Num(value_ = i * 24f), text = SceneText(text = text, size = Num(value_ = 20f)))
    },
)

private fun tileOfTheGpu(): Scene {
    val case = File("../../../protocol/tests/cases/scene/scene--tile-gpu.json").readText()
    val wire = checkNotNull(Regex("\"wire\": \"([^\"]+)\"").find(case)).groupValues[1]
    return Scene.ADAPTER.decode(Base64.getDecoder().decode(wire))
}

private fun Scene.withText(id: String, text: String): Scene =
    copy(nodes = nodes.map { if (it.id == id) it.copy(text = checkNotNull(it.text).copy(text = text)) else it })

private suspend fun TestDevice.messageBytes(room: RoomId, content: Content): Int {
    val out = core.identity.crypto.send(room.bytes.toByteArray(), content.encode())
    return SendMessageRequest.ADAPTER.encodedSize(SendMessageRequest(group_id = room.bytes, epoch = out.epoch, message = out.wire.toByteString()))
}

private suspend fun TestDevice.readBackWithPatch(room: RoomId): List<Content> = awaitPasses(
    pass = {},
    probe = { ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes).map { it.content } },
    done = { written -> written.any { it.scene_patch != null } },
)

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private fun TestDevice.writers(room: RoomId, tile: String): Set<DeviceId> =
    ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes).filter { it.content.scene?.tile == tile }.mapTo(HashSet()) { it.device }

private fun TestDevice.revs(room: RoomId, tile: String): Set<Long> = ContentStore(core.stores.mls, RecordingLogger()).all(room.bytes).mapNotNull {
    it.content.scene
}.filter { it.tile == tile }.mapTo(HashSet()) { it.rev.toLong() }

private suspend fun TestDevice.awaitWriters(room: RoomId, tile: String, done: (Set<DeviceId>) -> Boolean) {
    awaitPasses(pass = {}, probe = { writers(room, tile) }, done = done)
}

private fun TestDevice.draw(load: String, vararg sizes: TileSize = arrayOf(SMALL)) {
    core.publisher.submitScenes("gpu", sizes.associateWith { gpu(load, it) })
}

private fun AppModel.scenesOf(room: RoomId, author: AccountId): Map<TileSize, Scene> =
    cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("tile_gpu")]?.scene }
        ?.drawings.orEmpty().associate { it.size to checkNotNull(it.scene) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.sees(room: RoomId, author: AccountId, scene: Scene?) {
    sees(room, author, listOfNotNull(scene?.let { SMALL to it }).toMap())
}

private suspend fun TestDevice.sees(room: RoomId, author: AccountId, scenes: Map<TileSize, Scene>) {
    awaitModel { it.cards[room]?.get(author) != null && it.scenesOf(room, author) == scenes }
}

private suspend fun TestDevice.showTile(layout: Layout, vararg tiles: String = arrayOf("gpu")) {
    editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = layout), tiles = tiles.associateWith { _ -> TileProgram(code = "tile({})") }) }
}

class TileSceneScenarioTest {
    @Test
    fun aFriendSeesTheSceneOfATileUntilItIsWithdrawn() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            ann.showTile(withTile)
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 2, ttl = 1.days))

            ann.draw("41%")
            bob.sees(room, annId, gpu("41%"))
            ann.sees(room, annId, gpu("41%"))

            val (cara) = harness.people("Cara")
            cara.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            cara.sees(room, annId, gpu("41%"))

            ann.showTile(Layout())
            bob.sees(room, annId, null)
            ann.showTile(withTile)
            bob.sees(room, annId, gpu("41%"))

            ann.editAccount(null) { it.copy(tiles = emptyMap()) }
            bob.sees(room, annId, null)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aChangeToADrawnTileGoesOutAsASmallPatch() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            ann.showTile(withTile)
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 2, ttl = 1.days))
            val drawn = tileOfTheGpu()
            val changed = drawn.withText("value", "97%")

            ann.core.publisher.submitScenes("gpu", mapOf(SMALL to drawn))
            bob.sees(room, annId, drawn)
            ann.core.publisher.submitScenes("gpu", mapOf(SMALL to changed))
            bob.sees(room, annId, changed)

            val written = ann.readBackWithPatch(room)
            val full = ann.messageBytes(room, written.single { it.scene != null })
            val patch = ann.messageBytes(room, written.single { it.scene_patch != null })
            println("scene message bytes: full=$full patch=$patch scene=${Scene.ADAPTER.encodedSize(drawn)}")
            assertTrue(patch < full / 2, "full $full, patch $patch")

            val (cara) = harness.people("Cara")
            cara.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            cara.sees(room, annId, changed)

            ann.editAccount(null) { it.copy(room_incognito = mapOf(room.bytes.hex() to Incognito())) }
            bob.sees(room, annId, null)
            ann.core.publisher.submitScenes("gpu", mapOf(SMALL to drawn))
            ann.editAccount(null) { it.copy(room_incognito = emptyMap()) }
            bob.sees(room, annId, drawn)
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun incognitoShowsNoSceneAndTheSceneComesBackAfterIt() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            ann.showTile(withTile)
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            ann.draw("41%")
            bob.sees(room, annId, gpu("41%"))

            ann.editAccount(null) { it.copy(incognito = Incognito()) }
            bob.sees(room, annId, null)
            ann.draw("97%")
            ann.editAccount(null) { it.copy(incognito = null) }

            bob.sees(room, annId, gpu("97%"))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aRoomGetsTheSizesItsCardHasAndAResizeKeepsTheOldDrawingUntilTheNewOne() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            ann.showTile(Layout(row = listOf(widget(SMALL)), detail = listOf(widget(BIG))))
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))

            ann.draw("41%", SMALL, WIDE, BIG)
            bob.sees(room, annId, mapOf(SMALL to gpu("41%", SMALL), BIG to gpu("41%", BIG)))

            ann.showTile(Layout(detail = listOf(widget(WIDE))))
            bob.sees(room, annId, mapOf(WIDE to gpu("41%", WIDE)))
            ann.showTile(Layout(detail = listOf(widget(BIG))))
            ann.draw("55%", WIDE)
            ann.draw("55%", WIDE, BIG)
            bob.sees(room, annId, mapOf(BIG to gpu("55%", BIG)))

            ann.core.publisher.submitScenes("gpu", emptyMap())
            bob.sees(room, annId, emptyMap<TileSize, Scene>())
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aSettlingSceneShowsOnTheOwnCardAtOnceAndReachesFriendsByItself() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            ann.showTile(withTile)
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            ann.draw("41%")
            bob.sees(room, annId, gpu("41%"))

            (harness.pace as TestPace).held {
                ann.core.publisher.submitScenes("gpu", mapOf(SMALL to gpu("55%")), settle = 1.minutes)
                ann.sees(room, annId, gpu("55%"))
                ann.core.publisher.submitScenes("gpu", mapOf(SMALL to gpu("70%")), settle = 1.minutes)
                ann.sees(room, annId, gpu("70%"))
                bob.sees(room, annId, gpu("41%"))
            }

            bob.sees(room, annId, gpu("70%"))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun twoDevicesWithTheSameSceneWriteItOnceAndItStaysWhenTheWriterLeaves() = scenario {
        try {
            val (ann, bob) = harness.people("Ann", "Bob")
            val layout =
                Layout(
                    detail = listOf(
                        widget(SMALL),
                        widget(SMALL).copy(place = Place(col = 2, cols = 2, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_cpu"))),
                    ),
                )
            ann.showTile(layout, "gpu", "cpu")
            val room = ann.createRoom("Friends")
            val annId = ann.account()
            bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val desk = harness.device("desk")
            desk.joinAccountOf(ann)
            desk.awaitModel { it.cards[room] != null }
            val annDevice = ann.deviceId()
            val deskDevice = desk.deviceId()

            desk.draw("41%")
            ann.sees(room, annId, gpu("41%"))
            ann.draw("41%")
            ann.core.publisher.submitScenes("cpu", mapOf(SMALL to gpu("7%")))
            bob.awaitWriters(room, "cpu") { annDevice in it }
            bob.sees(room, annId, gpu("41%"))
            assertEquals(setOf(deskDevice), bob.writers(room, "gpu"))

            ann.core.identity.revoke(deskDevice)

            bob.awaitWriters(room, "gpu") { annDevice in it }
            bob.sees(room, annId, gpu("41%"))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aLookReachesOnlyTheRoomWithItsRowsFromOneDeviceAlsoAfterARestart() = scenario {
        try {
            val ann = harness.device("Ann", collector = charge(0.8f))
            val bob = harness.device("Bob")
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            val both = ann.createRoom("Both")
            val one = ann.createRoom("One")
            val desk = harness.device("desk", collector = charge(0.4f))
            desk.joinAccountOf(ann)
            for (room in listOf(both, one)) {
                bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
                desk.awaitModel { it.cards[room] != null }
            }
            val annId = ann.account()
            val annDevice = ann.deviceId()
            val rows = listOf(annDevice, desk.deviceId()).map { ElementRef(element = "battery", device = it.bytes) }
            fun card(refs: List<ElementRef>) = Layout(
                detail = listOf(
                    Widget(
                        place = Place(cols = 2, rows = 1),
                        battery = BatteryTile(devices = refs.map { it.device }),
                        drawn = SceneTile(ref = ElementRef(element = "tile_rows", device = annDevice.bytes)),
                    ),
                ),
            )
            ann.editAccount(null) {
                it.copy(
                    main_card = it.main_card?.copy(layout = card(rows)),
                    room_cards = mapOf(one.bytes.hex() to checkNotNull(it.main_card).copy(layout = card(rows.drop(1)))),
                    tiles = mapOf("rows" to TileProgram(code = "tile({ render: () => [text('look', 0, 0, 12)] });", source = "source({ look: 'battery' });")),
                )
            }
            bob.awaitModel { it.lookOf(both, annId)?.refs == rows }

            ann.kill()
            desk.editAccount(null) { it.copy(tiles = mapOf("rows" to TileProgram(code = "tile({ render: () => { throw new Error('no'); } });"))) }
            val back = harness.device("Ann again", home = ann.home, collector = charge(0.7f))
            back.awaitModel { it.me != null }
            bob.awaitModel { model ->
                val charge = model.cards[both]?.get(annId)?.elements?.get(annDevice)?.get(ElementId("battery"))?.battery?.level
                charge == 0.7f
            }
            val before = bob.revs(both, "rows")
            back.core.publisher.resend(one)
            back.core.publisher.resend(both)
            bob.awaitPasses(pass = {}, probe = { bob.revs(both, "rows") }, done = { it.isNotEmpty() && it != before })

            assertEquals(rows, bob.awaitModel { it.lookOf(both, annId) != null }.lookOf(both, annId)?.refs)
            assertEquals(setOf(annDevice), bob.writers(both, "rows"))
            assertEquals(emptySet(), bob.writers(one, "rows"))
        } finally {
            harness.stopDevices()
        }
    }

    private fun charge(level: Float) = object : Collector {
        override val changes = emptyFlow<Unit>()

        override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "battery", battery = Battery(level = level)))

        override fun incognitoStarted(at: Instant) = Unit
    }

    @Test
    fun aNewLabelAndColorOfATileRedrawItsLook() = scenario {
        val ann = harness.device("Ann", collector = charge(0.8f))
        val bob = harness.device("Bob")
        ann.createAccount("Ann")
        bob.createAccount("Bob")
        val room = ann.createRoom("Both")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val annId = ann.account()
        val annDevice = ann.deviceId()
        val tile = Widget(
            place = Place(cols = 2, rows = 1),
            battery = BatteryTile(devices = listOf(annDevice.bytes)),
            drawn = SceneTile(ref = ElementRef(element = "tile_rows", device = annDevice.bytes)),
        )
        val code = "tile({ render: ({ data }) => [text(data.label + ' ' + data.color, 0, 0, 12)] });"
        ann.editAccount(null) {
            it.copy(
                main_card = it.main_card?.copy(layout = Layout(detail = listOf(tile))),
                tiles = mapOf("rows" to TileProgram(code = code, source = "source({ look: 'battery' });")),
            )
        }
        bob.awaitModel { it.lookText(room, annId) == "undefined undefined" }

        val dressed = tile.copy(label = "Desk", color = Color.COLOR_PRIMARY_CONTAINER)
        ann.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(dressed)))) }
        bob.awaitModel { it.lookText(room, annId) == "Desk primaryContainer" }
    }

    @Test
    fun theLabelOfOneRoomNeverReachesARoomThatLabelsTheTileOtherwiseAlsoAfterARestart() = scenario {
        try {
            val ann = harness.device("Ann", collector = charge(0.8f))
            val bob = harness.device("Bob")
            ann.createAccount("Ann")
            bob.createAccount("Bob")
            val family = ann.createRoom("Family")
            val work = ann.createRoom("Work")
            for (room in listOf(family, work)) bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
            val annId = ann.account()
            val annDevice = ann.deviceId()
            fun labelled(label: String) = Layout(
                detail = listOf(
                    Widget(
                        label = label,
                        place = Place(cols = 2, rows = 1),
                        battery = BatteryTile(devices = listOf(annDevice.bytes)),
                        drawn = SceneTile(ref = ElementRef(element = "tile_rows", device = annDevice.bytes)),
                    ),
                ),
            )
            val code = "tile({ render: ({ data }) => [text(data.label, 0, 0, 12)] });"
            suspend fun TestDevice.label(main: String, inWork: String) = editAccount(null) {
                it.copy(
                    main_card = it.main_card?.copy(layout = labelled(main)),
                    room_cards = mapOf(work.bytes.hex() to checkNotNull(it.main_card).copy(layout = labelled(inWork))),
                    tiles = mapOf("rows" to TileProgram(code = code, source = "source({ look: 'battery' });")),
                )
            }
            ann.label("Bedroom", inWork = "Laptop")
            bob.awaitModel { it.lookText(family, annId) == "Bedroom" }
            assertEquals(emptySet(), bob.writers(work, "rows"))
            assertNull(ann.awaitModel { it.lookText(family, annId) == "Bedroom" }.lookText(work, annId))

            ann.kill()
            val back = harness.device("Ann again", home = ann.home, collector = charge(0.7f))
            back.awaitModel { it.me != null }
            val before = bob.revs(family, "rows")
            back.core.publisher.resend(work)
            back.core.publisher.resend(family)
            bob.awaitPasses(pass = {}, probe = { bob.revs(family, "rows") }, done = { it.isNotEmpty() && it != before })
            assertEquals(emptySet(), bob.writers(work, "rows"))

            back.label("Laptop", inWork = "Laptop")
            bob.awaitModel { it.lookText(family, annId) == "Laptop" && it.lookText(work, annId) == "Laptop" }
            back.label("Bedroom", inWork = "Laptop")
            bob.awaitModel { it.lookText(family, annId) == "Bedroom" && it.lookText(work, annId) == null }
        } finally {
            harness.stopDevices()
        }
    }

    private fun AppModel.lookText(room: RoomId, author: AccountId): String? =
        cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("tile_rows")]?.scene }
            ?.drawings?.singleOrNull()?.scene?.nodes?.singleOrNull()?.text?.text

    private fun AppModel.lookOf(room: RoomId, author: AccountId): LookRows? =
        cards[room]?.get(author)?.elements.orEmpty().values.firstNotNullOfOrNull { it[ElementId("tile_rows")]?.scene }?.drawings?.singleOrNull()?.look

    companion object {
        @JvmField
        @ClassRule
        val harness = NextHarness(pace = TestPace())
    }
}
