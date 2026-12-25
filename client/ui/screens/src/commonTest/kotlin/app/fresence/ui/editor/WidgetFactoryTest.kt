package app.fresence.ui.editor

import app.fresence.card.tile.MEDIA_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import fresence.content.v1.ElementRef
import fresence.content.v1.MeasureTile
import fresence.content.v1.SceneTile
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import fresence.content.v1.Background as WireBackground
import fresence.content.v1.Color as WireColor
import fresence.content.v1.Form as WireForm
import fresence.content.v1.OnMissing as WireOnMissing
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.TileShape as WireTileShape
import fresence.content.v1.Widget as WireWidget

private val TilePlace = WirePlace(col = 1, row = 0, cols = 2, rows = 1)

private val Oneof = WidgetKind.entries - WidgetKind.CLIPS - WidgetKind.SCENE - WidgetKind.UNKNOWN

private fun WireWidget.kindFields(): List<Any> =
    listOfNotNull(measure, battery, computer, media, game, weather, chess, clock, photos, image, text, air, flight, season, scene)

class WidgetFactoryTest {
    @Test
    fun batteryMeasureCannotBeCreatedOrRetargeted() {
        assertNull(newTile(WidgetKind.MEASURE, "battery"))
        assertNull(WireWidget().withKind(WidgetKind.MEASURE, "battery"))
        assertNull(WireWidget().withData(WidgetKind.MEASURE, "battery"))
    }

    @Test
    fun settingAKindClearsEveryOtherKind() {
        for (from in Oneof) {
            val start = WireWidget(place = TilePlace, label = "keep", color = WireColor.COLOR_PRIMARY).withKind(from, "cpu")
            assertNotNull(start, "$from")
            for (to in Oneof) {
                val set = assertNotNull(start.withKind(to, "cpu"), "$from over $to")
                assertEquals(1, set.kindFields().size, "$to set over $from left ${set.kindFields()}")
                assertEquals(to, set.kind, "$from over $to")
                assertEquals(TilePlace, set.place)
                assertEquals("keep", set.label)
                assertEquals(WireColor.COLOR_PRIMARY, set.color)
            }
        }
    }

    @Test
    fun aKindWithNoOneofFieldIsNotSet() {
        val tile = WireWidget(place = TilePlace)
        assertNull(tile.withKind(WidgetKind.CLIPS))
        assertNull(tile.withKind(WidgetKind.SCENE))
        assertNull(tile.withKind(WidgetKind.UNKNOWN))
    }

    @Test
    fun anotherKindSetOverACustomTileClearsIt() {
        val custom = WireWidget(place = TilePlace, scene = SceneTile())

        assertEquals(WidgetKind.CLOCK, custom.withKind(WidgetKind.CLOCK)?.kind)
        assertNull(custom.withKind(WidgetKind.CLOCK)?.scene)
    }

    @Test
    fun noKindChangeIsOfferedForAnUnknownKind() {
        val newer = WireWidget(place = TilePlace, unknownFields = "future".encodeUtf8())
        assertEquals(WidgetKind.UNKNOWN, newer.kind)
        for (kind in Oneof) assertNull(newer.withKind(kind, "cpu"), "$kind")
        assertNull(newer.withData(WidgetKind.MEASURE, "cpu"))
        assertEquals(newer, newer.withSamplePicture())
    }

    @Test
    fun aMeasureTileTakesTheSourceAndOthersTakeTheirOwnElement() {
        assertEquals("cpu", WireWidget(place = TilePlace).withKind(WidgetKind.MEASURE, "cpu")?.measure?.ref?.element)
        assertEquals("media", WireWidget(place = TilePlace).withKind(WidgetKind.MEDIA, "cpu")?.media?.ref?.element)
        assertNull(WireWidget(place = TilePlace).withKind(WidgetKind.MEDIA, "cpu")?.measure)
    }

    @Test
    fun aNewTileIsOneCellOfItsKindWithItsFirstOfferedForm() {
        class Case(val kind: WidgetKind, val source: String?, val shape: ValueShape, val forms: List<WireForm>)
        val cases = listOf(
            Case(WidgetKind.MEASURE, "disk", ValueShape.FILL, listOf(WireForm.FORM_RING)),
            Case(WidgetKind.BATTERY, null, ValueShape.FILL, emptyList()),
            Case(WidgetKind.MEASURE, "status", ValueShape.TEXT, listOf(WireForm.FORM_TEXT)),
            Case(WidgetKind.MEASURE, "uptime", ValueShape.TIME, listOf(WireForm.FORM_TEXT)),
            Case(WidgetKind.MEDIA, null, ValueShape.FILL, listOf(WireForm.FORM_PLAYER)),
            Case(WidgetKind.GAME, null, ValueShape.FILL, listOf(WireForm.FORM_BANNER)),
            Case(WidgetKind.WEATHER, null, ValueShape.FILL, listOf(WireForm.FORM_SKY)),
            Case(WidgetKind.PHOTOS, null, ValueShape.FILL, emptyList()),
            Case(WidgetKind.IMAGE, null, ValueShape.FILL, emptyList()),
            Case(WidgetKind.CLOCK, null, ValueShape.FILL, listOf(WireForm.FORM_FACE)),
            Case(WidgetKind.CHESS, null, ValueShape.FILL, listOf(WireForm.FORM_RATING)),
            Case(WidgetKind.AIR, null, ValueShape.FILL, emptyList()),
            Case(WidgetKind.FLIGHT, null, ValueShape.FILL, emptyList()),
        )
        for (case in cases) {
            val tile = assertNotNull(newTile(case.kind, case.source, case.shape, "name"), "${case.kind} ${case.source}")
            assertEquals(case.kind, tile.kind, "${case.kind} ${case.source}")
            assertEquals(case.source.takeIf { case.kind == WidgetKind.MEASURE }, tile.measure?.ref?.element, "${case.kind} ${case.source}")
            assertEquals(WirePlace(col = 0, row = 0, cols = 1, rows = 1), tile.place, "${case.kind} ${case.source}")
            assertEquals(case.forms, tile.forms, "${case.kind} ${case.source}")
            assertEquals("name", tile.label, "${case.kind} ${case.source}")
            assertEquals(WireOnMissing.ON_MISSING_DIM, tile.on_missing, "${case.kind} ${case.source}")
            assertEquals(newTileIcon(case.kind, case.source).orEmpty(), tile.icon, "${case.kind} ${case.source}")
        }
    }

    @Test
    fun aNewTileOfAnUnplaceableKindIsNull() {
        assertNull(newTile(WidgetKind.UNKNOWN, null))
        assertNull(newTile(WidgetKind.CLIPS, null))
    }

    @Test
    fun aNewTileStartsOneCellWithTheFirstOfferedForm() {
        val tile = assertNotNull(newTile(WidgetKind.BATTERY, null))
        assertEquals(WirePlace(col = 0, row = 0, cols = 1, rows = 1), tile.place)
        assertEquals(emptyList(), tile.forms)
    }

    @Test
    fun retargetingATileKeepsPlaceColourIconAndBackgroundAndResetsShapeAndLabel() {
        val background = WireBackground(element = ElementRef(element = MEDIA_ELEMENT))
        val chip = assertNotNull(WireWidget(place = TilePlace).withKind(WidgetKind.MEASURE, "cpu")).copy(
            forms = listOf(WireForm.FORM_CHIP),
            color = WireColor.COLOR_TERTIARY_CONTAINER,
            icon = "memory",
            shape = WireTileShape.TILE_SHAPE_CIRCLE,
            label = "old",
            on_missing = WireOnMissing.ON_MISSING_HIDE,
            background = background,
        )
        val retargeted = assertNotNull(chip.withData(WidgetKind.MEASURE, "disk", ValueShape.FILL, "new"))
        val expected = chip.copy(
            measure = MeasureTile(ref = ElementRef(element = "disk")),
            forms = listOf(WireForm.FORM_RING),
            shape = WireTileShape.TILE_SHAPE_UNSPECIFIED,
            label = "new",
        )
        assertEquals(expected, retargeted)
    }

    @Test
    fun retargetingATileKeepsItsFormWhenTheNewDataOffersIt() {
        val ring = assertNotNull(WireWidget(place = TilePlace, forms = listOf(WireForm.FORM_RING)).withKind(WidgetKind.MEASURE, "memory"))
        assertEquals(listOf(WireForm.FORM_RING), assertNotNull(ring.withData(WidgetKind.MEASURE, "disk", ValueShape.FILL)).forms)
        val figure = ring.copy(forms = listOf(WireForm.FORM_FIGURE))
        assertEquals(listOf(WireForm.FORM_FIGURE), assertNotNull(figure.withData(WidgetKind.MEASURE, "disk", ValueShape.FILL)).forms)
        assertEquals(listOf(WireForm.FORM_RING), assertNotNull(figure.withData(WidgetKind.MEASURE, "custom", ValueShape.FILL)).forms)
    }

    @Test
    fun aSamplePictureReplacesAPhotosTileWithAnImage() {
        val photos = assertNotNull(WireWidget(place = TilePlace, forms = listOf(WireForm.FORM_RING)).withKind(WidgetKind.PHOTOS))
        val sample = photos.withSamplePicture()
        assertEquals(WidgetKind.IMAGE, sample.kind)
        assertTrue(sample.image?.url.orEmpty().isNotEmpty())
        assertTrue(sample.forms.isEmpty())
        assertEquals(TilePlace, sample.place)
        val weather = assertNotNull(WireWidget(place = TilePlace).withKind(WidgetKind.WEATHER))
        assertEquals(weather, weather.withSamplePicture())
    }
}
