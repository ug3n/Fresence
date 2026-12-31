package app.fresence.desktop.api

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.LiveValues
import app.fresence.model.DeviceId
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import java.awt.EventQueue
import java.awt.image.BufferedImage
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WINDOW_THREAD_TURNS = 10

class TileDrawingTest {
    @AfterTest
    fun closeTheScenes() = runBlocking { putEaselsAway() }

    @Test
    fun aDarkLookIsDrawnDark() {
        val look = noteLook("Back at six")

        val (light, dark) = runBlocking { listOf(false, true).map { brightness(drawTile(look.copy(dark = it), NOW_KOTLIN).png) } }

        assertTrue(dark < light - 0.2, "light $light, dark $dark")
    }

    @Test
    fun cloudEdgesInAPictureHaveNoStairSteps() {
        val drawn = runBlocking { drawTile(weatherLook(), NOW_KOTLIN) }

        val image = ImageIO.read(drawn.png.inputStream())
        val cloudsBesideTheText = (60 until 330).flatMap { y -> (0 until 159).map { x -> abs(green(image, x + 1, y) - green(image, x, y)) } }
        assertTrue(cloudsBesideTheText.max() <= 4, "steepest step between neighbouring pixels: ${cloudsBesideTheText.max()}")
    }

    @Test
    fun picturesDrawnOneAfterAnotherDoNotPileUpNativeMemory() {
        val stats = Class.forName("org.jetbrains.skia.impl.Stats")
        val instance = stats.getField("INSTANCE").get(null)
        fun count(enabled: Boolean) = stats.getMethod("setEnabled", Boolean::class.javaPrimitiveType).invoke(instance, enabled)
        fun alive() = (stats.getMethod("getAllocated").invoke(instance) as Map<*, *>).toMap()
        count(true)
        try {
            runBlocking { drawTile(weatherLook(), NOW_KOTLIN) }
            val before = alive()

            runBlocking { repeat(5) { drawTile(weatherLook(), NOW_KOTLIN) } }

            val after = alive()
            val piled = listOf("Surface", "FontCollection", "Bitmap").associateWith { (after[it] as Int? ?: 0) - (before[it] as Int? ?: 0) }
            assertTrue(piled.values.all { it <= 0 }, "native objects left by five more pictures: $piled")
        } finally {
            count(false)
        }
    }

    @Test
    fun aPictureShowsNothingOfTheTileDrawnBefore() {
        val (first, other, again) = runBlocking { listOf("One", "Another", "One").map { drawTile(noteLook(it), NOW_KOTLIN).png } }

        assertContentEquals(first, again)
        assertFalse(first.contentEquals(other))
    }

    @Test
    fun aDrawnPictureLeavesNoSceneThatRacesTheFramesOfALaterTest() {
        runBlocking {
            drawTile(weatherLook(), NOW_KOTLIN)
            putEaselsAway()
        }
        val state = mutableIntStateOf(0)
        Snapshot.sendApplyNotifications()
        val appliedOnWindowThread = CopyOnWriteArrayList<Boolean>()
        val observer = Snapshot.registerApplyObserver { _, _ -> appliedOnWindowThread += EventQueue.isDispatchThread() }

        try {
            state.intValue = 1
            repeat(WINDOW_THREAD_TURNS) { EventQueue.invokeAndWait {} }
        } finally {
            observer.dispose()
        }

        assertEquals(emptyList(), appliedOnWindowThread.toList(), "an open scene applied the state write of another test on the window thread")
    }

    private fun noteLook(text: String): TileLook {
        val note = Widget(id = "note", place = Place(cols = 2, rows = 1), text = TextTile(text = text))
        return look(WidgetView(note, WidgetState.Shown(emptyMap(), null, offline = false), null), DpSize(160.dp, 80.dp))
    }

    private fun weatherLook(): TileLook {
        val hour = WeatherHour(at = NOW, temp_c = 12f, condition = WeatherCondition.WEATHER_CONDITION_PARTLY, cloud_pct = 60)
        val element = Element(id = "weather", observed_at = NOW, weather = Weather(place = "London", hours = listOf(hour)))
        val view = WidgetView(
            Widget(id = "sky", weather = WeatherTile(ref = ElementRef(element = "weather"))),
            WidgetState.Shown(
                mapOf("weather" to ResolvedElement(DeviceId("phone".encodeUtf8()), element, NOW_KOTLIN, false)),
                null,
                offline = false,
            ),
            null,
        )
        return look(view, DpSize(160.dp, 160.dp))
    }

    private fun look(view: WidgetView, size: DpSize) =
        TileLook(view, dimmed = false, size = size, photoFile = null, clipFile = null, live = LiveValues(), dark = false)

    private fun green(image: BufferedImage, x: Int, y: Int) = image.getRGB(x, y) shr 8 and 0xFF

    private fun brightness(png: ByteArray): Double {
        val image = ImageIO.read(png.inputStream())
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        return pixels.sumOf { (it shr 8 and 0xFF) / 255.0 } / pixels.size
    }
}
