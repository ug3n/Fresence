package app.fresence.widget

import app.fresence.card.scene.sceneSpan
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.MemberCard
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookRows
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.LookRows
import fresence.content.v1.Num
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneSizes
import fresence.content.v1.SceneText
import fresence.content.v1.SceneTile
import fresence.content.v1.Tap
import fresence.content.v1.Widget
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant

internal const val WATER = "water"
internal val OwnWater = "${Cast.me.bytes.hex()}/$WATER"
internal val TheosWater = "${Cast.theo.bytes.hex()}/$WATER"

internal fun waterScene(vararg taps: Tap, plate: String = "primary", text: String = "4", cols: Int = 2, rows: Int = 2) = Scene(
    version = 1,
    width = sceneSpan(cols),
    height = sceneSpan(rows),
    plate = plate,
    nodes = listOf(SceneNode(id = "count", x = Num(value_ = 40f), y = Num(value_ = 40f), text = SceneText(text = text, size = Num(value_ = 30f)))) +
        taps.mapIndexed { i, tap ->
            SceneNode(
                id = "button$i",
                x = Num(value_ = 40f + 60 * i),
                y = Num(value_ = 100f),
                fill = "onPrimary",
                shape = SceneShape(shape = "circle", w = Num(value_ = 40f), h = Num(value_ = 40f)),
                tap = tap,
            )
        },
)

internal fun AppModel.withOwnTile(vararg scenes: Scene): AppModel = withOwnLayout(tileLayout(), drawn(Cast.myDevice, scenes))

/** A battery tile with a look that is drawn as [scenes]; with none of them the plain tile shows. */
internal fun AppModel.withOwnLook(vararg scenes: Scene, readAt: Instant = now): AppModel {
    val device = Cast.myDevice
    val tile = Widget(
        battery = BatteryTile(devices = listOf(device.bytes)),
        drawn = SceneTile(ref = ElementRef(element = "tile_$WATER", device = device.bytes)),
        place = Place(cols = 2, rows = 2),
    )
    val reading = Element(id = "battery", observed_at = readAt.toJavaInstant(), valid_for = 1.days.toJavaDuration(), battery = Battery(level = 0.5f))
    val drawing = drawn(device, scenes, lookRows(checkNotNull(tile.lookRefs), now) { reading }).getValue(device)
    return withOwnLayout(Layout(detail = listOf(tile)), mapOf(device to drawing + (ElementId(reading.id) to reading)))
}

private fun AppModel.withOwnLayout(layout: Layout, elements: Map<DeviceId, Map<ElementId, Element>>): AppModel {
    val me = checkNotNull(me)
    val card = checkNotNull(me.content.main_card).copy(layout = layout)
    return copy(me = me.copy(content = me.content.copy(main_card = card))).withCard(Cast.me, MemberCard(Card(), 1, elements))
}

internal fun AppModel.withFriendTile(vararg scenes: Scene): AppModel {
    val card = cards.getValue(Cast.friends).getValue(Cast.theo)
    return withCard(Cast.theo, card.copy(card = card.card.copy(layout = tileLayout()), elements = drawn(Cast.theoPc, scenes)))
}

private fun tileLayout() = Layout(detail = listOf(Widget(scene = SceneTile(ref = ElementRef(element = "tile_$WATER")), place = Place(cols = 2, rows = 2))))

private fun drawn(device: DeviceId, scenes: Array<out Scene>, look: LookRows? = null): Map<DeviceId, Map<ElementId, Element>> {
    val drawings = scenes.map { scene -> SceneDrawing(cols = colsOf(scene), rows = rowsOf(scene), scene = scene, look = look) }
    val element = Element(
        id = "tile_$WATER",
        observed_at = now.toJavaInstant(),
        valid_for = 1.days.toJavaDuration(),
        scene = SceneSizes(drawings),
    )
    return mapOf(device to mapOf(ElementId(element.id) to element))
}

private fun colsOf(scene: Scene) = (1..4).first { sceneSpan(it) == scene.width }

private fun rowsOf(scene: Scene) = (1..4).first { sceneSpan(it) == scene.height }

private fun AppModel.withCard(account: AccountId, card: MemberCard) = copy(cards = cards + (Cast.friends to cards.getValue(Cast.friends) + (account to card)))
