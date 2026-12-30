package app.fresence.widget

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.client.RecordingLogger
import app.fresence.ui.settings.HomeTile
import app.fresence.ui.settings.HomeTileDrawing
import app.fresence.ui.settings.HomeTileView
import app.fresence.ui.settings.homeTile
import fresence.content.v1.Scene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

private const val PHONE_PIXELS = 1080 * 2400

class TileWidgetTest {
    private fun tile(vararg scenes: Scene): HomeTile = assertIs<HomeTileView.Shown>(model.withOwnTile(*scenes).homeTile(OwnWater, now)).tile

    @Test
    fun aFailedDrawingIsLoggedInsteadOfEndingTheProcess() {
        val log = RecordingLogger()

        assertNull(orNoPicture(log, WATER) { throw OutOfMemoryError() })
        assertNull(orNoPicture(log, WATER) { error("a broken scene") })
        assertEquals(List(2) { "warn:tile_widget_draw_failed" }, log.events)
    }

    @Test
    fun aTileWithoutAClockIsNotRedrawnWithTheMinute() {
        val still = model.withOwnTile(waterScene())

        assertEquals(still.tileLook(OwnWater, now), still.tileLook(OwnWater, now + 1.minutes))
    }

    @Test
    fun aTileWithAClockIsRedrawnWithTheMinute() {
        val clock = model.withOwnTile(waterScene(text = "{since:0:hm}"))

        assertNotEquals(clock.tileLook(OwnWater, now), clock.tileLook(OwnWater, now + 1.minutes))
    }

    @Test
    fun aPlainTileIsRedrawnWithTheMinuteOnlyWhileItSaysWhenADeviceWasSeen() {
        val on = model.withOwnLook()
        val off = model.withOwnLook(readAt = now - 2.days)

        assertEquals(on.tileLook(OwnWater, now), on.tileLook(OwnWater, now + 1.minutes))
        assertNotEquals(off.tileLook(OwnWater, now), off.tileLook(OwnWater, now + 1.minutes))
    }

    @Test
    fun aWideCellTakesTheWideDrawing() {
        val square = waterScene()
        val wide = waterScene(cols = 4)
        val drawing = assertIs<HomeTileDrawing.Drawn>(tile(square, wide).drawing)

        assertEquals(wide, drawing.sceneFor(DpSize(374.dp, 198.dp)))
        assertEquals(square, drawing.sceneFor(DpSize(179.dp, 198.dp)))
    }

    @Test
    fun allSizesOfAWidgetTheLauncherAsksForStayUnderTheLimitOfTheSystem() {
        val whole = CellPixels(DpSize(411.dp, 800.dp), density = 2.625f, PHONE_PIXELS)

        assertTrue(whole.width * whole.height * 4 < PHONE_PIXELS * 1.5, "${whole.width}x${whole.height}")
    }

    @Test
    fun aTapAreaStaysOverItsNodeWhenTheBitmapIsSmallerThanTheCell() {
        val whole = CellPixels(DpSize(400.dp, 800.dp), density = 3f, PHONE_PIXELS)
        val left = whole.of(100.dp)

        val area = whole.toDp(Rect(left, 0f, left + whole.of(48.dp), whole.of(48.dp)))

        assertEquals(100f, area.left.value, 0.01f)
        assertEquals(48f, area.width.value, 0.01f)
    }
}
