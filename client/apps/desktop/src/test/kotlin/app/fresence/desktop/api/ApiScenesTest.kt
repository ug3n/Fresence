package app.fresence.desktop.api

import app.fresence.model.AccountContent
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.sceneElement
import app.fresence.protocol.ApiReply
import app.fresence.protocol.ApiResult
import app.fresence.protocol.ApiScene
import app.fresence.protocol.ApiTile
import app.fresence.protocol.ProtocolJson
import app.fresence.protocol.SCENE_VERSION
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Num
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.ScenePath
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneTile
import fresence.content.v1.Tap
import fresence.content.v1.Widget
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

internal val cup = Widget(id = "w1", scene = SceneTile(ref = ElementRef(element = "${TILE_PREFIX}cup")), place = Place(cols = 2, rows = 1))

internal val add = Tap(act = "add", number = 1.0)

internal fun dot(tap: Tap? = null, x: Float = 10f) = SceneNode(shape = SceneShape(shape = "circle", w = Num(value_ = 8f)), x = Num(value_ = x), tap = tap)

internal fun drawn(scene: Scene) = checkNotNull(sceneElement("cup", listOf(SceneDrawing(cols = 2, rows = 2, scene = scene, observed_at = NOW))))

private fun friendWith(scene: Scene, widget: Widget = cup) = model(theirCard(widget, elements = listOf(drawn(scene))))

internal fun AppModel.withMyTile(scene: Scene, widget: Widget = cup, drawnBy: DeviceId = checkNotNull(me).device): AppModel {
    val me = checkNotNull(me)
    val element = drawn(scene)
    val ids = listOf(me.device, drawnBy).distinct()
    val devices = ids.map { Device(device_id = it.bytes, name = "desk", kind = DeviceKind.DEVICE_KIND_DESKTOP) }
    val card = Card(name = "Me", layout = Layout(row = listOf(widget)))
    return copy(
        me = me.copy(
            devices = ids.map { DeviceView(it, DeviceName("desk"), DeviceKind.DEVICE_KIND_DESKTOP) },
            content = AccountContent(main_card = card, devices = devices),
        ),
        roomlessReadings = mapOf(drawnBy to mapOf(ElementId(element.id) to element)),
    )
}

private fun tile(model: AppModel, person: Int = 1, scenes: ApiScenes = ApiScenes()): ApiTile =
    apiRooms(model, NOW_KOTLIN, scenes).first().people[person].tiles.single()

private val ApiTile.drawing: ApiScene get() = ProtocolJson.decodeFromString(ApiScene.serializer(), checkNotNull(scene).toString())

class ApiScenesTest {
    @Test
    fun aFriendsTilesCarryNoTapsAndMineKeepThem() {
        val tappable = Scene(nodes = listOf(dot(add)), tap = null, back = SceneBack(nodes = listOf(dot(add))))
        val whole = Scene(nodes = listOf(dot()), tap = add)
        val both = friendWith(tappable).withMyTile(tappable)

        val mine = tile(both, person = 0).drawing
        val theirs = tile(both).drawing

        assertEquals(listOf("add", "add"), listOf(mine.nodes.single().tap?.act, mine.back?.nodes?.single()?.tap?.act))
        assertEquals(listOf(null, null), listOf(theirs.nodes.single().tap, theirs.back?.nodes?.single()?.tap))
        assertNull(tile(friendWith(whole)).drawing.tap)
        assertEquals(1.0, tile(model().withMyTile(whole), person = 0).drawing.tap?.number)
    }

    @Test
    fun aSceneOverTheBoundsLeavesTheTileWithNoScene() {
        val newer = tile(friendWith(Scene(version = SCENE_VERSION + 1, nodes = listOf(dot()))))
        val wide = tile(friendWith(Scene(width = 100_000f, nodes = listOf(dot()))))

        assertEquals(listOf("scene", "scene"), listOf(newer.type, wide.type))
        assertEquals(listOf(null, null), listOf(newer.scene, wide.scene))
    }

    @Test
    fun aNumberThatIsNotFiniteAndAPathTheAppWouldNotDrawAreNotInTheLine() {
        val broken = Scene(
            width = Float.NaN,
            nodes = listOf(dot(x = Float.POSITIVE_INFINITY), SceneNode(path = ScenePath(d = "M0 0 <script>"))),
        )
        val tapped = Scene(nodes = listOf(dot(Tap(act = "add", number = Double.NaN))), tap = null)
        val rooms = apiRooms(friendWith(broken).withMyTile(tapped), NOW_KOTLIN, ApiScenes())

        val line = ProtocolJson.encodeToString(ApiReply.serializer(), ApiReply(ok = ApiResult(rooms = rooms)))
        val theirs = rooms.first().people[1].tiles.single().drawing

        assertNull(theirs.nodes[0].x)
        assertNull(theirs.nodes[1].path?.d)
        assertNull(rooms.first().people[0].tiles.single().drawing.nodes.single().tap)
        assertEquals(false, listOf("NaN", "Infinity", "script").any { it in line })
    }

    @Test
    fun onlyMyOwnCustomTileCarriesTheNameIGaveIt() {
        val scene = Scene(nodes = listOf(dot()))
        val coffee = customTile("cup").copy(name = "Coffee")

        val people = apiRooms(friendWith(scene).withMyTile(scene), NOW_KOTLIN, customTiles = listOf(coffee)).first().people

        assertEquals(listOf("Coffee", null), people.map { it.tiles.single().name })
    }

    @Test
    fun aTileCarriesItsSizeAndTheSavedIdOnlyWhenItHasOne() {
        val scene = Scene(nodes = listOf(dot()))

        val saved = tile(friendWith(scene))
        val old = tile(friendWith(scene, cup.copy(id = "")))

        assertEquals(Triple("w1", 2, 1), Triple(saved.id, saved.cols, saved.rows))
        assertNull(old.id)
        assertNotNull(old.scene)
    }

    @Test
    fun aRequestWithoutScenesGetsNoneAndKeepsIdAndSize() {
        val tile = apiRooms(friendWith(Scene(nodes = listOf(dot()))), NOW_KOTLIN).single().people[1].tiles.single()

        assertNull(tile.scene)
        assertEquals("w1", tile.id)
    }

    @Test
    fun aSceneIsConvertedOnceForEveryRoomAndEveryState() {
        val card = theirCard(cup, elements = listOf(drawn(Scene(nodes = listOf(dot())))))
        val scenes = ApiScenes()

        val rooms = apiRooms(model(card, workTheo = card), NOW_KOTLIN, scenes)
        val again = tile(model(card), scenes = scenes)

        assertSame(rooms[0].people[1].tiles.single().scene, rooms[1].people[1].tiles.single().scene)
        assertSame(rooms[0].people[1].tiles.single().scene, again.scene)
        assertEquals(JsonPrimitive(10.0), again.drawing.nodes.single().x)
    }
}
