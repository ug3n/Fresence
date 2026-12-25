package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.resources.tile_unrecognized
import app.fresence.card.sky.symbol
import app.fresence.card.tile.NewYearCount
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.fits
import app.fresence.card.tile.kind
import app.fresence.card.tile.newYearCount
import app.fresence.card.tile.symbol
import app.fresence.ui.season.Season
import fresence.content.v1.BatteryTile
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.Form as WireForm
import fresence.content.v1.Place as WirePlace
import fresence.content.v1.TileShape as WireTileShape
import fresence.content.v1.Widget as WireWidget

private fun measure(source: String, cols: Int, rows: Int, form: WireForm, shape: WireTileShape = WireTileShape.TILE_SHAPE_UNSPECIFIED): WireWidget =
    checkNotNull(
        WireWidget(place = WirePlace(col = 0, row = 0, cols = cols, rows = rows), forms = listOf(form), shape = shape)
            .withKind(WidgetKind.MEASURE, source),
    )

class VariantsTest {
    @Test
    fun batterySizesFollowTheDeviceCount() {
        (1..4).forEach { count ->
            val expected = when (count) {
                1, 2 -> listOf(GridSize(1, 1), GridSize(2, 1))
                3 -> listOf(GridSize(2, 2))
                else -> listOf(GridSize(2, 2), GridSize(4, 1))
            }
            val widget = WireWidget(place = WirePlace(cols = 1, rows = 1), battery = BatteryTile(devices = List(count) { "$it".encodeUtf8() }))
            assertEquals(expected, preferredSizes(WidgetKind.BATTERY, null, deviceCount = count))
            assertTrue(expected.all(widget::fits))
            assertFalse(widget.fits(GridSize(1, 2)))
        }
    }

    @Test
    fun batteryHasNoMeasureForms() {
        assertEquals(emptyList(), formsOffered(WidgetKind.MEASURE, "battery", ValueShape.FILL))
        assertEquals(null, galleryVariant(WidgetKind.MEASURE, "battery", GridKind.DETAIL, ValueShape.FILL))
    }

    @Test
    fun gaugeSourcesOfferOnlyDrawnForms() {
        assertEquals(emptyList(), formsOffered(WidgetKind.MEASURE, "cpu", ValueShape.FILL))
        assertEquals(listOf(WireForm.FORM_RING), formsOffered(WidgetKind.MEASURE, "custom", ValueShape.FILL))
    }

    @Test
    fun clockOffersTheFaceFirst() {
        assertEquals(WireForm.FORM_FACE, formsOffered(WidgetKind.CLOCK, null, ValueShape.FILL).first())
    }

    @Test
    fun aKindWithoutFormsOffersNone() {
        assertEquals(emptyList(), formsOffered(WidgetKind.UNKNOWN, null, ValueShape.FILL))
        assertEquals(emptyList(), formsOffered(WidgetKind.PHOTOS, null, ValueShape.FILL))
    }

    @Test
    fun integrationTilesKeepTheirOwnSizes() {
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2)), preferredSizes(WidgetKind.AIR, null))
        assertEquals(listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1)), preferredSizes(WidgetKind.FLIGHT, null))
        assertTrue(galleryVariant(WidgetKind.FLIGHT, null, GridKind.ROW, ValueShape.FILL)!!.size != GridSize(1, 1))
    }

    @Test
    fun chessRatingComesInFourSizes() {
        assertEquals(
            listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 2)),
            preferredSizes(WidgetKind.CHESS, WireForm.FORM_RATING),
        )
    }

    @Test
    fun retiredLooksAreNotOfferedButStayRenderable() {
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_NUMBER, null, GridSize(1, 1)))
        assertFalse(offers(WidgetKind.GAME, WireForm.FORM_COVER, null, GridSize(1, 1)))
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_TEXT, null, GridSize(2, 1), WireTileShape.TILE_SHAPE_CLOVER))
        assertTrue(offers(WidgetKind.MEASURE, WireForm.FORM_TEXT, null, GridSize(2, 1), WireTileShape.TILE_SHAPE_ROUNDED))
    }

    @Test
    fun digitalClockIsOfferedOnlyAsARoundedTile() {
        listOf(GridSize(1, 1), GridSize(2, 2), GridSize(4, 2)).forEach { size ->
            listOf(WireTileShape.TILE_SHAPE_CIRCLE, WireTileShape.TILE_SHAPE_COOKIE, WireTileShape.TILE_SHAPE_CLOVER).forEach { shape ->
                assertFalse(offers(WidgetKind.CLOCK, WireForm.FORM_CLOCK, null, size, shape), "$size $shape")
            }
            assertTrue(offers(WidgetKind.CLOCK, WireForm.FORM_CLOCK, null, size, WireTileShape.TILE_SHAPE_ROUNDED))
        }
    }

    @Test
    fun switchingLookDropsASavedShape() {
        val retired = measure("memory", 1, 1, WireForm.FORM_FIGURE, WireTileShape.TILE_SHAPE_CIRCLE)
        assertEquals(WireTileShape.TILE_SHAPE_UNSPECIFIED, retired.withOfferedShape().shape)
        val unshaped = measure("memory", 1, 1, WireForm.FORM_FIGURE)
        assertEquals(unshaped, unshaped.withOfferedShape())
    }

    @Test
    fun looksParkedForRedesignAreNotOffered() {
        assertFalse(offers(WidgetKind.CLOCK, WireForm.FORM_DAY, null, GridSize(4, 1)))
        assertTrue(offers(WidgetKind.WEATHER, WireForm.FORM_SUN, null, GridSize(1, 1)))
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_RING, "battery", GridSize(1, 1)))
        assertTrue(offers(WidgetKind.MEASURE, WireForm.FORM_RING, "disk", GridSize(1, 1)))
    }

    @Test
    fun theCpuAndMemoryLooksAreParked() {
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_RING, "cpu", GridSize(1, 1)))
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_CHIP, "cpu", GridSize(1, 1)))
        assertFalse(offers(WidgetKind.MEASURE, WireForm.FORM_FIGURE, "memory", GridSize(2, 1)))
        assertTrue(offers(WidgetKind.MEASURE, WireForm.FORM_RING, "memory", GridSize(1, 1)))
    }

    @Test
    fun theHeartIsParkedEvenForATimer() {
        assertFalse(measure("uptime", 2, 2, WireForm.FORM_TIMER).offers(WireTileShape.TILE_SHAPE_HEART))
        assertFalse(measure("cpu", 1, 1, WireForm.FORM_RING).offers(WireTileShape.TILE_SHAPE_HEART))
    }

    @Test
    fun galleryShowsEachKindInItsBestLook() {
        val clock = assertNotNull(galleryVariant(WidgetKind.CLOCK, null, GridKind.ROW, ValueShape.FILL))
        assertEquals(WireForm.FORM_CLOCK, clock.form)
        assertEquals(GridSize(2, 1), clock.size)
        val disk = assertNotNull(galleryVariant(WidgetKind.MEASURE, "disk", GridKind.ROW, ValueShape.FILL))
        assertEquals(TileVariant(WireForm.FORM_RING, GridSize(1, 1), "disk"), disk)
        assertNull(galleryVariant(WidgetKind.MEASURE, "cpu", GridKind.ROW, ValueShape.FILL))
        val chess = assertNotNull(galleryVariant(WidgetKind.CHESS, null, GridKind.DETAIL, ValueShape.FILL))
        assertEquals(TileVariant(WireForm.FORM_RATING, GridSize(2, 1)), chess)
    }

    @Test
    fun entriesAreGroupedByWhatTheyShow() {
        assertEquals(GalleryGroup.SYSTEM, galleryGroup(WidgetKind.MEASURE, "cpu"))
        assertEquals(GalleryGroup.ACTIVITY, galleryGroup(WidgetKind.MEASURE, "steps"))
        assertEquals(GalleryGroup.TIME, galleryGroup(WidgetKind.WEATHER, null))
        assertEquals(GalleryGroup.PHOTO, galleryGroup(WidgetKind.PHOTOS, null))
        assertEquals(GalleryGroup.SYSTEM, galleryGroup(WidgetKind.MEASURE, "custom"))
    }

    private fun galleryOn(date: LocalDate) =
        gallery(listOf("battery"), emptyList(), stepsSource = false, GridKind.DETAIL, null, season = Season.NEW_YEAR.covers(date)).builtin

    @Test
    fun newYearTileOfferedInTheSeason() {
        listOf(LocalDate(2026, 12, 1), LocalDate(2026, 12, 31), LocalDate(2027, 1, 31)).forEach { date ->
            val entry = assertNotNull(galleryOn(date).singleOrNull { it.kind == WidgetKind.SEASON }, "no New Year tile on $date")
            assertEquals(TileVariant(WireForm.FORM_GLOBE, GridSize(2, 2)), entry.variant)
        }
    }

    @Test
    fun notOfferedInFebruary() {
        listOf(LocalDate(2027, 2, 1), LocalDate(2026, 11, 30)).forEach { date ->
            assertTrue(galleryOn(date).none { it.kind == WidgetKind.SEASON }, "a New Year tile offered on $date")
        }
    }

    @Test
    fun placedTileStaysAfterTheSeason() {
        val globe = WireWidget(
            place = WirePlace(cols = 2, rows = 2),
            forms = listOf(WireForm.FORM_GLOBE),
            season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027),
        )
        val february = LocalDate(2027, 2, 1).atStartOfDayIn(TimeZone.UTC)

        assertEquals(WidgetKind.SEASON, globe.kind)
        assertEquals(NewYearCount.Keepsake(2027), newYearCount(february, TimeZone.UTC, 2027))
    }

    @Test
    fun everyOfferedFormHasItsOwnNameInsteadOfUpdateTheApp() {
        WidgetKind.entries.forEach { kind ->
            ValueShape.entries.forEach { shape ->
                formsOffered(kind, null, shape).forEach { form ->
                    assertNotEquals(CardRes.string.tile_unrecognized, form.label, "$kind offers $form with no name")
                }
            }
        }
    }

    @Test
    fun onlyIntegrationKindsFallBackToTheirSymbol() {
        assertEquals(WidgetKind.AIR.symbol, WidgetKind.AIR.fallbackIcon)
        assertEquals(null, WidgetKind.CLOCK.fallbackIcon)
    }
}
