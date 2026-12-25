package app.fresence.card.builtin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.media.SPIN_TURN_MS
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.scene.Scene
import app.fresence.card.scene.ScenePlayer
import app.fresence.card.scene.rememberSceneTexts
import app.fresence.card.scene.sceneMeasure
import app.fresence.card.scene.sceneSpan
import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.WidgetTile
import app.fresence.model.BatteryRow
import app.fresence.model.DeviceId
import app.fresence.model.DeviceLabel
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val Now = Instant.parse("2026-11-10T12:00:00Z")
private val Sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
private val Corner = RoundedCornerShape(28.dp)
private val PositionOnAWholeTurn = SPIN_TURN_MS.milliseconds * 7

private const val DENSITY = 2
private const val REACH = 2
private const val SAME = 6f
private const val WINDOW = 16

private class Drawing(val name: String, val view: WidgetView, val scene: Scene)

private fun cover(): ByteArray {
    val surface = Surface.makeRasterN32Premul(320, 220)
    fun paint(argb: Long) = Paint().apply { color = argb.toInt() }
    surface.canvas.clear(0xFF1D6F8A.toInt())
    surface.canvas.drawRect(Rect.makeXYWH(0f, 150f, 320f, 70f), paint(0xFF2F4B2A))
    surface.canvas.drawCircle(96f, 84f, 52f, paint(0xFFF2B134))
    surface.canvas.drawRect(Rect.makeXYWH(190f, 40f, 70f, 140f), paint(0xFFC8453A))
    return checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
}

private fun batteryRow(kind: DeviceKind, level: Float, charging: Boolean = false, offline: Boolean = false): BatteryRow {
    val id = DeviceId(kind.name.encodeUtf8())
    val element = Element(id = "battery", battery = Battery(level = level, charging = charging))
    return BatteryRow(DeviceLabel(id, kind, null), ResolvedElement(id, element, if (offline) Now - 3.hours else Now, offline))
}

private val PhoneCharging = batteryRow(DeviceKind.DEVICE_KIND_PHONE, 0.6f, charging = true)
private val LaptopLow = batteryRow(DeviceKind.DEVICE_KIND_LAPTOP, 0.12f)
private val TabletAway = batteryRow(DeviceKind.DEVICE_KIND_TABLET, 0.95f, offline = true)

private suspend fun batteryDrawings(tile: String, devices: List<BatteryRow>, sizes: List<Pair<Int, Int>>): List<Drawing> {
    val strings = loadSceneStrings()
    val measure = sceneMeasure()
    return sizes.map { (cols, rows) ->
        val widget = Widget(place = Place(cols = cols, rows = rows), battery = BatteryTile())
        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), null, offline = false), null, devices)
        Drawing("$tile ${cols}x$rows", view, checkNotNull(builtinBatteryScene(view, strings, measure, Now)))
    }
}

private suspend fun mediaDrawings(tile: String, form: Form, coverFile: String, sizes: List<Pair<Int, Int>>): List<Drawing> {
    val strings = loadSceneStrings()
    val measure = sceneMeasure()
    val id = DeviceId("player".encodeUtf8())
    val track = Media(
        title = "Paper Lanterns Over The Harbour",
        artist = "The Invented Band",
        kind = MediaKind.MEDIA_KIND_MUSIC,
        playing = false,
        art_url = coverFile,
        length = 243.seconds.toWire(),
        position = PositionOnAWholeTurn.toWire(),
    )
    val elements = mapOf(MEDIA_ELEMENT to ResolvedElement(id, Element(id = MEDIA_ELEMENT, media = track), Now, false))
    return sizes.map { (cols, rows) ->
        val widget = Widget(place = Place(cols = cols, rows = rows), media = MediaTile(ref = ElementRef(element = MEDIA_ELEMENT)), forms = listOf(form))
        val view = WidgetView(widget, WidgetState.Shown(elements, null, offline = false), null)
        Drawing("$tile ${cols}x$rows", view, checkNotNull(builtinMusicScene(view, coverPath = { coverFile }, strings, measure, Now)))
    }
}

private class DpPicture(val width: Int, val height: Int, val argb: IntArray) {
    fun differsFrom(other: DpPicture, x: Int, y: Int): Boolean {
        val own = argb[y * width + x]
        if (other.argb[y * width + x] == own) return false
        val colour = Color(own)
        for (ny in max(0, y - REACH)..min(height - 1, y + REACH)) {
            for (nx in max(0, x - REACH)..min(width - 1, x + REACH)) {
                if (oklabDistance(colour, Color(other.argb[ny * width + nx])) < SAME) return false
            }
        }
        return true
    }
}

private fun apart(native: DpPicture, scene: DpPicture): Int {
    val width = native.width
    val height = native.height
    val sums = IntArray((width + 1) * (height + 1))
    for (y in 0 until height) {
        var row = 0
        for (x in 0 until width) {
            if (native.differsFrom(scene, x, y) || scene.differsFrom(native, x, y)) row++
            sums[(y + 1) * (width + 1) + x + 1] = sums[y * (width + 1) + x + 1] + row
        }
    }
    var most = 0
    for (top in 0..max(0, height - WINDOW)) {
        for (left in 0..max(0, width - WINDOW)) {
            val right = min(width, left + WINDOW)
            val bottom = min(height, top + WINDOW)
            val inside = sums[bottom * (width + 1) + right] - sums[top * (width + 1) + right] -
                sums[bottom * (width + 1) + left] + sums[top * (width + 1) + left]
            most = max(most, inside)
        }
    }
    return most
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.pictures(width: Int, height: Int): Pair<DpPicture, DpPicture> {
    val map = onRoot().captureToImage().toPixelMap()
    fun picture(top: Int) = DpPicture(
        width,
        height,
        IntArray(width * height) { index ->
            val x = index % width * DENSITY
            val y = top + index / width * DENSITY
            var red = 0f
            var green = 0f
            var blue = 0f
            for (dy in 0 until DENSITY) {
                for (dx in 0 until DENSITY) {
                    val colour = map[x + dx, y + dy]
                    red += colour.red
                    green += colour.green
                    blue += colour.blue
                }
            }
            val share = 1f / (DENSITY * DENSITY)
            val mixed = Color(red * share, green * share, blue * share)
            (0xFF shl 24) or ((mixed.red * 255).toInt() shl 16) or ((mixed.green * 255).toInt() shl 8) or (mixed.blue * 255).toInt()
        },
    )
    return picture(0) to picture(height * DENSITY)
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.assertAlike(tile: String, tolerance: Int, sizes: List<Pair<Int, Int>> = Sizes) {
    val parted = drawBoth(tile, sizes).filterValues { it > tolerance }
    assertTrue(parted.isEmpty(), "the native tile and its scene part by more than $tolerance: $parted")
}

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, DelicateCoilApi::class)
private fun ComposeUiTest.drawBoth(tile: String, sizes: List<Pair<Int, Int>>): Map<String, Int> {
    Locale.setDefault(Locale.ENGLISH)
    val art = cover()
    val coverFile = File.createTempFile("cover", ".png").apply {
        deleteOnExit()
        writeBytes(art)
    }.path
    val images = mapOf(coverFile to BitmapPainter(Image.makeFromEncoded(art).toComposeImageBitmap()))
    val drawings = runBlocking {
        when (tile) {
            "battery one" -> batteryDrawings(tile, listOf(PhoneCharging), sizes)
            "battery list" -> batteryDrawings(tile, listOf(PhoneCharging, LaptopLow, TabletAway), sizes)
            "music" -> mediaDrawings(tile, Form.FORM_PLAYER, coverFile, sizes)
            "record" -> mediaDrawings(tile, Form.FORM_VINYL, coverFile, sizes)
            else -> error("no drawings for $tile")
        }
    }
    SingletonImageLoader.setUnsafe(
        ImageLoader.Builder(PlatformContext.INSTANCE)
            .fetcherCoroutineContext(Dispatchers.Unconfined)
            .decoderCoroutineContext(Dispatchers.Unconfined)
            .build(),
    )
    var shown by mutableStateOf(drawings.first() to false)
    mainClock.autoAdvance = false
    setContent {
        val (drawing, dark) = shown
        val width = sceneSpan(drawing.view.widget.place!!.cols).dp
        val height = sceneSpan(drawing.view.widget.place!!.rows).dp
        CompositionLocalProvider(
            LocalDensity provides Density(DENSITY.toFloat()),
            LocalSystemTheme provides if (dark) SystemTheme.Dark else SystemTheme.Light,
            LocalNow provides mutableStateOf(Now),
            LocalZone provides TimeZone.UTC,
            LocalTileMotion provides false,
        ) {
            MaterialTheme(colorScheme = fallbackColorScheme(dark), typography = fresenceTypography()) {
                key(drawing, dark) {
                    val colors = MaterialTheme.colorScheme
                    val texts = rememberSceneTexts()
                    val player = remember(texts) {
                        ScenePlayer(texts).apply {
                            show(drawing.scene, colors, Now.toEpochMilliseconds(), animate = false)
                            hang(images, animate = false)
                        }
                    }
                    Column {
                        Box(Modifier.requiredSize(width, height).clip(Corner)) {
                            WidgetTile(drawing.view, null, null, dimmed = false, Modifier.requiredSize(width, height))
                        }
                        Spacer(
                            Modifier.requiredSize(width, height).clip(Corner).drawBehind {
                                drawRect(player.plateColor())
                                player.draw(this)
                            },
                        )
                    }
                }
            }
        }
    }
    return try {
        drawings.flatMap { drawing -> listOf(drawing to false, drawing to true) }.associate { case ->
            shown = case
            mainClock.advanceTimeBy(SETTLE_MS)
            val (drawing, dark) = case
            val (native, scene) = pictures(sceneSpan(drawing.view.widget.place!!.cols).toInt(), sceneSpan(drawing.view.widget.place!!.rows).toInt())
            "${drawing.name} ${if (dark) "dark" else "light"}" to apart(native, scene)
        }
    } finally {
        SingletonImageLoader.reset()
    }
}

private const val SETTLE_MS = 1_000L
