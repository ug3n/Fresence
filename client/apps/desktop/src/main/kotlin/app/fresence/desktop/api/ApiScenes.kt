package app.fresence.desktop.api

import app.fresence.card.builtin.SceneStrings
import app.fresence.card.builtin.builtinBatteryScene
import app.fresence.card.builtin.builtinMusicScene
import app.fresence.card.builtin.loadSceneStrings
import app.fresence.card.scene.LoopEase
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.Num
import app.fresence.card.scene.Scene
import app.fresence.card.scene.SceneNode
import app.fresence.card.scene.sceneMeasure
import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.WidgetKind
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.WidgetView
import app.fresence.protocol.ApiLoop
import app.fresence.protocol.ApiLoopEase
import app.fresence.protocol.ApiNum
import app.fresence.protocol.ApiScene
import app.fresence.protocol.ApiSceneBack
import app.fresence.protocol.ApiSceneGoo
import app.fresence.protocol.ApiSceneGroup
import app.fresence.protocol.ApiSceneLine
import app.fresence.protocol.ApiSceneLiquid
import app.fresence.protocol.ApiSceneNode
import app.fresence.protocol.ApiScenePath
import app.fresence.protocol.ApiScenePicture
import app.fresence.protocol.ApiSceneShape
import app.fresence.protocol.ApiSceneText
import app.fresence.protocol.ApiSpan
import app.fresence.protocol.ApiTap
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.Tap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import java.util.WeakHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.Scene as WireScene

internal class EncodedScene(val scene: ApiScene) {
    @OptIn(ExperimentalSerializationApi::class)
    val json: JsonElement = JsonUnquotedLiteral(ProtocolJson.encodeToString(ApiScene.serializer(), scene))
}

private class Converted(val scene: EncodedScene?)

private data class BuiltinKit(val strings: SceneStrings, val measure: (text: String, face: String) -> Float)

private val PARKED_FOR = 500.milliseconds
private val UNWATCHED_AFTER = 10.seconds

private class Charging(val since: Instant?, val seen: Instant)

// A player sweeps on the move from a parked scene to the next one, so a device that just started to charge is parked first.
private class ChargeSweeps {
    private val devices = HashMap<Pair<RoomId, DeviceId>, Charging>()

    @Synchronized
    fun parked(room: RoomId, rows: List<BatteryRow>, now: Instant): Set<DeviceId> = rows.mapNotNull { row ->
        val device = row.device.device
        val last = devices[room to device]?.takeIf { now - it.seen < UNWATCHED_AFTER }
        val since = when {
            row.element?.element?.battery?.charging != true -> null
            last == null -> Instant.DISTANT_PAST
            else -> last.since ?: now
        }
        devices[room to device] = Charging(since, now)
        device.takeIf { since != null && now - since < PARKED_FOR }
    }.toSet()
}

// The state is rebuilt every second and a tile repeats in every room it is shown in, so a scene is converted and encoded once.
internal class ApiScenes(private val cover: (url: String) -> String? = { null }) {
    private val mine = WeakHashMap<WireScene, Converted>()
    private val others = WeakHashMap<WireScene, Converted>()
    private val loading = Mutex()
    private val sweeps = ChargeSweeps()

    @Volatile private var kit: BuiltinKit? = null

    /** Until this returns, [builtin] draws nothing. */
    suspend fun loadBuiltins() = loading.withLock {
        if (kit == null) kit = BuiltinKit(loadSceneStrings(), sceneMeasure())
    }

    /** The scene of a tile the app draws itself; null for a `kind` or a form that has none. */
    fun builtin(room: RoomId, view: WidgetView, kind: WidgetKind, now: Instant): EncodedScene? {
        val (strings, measure) = kit ?: return null
        return when (kind) {
            WidgetKind.BATTERY -> builtinBatteryScene(view, strings, measure, now, sweeps.parked(room, view.batteries, now))
            WidgetKind.MEDIA -> builtinMusicScene(view, cover, strings, measure, now)
            else -> null
        }?.let(::built)
    }

    /** Null when the app draws no scene from `wire`. Only the user's own tiles keep their taps. */
    @Synchronized
    fun of(wire: WireScene, own: Boolean): EncodedScene? =
        (if (own) mine else others).getOrPut(wire) { Converted(sceneOf(wire)?.let { EncodedScene(it.toApi(taps = own)) }) }.scene

    /** A scene the app built itself, which may hold what [sceneOf] never lets in from the network. */
    fun built(scene: Scene): EncodedScene = EncodedScene(scene.toApi(taps = true))
}

private fun Scene.toApi(taps: Boolean) = ApiScene(
    width = width.exact(),
    height = height.exact(),
    plate = plate,
    nodes = nodes.map { it.toApi(taps) },
    tap = tap?.takeIf { taps }?.toApi(),
    back = back?.let { back -> ApiSceneBack(plate = back.plate, nodes = back.nodes.map { it.toApi(taps) }) },
)

private fun SceneNode.toApi(taps: Boolean): ApiSceneNode {
    fun num(key: String) = nums[key]?.toApi()
    fun body() = ApiSceneText(
        text = words["text"],
        face = words["face"],
        size = num("size"),
        maxW = num("maxW"),
        align = words["align"],
        base = words["base"],
        lines = lines.takeIf { it > 0 && kind == NodeKind.TEXT }?.toLong(),
        lineHeight = lineHeight?.takeIf { kind == NodeKind.TEXT }?.exact(),
    )
    return ApiSceneNode(
        id = id,
        x = num("x"),
        y = num("y"),
        alpha = num("alpha"),
        rotate = num("rotate"),
        scale = num("scale"),
        delay = (nums["delay"] as? Num.Rest)?.value?.exact(),
        fill = words["fill"],
        fill2 = words["fill2"],
        out = true.takeIf { words["out"] == "true" },
        clip = clip?.toApi(taps),
        tap = tap?.takeIf { taps }?.toApi(),
        group = if (kind == NodeKind.GROUP) ApiSceneGroup(children.map { it.toApi(taps) }) else null,
        shape = if (kind == NodeKind.SHAPE) {
            ApiSceneShape(
                shape = words["shape"],
                w = num("w"),
                h = num("h"),
                width = num("width"),
                stroke = words["stroke"],
                trim = lists["trim"]?.map { it.toApi() },
                gradient = words["gradient"],
                angle = num("angle"),
            )
        } else {
            null
        },
        path = if (kind == NodeKind.PATH) ApiScenePath(d = words["d"]) else null,
        line = if (kind == NodeKind.LINE) {
            ApiSceneLine(
                points = lists["points"]?.mapNotNull { (it as? Num.Rest)?.value?.exact() },
                width = num("width"),
                width2 = num("width2"),
                floor = num("floor"),
                straight = true.takeIf { words["smooth"] == "false" },
            )
        } else {
            null
        },
        goo = if (kind == NodeKind.GOO) {
            ApiSceneGoo(
                blobs = lists["blobs"]?.map { it.toApi() },
                blend = num("blend"),
                floor = num("floor"),
                wave = num("wave"),
                speed = num("speed"),
                inset = num("inset"),
            )
        } else {
            null
        },
        liquid = if (kind == NodeKind.LIQUID) ApiSceneLiquid(level = num("level"), amp = num("amp"), length = num("length"), speed = num("speed")) else null,
        text = if (kind == NodeKind.TEXT) body() else null,
        icon = if (kind == NodeKind.ICON) body() else null,
        picture = if (kind == NodeKind.PICTURE) ApiScenePicture(path = file, w = num("w"), h = num("h"), saturation = num("saturation")) else null,
    )
}

private fun Num.toApi(): ApiNum = when (this) {
    is Num.Rest -> JsonPrimitive(value.exact())
    is Num.Loop -> tagged("loop", ApiLoop.serializer(), ApiLoop(ease.toApi(), keys.map { it.exact() }, phase.exact(), seconds.exact()))
    is Num.Span -> tagged("span", ApiSpan.serializer(), ApiSpan(endMs = endMs, from = from.exact(), startMs = startMs, to = to.exact()))
}

private fun <T> tagged(tag: String, serializer: KSerializer<T>, value: T) = JsonObject(mapOf(tag to ProtocolJson.encodeToJsonElement(serializer, value)))

private fun LoopEase.toApi(): ApiLoopEase? = when (this) {
    LoopEase.SMOOTH -> null
    LoopEase.LINEAR -> ApiLoopEase.LINEAR
    LoopEase.STEP -> ApiLoopEase.STEP
}

// The bounds do not check a tap's number, and a line cannot carry one that is not finite.
private fun Tap.toApi(): ApiTap? = if (number?.isFinite() == false) null else ApiTap(act = act, friends = true.takeIf { friends }, number = number, text = text)
