package app.fresence.card.tile

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.TileShape
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.Color as ColorRole

class TilePlateTest {
    private val light = lightColorScheme()
    private val dark = darkColorScheme()

    private fun text(source: String) = Widget(
        place = Place(cols = 2, rows = 1),
        shape = TileShape.TILE_SHAPE_ROUNDED,
        forms = listOf(Form.FORM_TEXT),
        measure = MeasureTile(ref = ElementRef(element = source)),
    )

    private fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    private val uptime = text(UPTIME_SOURCE)
    private val app = text(APP_SOURCE)
    private val moon = Widget(place = Place(cols = 1, rows = 1), forms = listOf(Form.FORM_MOON), weather = WeatherTile())

    @Test
    fun theOwnersColourWinsOverTheTilesOwnPlate() {
        for (widget in listOf(uptime, moon)) {
            for (scheme in listOf(light, dark)) {
                assertEquals(scheme.tileColors(ColorRole.COLOR_TERTIARY), scheme.plateColors(widget.copy(color = ColorRole.COLOR_TERTIARY), hasData = true))
            }
        }
    }

    @Test
    fun theBoardOfAnOwnColourNeverTakesTheToneOfTheCardUnderIt() {
        val own = ColorRole.entries.filter { it != ColorRole.COLOR_UNSPECIFIED }
        for (scheme in listOf(light, dark, lightColorScheme(primary = Color.Black, tertiary = Color.Black))) {
            for (role in own) {
                val (sky, board) = scheme.plateColors(app.copy(color = role), hasData = true)
                assertTrue(contrast(board, scheme.surface) >= 3f, "$role board $board on ${scheme.surface}")
                assertTrue(contrast(board, sky) >= 3f, "$role board $board under $sky")
            }
        }
    }

    @Test
    fun theCatStandsOnAPaleSkyInALightSchemeWithADarkContainer() {
        val mono = lightColorScheme(primary = Color.Black, onPrimary = Color.White, primaryContainer = Color(0xFF3B3B3B), onPrimaryContainer = Color.White)
        val (sky, board) = mono.plateColors(app, hasData = true)
        assertTrue(contrast(board, sky) >= 7f, "board $board under $sky")
    }

    @Test
    fun theUptimePlateGoesNeutralWithoutData() {
        assertEquals(light.primary, light.plateColors(uptime, hasData = true).first)
        assertEquals(dark.primaryContainer, dark.plateColors(uptime, hasData = true).first)
        for (scheme in listOf(light, dark)) assertEquals(scheme.surfaceContainerHighest, scheme.plateColors(uptime, hasData = false).first)
    }

    @Test
    fun theMoonIsOnTheCommonPlateInTheDarkAndOnANightPlateInTheLight() {
        assertEquals(dark.surfaceContainerHighest, dark.plateColors(moon, hasData = false).first)
        val (night, ink) = light.plateColors(moon, hasData = false)
        assertTrue(night.luminance() < light.primary.luminance(), "night $night")
        assertTrue(contrast(ink, night) >= 7f, "ink $ink on $night")
    }

    @Test
    fun otherTextTilesStayNeutral() {
        for (scheme in listOf(light, dark)) assertEquals(scheme.surfaceContainerHighest, scheme.plateColors(text("status"), hasData = true).first)
    }
}
