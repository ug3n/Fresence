package app.fresence.desktop.api

import app.fresence.client.pushed.PushReply
import app.fresence.client.pushed.PushedValue
import app.fresence.client.runtime.Logger
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.DeviceName
import app.fresence.model.DeviceView
import app.fresence.model.ElementId
import app.fresence.model.Me
import app.fresence.model.MemberCard
import app.fresence.model.MemberView
import app.fresence.model.PersonView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileTrouble
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.TileArt
import fresence.content.v1.Value
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString.Companion.encodeUtf8
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.toKotlinInstant

internal val NOW: Instant = Instant.parse("2026-12-22T18:00:00Z")
internal val NOW_KOTLIN = NOW.toKotlinInstant()

internal val ME = AccountId("me".encodeUtf8())
internal val THEO = AccountId("theo".encodeUtf8())
internal val FRIENDS = RoomId("friends".encodeUtf8())
internal val WORK = RoomId("work".encodeUtf8())
private val MINE = DeviceId("mine".encodeUtf8())
internal val THEIRS = DeviceId("theirs".encodeUtf8())

private fun card(name: String, device: DeviceId, widgets: List<Widget>, incognito: Incognito?) = Card(
    name = name,
    devices = listOf(Device(device_id = device.bytes, name = "desk", kind = DeviceKind.DEVICE_KIND_DESKTOP)),
    incognito = incognito,
    layout = Layout(row = widgets),
)

internal fun theirCard(vararg widgets: Widget, incognito: Incognito? = null, elements: List<Element> = emptyList()) =
    MemberCard(card("Theo", THEIRS, widgets.toList(), incognito), seq = 1, elements = mapOf(THEIRS to elements.associateBy { ElementId(it.id) }))

internal fun model(theo: MemberCard = theirCard(), workTheo: MemberCard? = null, roomName: String = "Friends"): AppModel {
    fun room(id: RoomId, name: String) = RoomView(
        id,
        RoomName(name),
        listOf(MemberView(ME, gone = false), MemberView(THEO, gone = false)),
        invites = emptyList(),
        updateNeeded = false,
        joining = false,
    )
    val theirDevices = listOf(DeviceView(THEIRS, DeviceName("desk"), DeviceKind.DEVICE_KIND_DESKTOP))
    val mine = card("Me", MINE, emptyList(), null)
    val devices = listOf(DeviceView(MINE, DeviceName("desk"), DeviceKind.DEVICE_KIND_DESKTOP))
    return AppModel.initial(Config()).copy(
        me = Me(ME, MINE, devices, AccountContent(main_card = mine), contentSeq = 1, incognito = null),
        rooms = listOfNotNull(room(FRIENDS, roomName), workTheo?.let { room(WORK, "Work") }),
        people = mapOf(THEO to PersonView(THEO, online = true, lastSeen = null, version = 1, devices = theirDevices)),
        cards = listOfNotNull(FRIENDS to mapOf(THEO to theo), workTheo?.let { WORK to mapOf(THEO to it) }).toMap(),
    )
}

internal class FakePushed(private val fail: (() -> Exception)? = null) : PushedPort {
    val set = mutableListOf<Triple<String, Value, Duration>>()
    val cleared = mutableListOf<String>()
    var reply = PushReply(onCard = false, hidden = false)
    var held = emptyList<PushedValue>()

    override suspend fun set(name: String, value: Value, lifetime: Duration): PushReply {
        fail?.let { throw it() }
        set += Triple(name, value, lifetime)
        return reply
    }

    override suspend fun clear(name: String) {
        fail?.let { throw it() }
        cleared += name
    }

    override fun live(): List<PushedValue> = held

    override fun reach(name: String): PushReply = reply
}

internal data class Acted(val tile: String, val act: String, val value: KnobValue?, val room: RoomId)

internal fun customTile(id: String, setup: TileSetup? = TileSetup(), trouble: TileTrouble? = null) =
    CustomTile(id = id, name = id, setup = setup, versions = emptyList(), wish = null, trouble = trouble)

internal class FakeTiles(tile: CustomTile = customTile("cup")) : TilePort {
    override val view = MutableStateFlow(CustomTilesView(listOf(tile)))
    override val canvases = MutableStateFlow(emptyMap<CanvasSlot, TileArt>())
    val acted = CopyOnWriteArrayList<Acted>()
    var takes = true
    var onAct: suspend () -> Unit = {}

    override suspend fun act(tile: String, act: String, value: KnobValue?, room: RoomId): Boolean {
        acted += Acted(tile, act, value, room)
        onAct()
        return takes
    }
}

internal object SilentLog : Logger {
    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
}
