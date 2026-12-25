package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.builtin.builtinBatteryScene
import app.fresence.card.builtin.builtinMusicScene
import app.fresence.card.builtin.loadSceneStrings
import app.fresence.card.scene.NodeKind
import app.fresence.card.scene.ScenePlayer
import app.fresence.card.scene.SceneTime
import app.fresence.card.scene.at
import app.fresence.card.scene.filled
import app.fresence.card.scene.rememberSceneTexts
import app.fresence.card.scene.sceneMeasure
import app.fresence.card.scene.sceneOf
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.client.tiles.TileGuide
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.desktop.api.ApiScenes
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Num
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneText
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.util.Base64
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.scene.Num as PlayerNum
import app.fresence.card.scene.Scene as PlayerScene
import app.fresence.card.scene.SceneNode as PlayerNode

private const val DRAWN_AT = 1_794_312_000_000L
private const val CASES = "../../../protocol/tests/cases/scene"

// tools/run/shell-render --compare turns this name into a path on its own host: the render may run on another one.
private const val ART = "art.png"

// The zoom and the margin of tools/run/shell-render.qml.
private const val ZOOM = 3
private const val MARGIN = 8
private val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)

/** The input of `tools/run/shell-render --compare`: example, case and built-in scenes for the shell and their pictures by the app. */
class ShellCompareScenes {
    @Test
    fun drawAtRest() {
        val out = File(checkNotNull(System.getProperty("render.dir")), "shell-compare")
        out.deleteRecursively()
        val pictures = File(out, "compose").apply { mkdirs() }
        val art = artwork()
        File(out, ART).writeBytes(art)
        val images = mapOf(ART to BitmapPainter(Image.makeFromEncoded(art).toComposeImageBitmap()))
        val shell = mutableMapOf<String, JsonElement>()
        val encoder = ApiScenes()
        fun add(name: String, scene: PlayerScene, json: JsonElement) {
            val file = name.replace(Regex("[^A-Za-z0-9._-]+"), "-")
            check(file !in shell) { "two scenes are named $file" }
            shell[file] = json
            for ((theme, dark) in listOf("light" to false, "dark" to true)) {
                File(pictures, "$file-$theme.png").writeBytes(picture(scene, dark, images))
            }
        }
        for ((name, wire) in (examples() + cases()).flatMap { (name, scene) -> sides(name, scene) }) {
            val frozen = wire.frozen()
            val scene = sceneOf(frozen) ?: continue
            add(name, scene, checkNotNull(encoder.of(frozen, own = false)).json)
        }
        for ((name, scene) in handmade() + builtins()) {
            add(name, scene, encoder.built(scene).json)
        }
        File(out, "scenes.json").writeText(Json.encodeToString(JsonObject.serializer(), JsonObject(shell)))
    }
}

// Asymmetric and wider than tall, so a flip, a stretch or another crop shows.
private fun artwork(): ByteArray {
    val surface = Surface.makeRasterN32Premul(320, 220)
    val canvas = surface.canvas
    fun paint(argb: Long) = Paint().apply { color = argb.toInt() }
    canvas.clear(0xFF1D6F8A.toInt())
    canvas.drawRect(Rect.makeXYWH(0f, 150f, 320f, 70f), paint(0xFF2F4B2A))
    canvas.drawCircle(96f, 84f, 52f, paint(0xFFF2B134))
    canvas.drawRect(Rect.makeXYWH(190f, 40f, 70f, 140f), paint(0xFFC8453A))
    canvas.drawRect(Rect.makeXYWH(0f, 0f, 36f, 36f), paint(0xFFFFFFFF))
    return checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
}

private fun node(
    id: String,
    kind: NodeKind,
    nums: Map<String, Float>,
    words: Map<String, String> = emptyMap(),
    clip: PlayerNode? = null,
    file: String? = null,
    lines: Int = 0,
) = PlayerNode(id, kind, nums.mapValues { PlayerNum.Rest(it.value) }, words, emptyMap(), emptyList(), clip, file = file, lines = lines)

private fun handmade(): List<Pair<String, PlayerScene>> {
    val width = sceneSpan(2)
    val height = sceneSpan(2)
    fun photo(id: String, x: Float, y: Float, w: Float, h: Float, saturation: Float = 1f, clip: PlayerNode? = null) =
        node(id, NodeKind.PICTURE, mapOf("x" to x, "y" to y, "w" to w, "h" to h, "saturation" to saturation), clip = clip, file = ART)
    val round = node("round", NodeKind.SHAPE, mapOf("w" to 60f, "h" to 60f), mapOf("shape" to "circle"))
    val photos = listOf(
        photo("plain", width * 0.27f, height * 0.27f, 64f, 64f),
        photo("grey", width * 0.73f, height * 0.27f, 64f, 40f, saturation = 0f),
        photo("round", width * 0.27f, height * 0.73f, 60f, 60f, clip = round),
        photo("tall", width * 0.73f, height * 0.73f, 36f, 64f, saturation = 0.5f),
    )
    fun text(id: String, y: Float, align: String, x: Float, value: String) = node(
        id,
        NodeKind.TEXT,
        mapOf("x" to x, "y" to y, "size" to 14f, "maxW" to width - 24f),
        mapOf("text" to value, "face" to "body", "align" to align, "fill" to "onSurface"),
        lines = 2,
    )
    val texts = listOf(
        text("start", 12f, "start", 12f, "A walk by the river and back again before the rain"),
        text("center", height / 2 - 14f, "center", width / 2, "The cat sleeps on the keyboard and will not get up"),
        text("cut", height - 40f, "end", width - 12f, "Three lines of words will not fit here so the second one has to be cut somewhere"),
    )
    return listOf(
        "hand picture" to PlayerScene(width, height, "surfaceContainerHighest", photos),
        "hand two-lines" to PlayerScene(width, height, "surfaceContainerHighest", texts),
    )
}

private fun builtins(): List<Pair<String, PlayerScene>> = runBlocking {
    val strings = loadSceneStrings()
    val measure = sceneMeasure()
    val now = Instant.fromEpochMilliseconds(DRAWN_AT)

    fun row(kind: DeviceKind, level: Float, charging: Boolean = false, stale: Boolean = false): BatteryRow {
        val id = DeviceId(kind.name.encodeUtf8())
        val element = Element(id = "battery", battery = Battery(level = level, charging = charging))
        return BatteryRow(DeviceLabel(id, kind, null), ResolvedElement(id, element, if (stale) now - 3.hours else now, stale))
    }

    fun battery(cols: Int, rows: Int, devices: List<BatteryRow>): PlayerScene {
        val view = WidgetView(
            Widget(place = Place(cols = cols, rows = rows), battery = BatteryTile()),
            WidgetState.Shown(emptyMap(), null, offline = false),
            null,
            devices,
        )
        return checkNotNull(builtinBatteryScene(view, strings, measure, now))
    }

    fun music(cols: Int, rows: Int, media: Media?, forms: List<Form> = emptyList()): PlayerScene {
        val id = DeviceId("player".encodeUtf8())
        val elements = media?.let { mapOf(MEDIA_ELEMENT to ResolvedElement(id, Element(id = MEDIA_ELEMENT, media = it), now, false)) }.orEmpty()
        val view = WidgetView(
            Widget(place = Place(cols = cols, rows = rows), media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT)), forms = forms),
            WidgetState.Shown(elements, null, offline = false),
            null,
        )
        return checkNotNull(builtinMusicScene(view, coverPath = { ART }, strings, measure, now))
    }

    val phone = row(DeviceKind.DEVICE_KIND_PHONE, 0.6f, charging = true)
    val devices = listOf(
        phone,
        row(DeviceKind.DEVICE_KIND_LAPTOP, 0.12f),
        row(DeviceKind.DEVICE_KIND_TABLET, 0.95f, stale = true),
    )
    val track = Media(
        title = "Paper Lanterns Over The Harbour",
        artist = "The Invented Band",
        kind = MediaKind.MEDIA_KIND_MUSIC,
        playing = false,
        art_url = "https://art.invalid/cover.png",
        length = 243.seconds.toWire(),
        position = 81.seconds.toWire(),
    )
    val batteries = listOf(1 to 1, 2 to 1, 2 to 2).map { (cols, rows) -> "built battery one ${cols}x$rows" to battery(cols, rows, listOf(phone)) } +
        listOf(2 to 1, 2 to 2, 4 to 1, 4 to 2).map { (cols, rows) -> "built battery list ${cols}x$rows" to battery(cols, rows, devices) }
    val players = sizes.map { (cols, rows) -> "built music ${cols}x$rows" to music(cols, rows, track) }
    val records = sizes.map { (cols, rows) -> "built music vinyl ${cols}x$rows" to music(cols, rows, track, listOf(Form.FORM_VINYL)) }
    val bare = listOf(
        "built music artless 2x2" to music(2, 2, track.copy(art_url = "")),
        "built music idle 2x1" to music(2, 1, null),
        "built music idle 2x2" to music(2, 2, null),
    )
    batteries + players + records + bare
}

private fun <T> TileResult<T>.value(): T = (this as? TileResult.Ok<T>)?.value ?: error("tile: $this")

private fun examples(): List<Pair<String, Scene>> = runBlocking {
    TileGuide.examples.flatMap { key ->
        val runner = TileRunner(key, checkNotNull(TileGuide.example(key)), TileGuide.exampleSource(key))
        val states = runner.states(DRAWN_AT).value()
        sizes.flatMap { (cols, rows) ->
            (listOf("sample" to null) + states.toList()).map { (state, data) ->
                "$key ${cols}x$rows $state" to runner.render(TileInput(cols, rows, DRAWN_AT, data)).value()
            }
        }
    }
}

private fun cases(): List<Pair<String, Scene>> = File(CASES).listFiles { file -> file.extension == "json" }.orEmpty().sorted().map { file ->
    val case = Json.parseToJsonElement(file.readText()).jsonObject
    fun bytes(of: JsonObject) = Base64.getDecoder().decode(of.getValue("wire").jsonPrimitive.content)
    val pad = case["pad"]?.jsonObject
    var wire = bytes(case)
    if (pad != null) repeat(pad.getValue("count").jsonPrimitive.content.toInt()) { wire += bytes(pad) }
    "case ${file.nameWithoutExtension}" to Scene.ADAPTER.decode(wire)
}

private fun sides(name: String, scene: Scene): List<Pair<String, Scene>> {
    val back = scene.back ?: return listOf(name to scene)
    val turned = scene.copy(plate = back.plate.ifEmpty { scene.plate }, nodes = back.nodes, back = null)
    return listOf(name to scene, "$name back" to turned)
}

// Both players read the wall clock, so whatever depends on it is settled here.
private fun Scene.frozen(): Scene = copy(nodes = nodes.map { it.frozen() }, back = back?.let { it.copy(nodes = it.nodes.map { node -> node.frozen() }) })

private fun Num.frozen(): Num {
    val span = span ?: return this
    return Num(value_ = PlayerNum.Span(span.from, span.to, span.start_ms, span.end_ms).at(SceneTime(wallMs = DRAWN_AT)))
}

private fun SceneText.frozen() = copy(text = filled(text, SceneTime(wallMs = DRAWN_AT)), size = size?.frozen(), max_w = max_w?.frozen())

private fun SceneNode.frozen(): SceneNode = copy(
    x = x?.frozen(),
    y = y?.frozen(),
    alpha = alpha?.frozen(),
    rotate = rotate?.frozen(),
    scale = scale?.frozen(),
    clip = clip?.frozen(),
    group = group?.let { it.copy(children = it.children.map { child -> child.frozen() }) },
    shape = shape?.let {
        it.copy(w = it.w?.frozen(), h = it.h?.frozen(), width = it.width?.frozen(), trim = it.trim.map { num -> num.frozen() }, angle = it.angle?.frozen())
    },
    line = line?.let { it.copy(width = it.width?.frozen(), width2 = it.width2?.frozen(), floor = it.floor?.frozen()) },
    goo = goo?.let {
        it.copy(
            blobs = it.blobs.map { num -> num.frozen() },
            blend = it.blend?.frozen(),
            floor = it.floor?.frozen(),
            wave = it.wave?.frozen(),
            speed = it.speed?.frozen(),
            inset = it.inset?.frozen(),
        )
    },
    liquid = liquid?.let { it.copy(level = it.level?.frozen(), amp = it.amp?.frozen(), length = it.length?.frozen(), speed = it.speed?.frozen()) },
    text = text?.frozen(),
    icon = icon?.frozen(),
)

private fun picture(scene: PlayerScene, dark: Boolean, images: Map<String, Painter>): ByteArray {
    val width = scene.width * ZOOM
    val height = scene.height * ZOOM
    val canvas = ImageComposeScene((width + 2 * MARGIN).roundToInt(), (height + 2 * MARGIN).roundToInt(), Density(1f)) {
        MaterialTheme(colorScheme = fallbackColorScheme(dark)) {
            val colors = MaterialTheme.colorScheme
            val texts = rememberSceneTexts()
            // SceneStill loads no pictures.
            val player = remember(texts) {
                ScenePlayer(texts).apply {
                    show(scene, colors, DRAWN_AT, animate = false)
                    hang(images, animate = false)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                Spacer(
                    Modifier.offset(MARGIN.dp, MARGIN.dp).requiredSize(width.dp, height.dp).clipToBounds().drawBehind {
                        drawRect(player.plateColor())
                        player.draw(this)
                    },
                )
            }
        }
    }
    return try {
        checkNotNull(canvas.render().encodeToData(EncodedImageFormat.PNG)).bytes
    } finally {
        canvas.close()
    }
}
