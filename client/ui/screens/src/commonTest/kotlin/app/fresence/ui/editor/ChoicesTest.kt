package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.formsFor
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.withGridPlace
import app.fresence.model.computerElements
import app.fresence.model.computerIssue
import app.fresence.model.toInstant
import app.fresence.ui.platform.CommandShell
import fresence.content.v1.Form
import fresence.content.v1.TextValue
import fresence.content.v1.TileShape
import fresence.content.v1.Value
import fresence.content.v1.Widget
import fresence.local.v1.Command
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val DesktopSources = listOf("cpu", "memory", "disk", "battery", "window", "app", "uptime")
private val PhoneSources = listOf("battery", "steps", "app")

private val Status = Command(id = "status")

private fun widget(
    kind: WidgetKind,
    source: String? = null,
    col: Int = 0,
    cols: Int = 1,
    rows: Int = 1,
    form: Form? = null,
    shape: TileShape = TileShape.TILE_SHAPE_UNSPECIFIED,
): Widget = checkNotNull(Widget(forms = listOfNotNull(form), shape = shape).withKind(kind, source))
    .withGridPlace(Place(col = col, row = 0, cols = cols, rows = rows))

private fun value(source: String, col: Int = 0, cols: Int = 1, form: Form? = null) = widget(WidgetKind.MEASURE, source, col, cols, form = form)

private fun galleryOf(
    builtin: List<String>,
    grid: GridKind = GridKind.DETAIL,
    shell: CommandShell? = null,
    commands: List<Command> = listOf(Status),
    stepsSource: Boolean = false,
) = gallery(builtin, commands, stepsSource, grid, shell)

private val GalleryEntry.name: String get() = source ?: kind.name

class ChoicesTest {
    @Test
    fun theDateExamplePreviewsThirtyCalendarDaysAheadAcrossADaylightSavingChange() {
        val example = galleryOf(emptyList(), GridKind.ROW).examples.single { it.kind == ValueKind.DATE }
        assertEquals("event", example.icon)
        assertEquals(TileVariant(Form.FORM_TIMER, GridSize(2, 1)), example.variant)
        val now = Instant.parse("2026-10-15T16:00:00Z")
        val zone = TimeZone.of("America/New_York")
        assertEquals(Instant.parse("2026-11-14T05:00:00Z"), exampleDate(now, zone).at?.toInstant())
        assertNull(example.note("note"))
    }

    @Test
    fun batteryHasNoMeasureForms() {
        assertEquals(emptyList(), formsOffered(WidgetKind.MEASURE, "battery", ValueShape.FILL))
        assertEquals(null, galleryVariant(WidgetKind.MEASURE, "battery", GridKind.DETAIL, ValueShape.FILL))
    }

    @Test
    fun textSourcesOfferNoGauges() {
        val forms = formsOffered(WidgetKind.MEASURE, "status", ValueShape.TEXT)
        assertTrue(Form.FORM_TEXT in forms)
        assertFalse(Form.FORM_RING in forms)
        assertFalse(Form.FORM_CLOCK in forms)
    }

    @Test
    fun gaugeSourcesOfferOnlyDrawnForms() {
        assertEquals(emptyList(), formsOffered(WidgetKind.MEASURE, "cpu", ValueShape.FILL))
        assertEquals(listOf(Form.FORM_RING), formsOffered(WidgetKind.MEASURE, "custom", ValueShape.FILL))
    }

    @Test
    fun numberIsNoLongerOfferedButSavedNumbersStay() {
        assertFalse(Form.FORM_NUMBER in formsOffered(WidgetKind.MEASURE, "status", ValueShape.TEXT))
        assertEquals(Form.FORM_NUMBER, value("status", form = Form.FORM_NUMBER).shownForm)
    }

    @Test
    fun theGameTileIsOfferedOnceButSavedCoversAndHeroesStay() {
        assertEquals(listOf(Form.FORM_BANNER), formsOffered(WidgetKind.GAME, null, ValueShape.FILL))
        assertEquals(Form.FORM_COVER, widget(WidgetKind.GAME, form = Form.FORM_COVER).shownForm)
        assertEquals(Form.FORM_HERO, widget(WidgetKind.GAME, form = Form.FORM_HERO).shownForm)
    }

    @Test
    fun retiredSizesAreNotOfferedButStayRenderable() {
        assertEquals(
            listOf(GridSize(2, 1)),
            offeredVariants(WidgetKind.MEASURE, listOf(Form.FORM_TEXT), GridKind.ROW, "app").map { it.size },
        )
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1)), preferredSizes(WidgetKind.MEASURE, Form.FORM_TEXT, "app"))
        assertEquals(emptyList(), offeredVariants(WidgetKind.MEASURE, listOf(Form.FORM_CLOCK), GridKind.DETAIL, "uptime"))
        assertEquals(emptyList(), offeredVariants(WidgetKind.MEASURE, listOf(Form.FORM_TIMER), GridKind.DETAIL, "uptime"))
    }

    @Test
    fun aPlayerOffersOnlyTheRoundedSquare() {
        val parked = listOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_HEART)
        listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2)).forEach { size ->
            val player = widget(WidgetKind.MEDIA, cols = size.cols, rows = size.rows, form = Form.FORM_PLAYER)
            parked.forEach { assertFalse(player.offers(it), "$size $it") }
            assertTrue(player.offers(TileShape.TILE_SHAPE_ROUNDED))
        }
    }

    @Test
    fun thePhotoTileOffersCircleCookieAndClover() {
        listOf(GridSize(1, 1), GridSize(2, 2)).forEach { size ->
            val photos = widget(WidgetKind.PHOTOS, cols = size.cols, rows = size.rows)
            listOf(TileShape.TILE_SHAPE_CIRCLE, TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER)
                .forEach { assertTrue(photos.offers(it), "$size $it") }
            assertFalse(photos.offers(TileShape.TILE_SHAPE_HEART), "$size heart")
        }
    }

    @Test
    fun aSavedShapeIsDroppedOnTheNextLookChange() {
        val vinyl = widget(WidgetKind.MEDIA, cols = 2, form = Form.FORM_VINYL, shape = TileShape.TILE_SHAPE_COOKIE)
        assertEquals(TileShape.TILE_SHAPE_UNSPECIFIED, vinyl.withOfferedShape().shape)
        val player = vinyl.copy(forms = listOf(Form.FORM_PLAYER)).withGridPlace(Place(col = 0, row = 0, cols = 1, rows = 1))
        assertEquals(TileShape.TILE_SHAPE_UNSPECIFIED, player.withOfferedShape().shape)
    }

    @Test
    fun figureIsOfferedOnlyForUnparkedSourcesWithAPicture() {
        assertTrue(Form.FORM_FIGURE in formsOffered(WidgetKind.MEASURE, "disk", ValueShape.FILL))
        assertFalse(Form.FORM_FIGURE in formsOffered(WidgetKind.MEASURE, "memory", ValueShape.FILL))
        assertFalse(Form.FORM_FIGURE in formsOffered(WidgetKind.MEASURE, "custom", ValueShape.FILL))
    }

    @Test
    fun moonAndSunAreNotValueForms() {
        assertFalse(formsOffered(WidgetKind.MEASURE, "battery", ValueShape.FILL).any { it in listOf(Form.FORM_MOON, Form.FORM_SUN) })
    }

    @Test
    fun theUptimeCatalogEntryIsATextTileWithThePowerSymbol() {
        val variant = galleryVariant(WidgetKind.MEASURE, "uptime", GridKind.ROW, ValueShape.TIME)
        assertEquals(TileVariant(Form.FORM_TEXT, GridSize(2, 1), "uptime"), variant)
        assertEquals(listOf(Form.FORM_TEXT), formsOffered(WidgetKind.MEASURE, "uptime", ValueShape.TIME))
        assertEquals("power_settings_new", newTile(WidgetKind.MEASURE, "uptime")?.icon)
    }

    @Test
    fun theTearOffCalendarIsNotOfferedForUptime() {
        assertTrue(retired(WidgetKind.MEASURE, Form.FORM_TIMER, "uptime", GridSize(2, 1)))
        assertTrue(retired(WidgetKind.MEASURE, Form.FORM_CLOCK, "uptime", GridSize(2, 2)))
        assertFalse(retired(WidgetKind.MEASURE, Form.FORM_TIMER, null, GridSize(2, 1)))
    }

    @Test
    fun tileNeedingTwoCellsTakesItsMinimalSizeOnTheChosenCellAndPushesNeighbours() {
        val neighbours = listOf(value("cpu", col = 0), value("disk", col = 2), value("cpu", col = 3))
        val looks = listOf(Triple(WidgetKind.MEASURE, "uptime", ValueShape.TIME), Triple(WidgetKind.WEATHER, null, ValueShape.FILL))
        looks.forEach { (kind, source, shape) ->
            val variant = galleryVariant(kind, source, GridKind.DETAIL, shape)!!
            val landing = landing(kind, variant, neighbours, GridKind.DETAIL, cell = 1 to 0, shape = shape)!!
            val place = landing.placement.place
            assertEquals(Place(col = 1, row = 0, cols = 2, rows = 1), place, "$kind $source")
            assertEquals(neighbours.size, landing.placement.widgets.size, "$kind $source")
            assertTrue(landing.placement.widgets.none { it.gridPlace.overlaps(place) }, "$kind $source")
        }
    }

    @Test
    fun tileKeepsAFreeCellAtItsOwnSizeWithoutPushing() {
        val neighbours = listOf(value("cpu", col = 0), value("disk", col = 3))
        val variant = TileVariant(Form.FORM_RING, GridSize(1, 1), "disk")
        val landing = landing(WidgetKind.MEASURE, variant, neighbours, GridKind.ROW, cell = 1 to 0, shape = ValueShape.FILL)
        assertEquals(Place(col = 1, row = 0, cols = 1, rows = 1), landing?.placement?.place)
        assertEquals(neighbours, landing?.placement?.widgets)
    }

    @Test
    fun tileWithNoRoomEvenAfterPushingIsNotPlaced() {
        val full = listOf(value("cpu", col = 0), value("disk", col = 1), value("disk", col = 2), value("cpu", col = 3))
        val variant = galleryVariant(WidgetKind.MEASURE, "uptime", GridKind.ROW, ValueShape.TIME)!!
        assertNull(landing(WidgetKind.MEASURE, variant, full, GridKind.ROW, cell = 1 to 0, shape = ValueShape.TIME))
    }

    @Test
    fun switchingToIncompatibleDataResetsTheForm() {
        val chip = value("memory", form = Form.FORM_CHIP)
        assertEquals(listOf(Form.FORM_RING), chip.withData(WidgetKind.MEASURE, "disk", ValueShape.FILL)?.forms)
    }

    @Test
    fun valueIdIsLatinAndUnique() {
        assertEquals("nastroenie", valueIdFor("Настроение", emptyList()))
        assertEquals("do_otpuska_2", valueIdFor("До отпуска!", listOf("do_otpuska")))
        assertEquals("value_42", valueIdFor("42", emptyList()))
        assertEquals("value", valueIdFor("???", emptyList()))
    }

    @Test
    fun galleryShowsEachWidgetOnceInItsBestLook() {
        val gallery = galleryOf(DesktopSources, shell = CommandShell.SH)
        assertEquals(
            listOf(
                "COMPUTER" to TileVariant(null, GridSize(3, 1)),
                "battery" to TileVariant(null, GridSize(1, 1), "battery"),
                "uptime" to TileVariant(Form.FORM_TEXT, GridSize(2, 1), "uptime"),
                "MEDIA" to TileVariant(Form.FORM_PLAYER, GridSize(4, 1)),
                "GAME" to TileVariant(Form.FORM_BANNER, GridSize(4, 1)),
                "CHESS" to TileVariant(Form.FORM_RATING, GridSize(2, 1)),
                "app" to TileVariant(Form.FORM_TEXT, GridSize(2, 1), "app"),
                "CLOCK" to TileVariant(Form.FORM_CLOCK, GridSize(2, 1)),
                "WEATHER" to TileVariant(Form.FORM_SKY, GridSize(2, 1)),
                "PHOTOS" to TileVariant(null, GridSize(1, 1)),
                "IMAGE" to TileVariant(null, GridSize(1, 1)),
            ),
            gallery.builtin.map { it.name to it.variant },
        )
    }

    @Test
    fun aWideGalleryLookFallsBackToAnotherFormForASingleCell() {
        val single = GridSize(1, 1)
        val looks = listOf(
            WidgetKind.CLOCK to TileVariant(Form.FORM_CLOCK, GridSize(2, 1)),
            WidgetKind.WEATHER to TileVariant(Form.FORM_SKY, GridSize(2, 1)),
        )
        looks.forEach { (kind, look) ->
            val fallback = fallbackVariants(kind, look, GridKind.DETAIL, ValueShape.FILL)
            assertEquals(look, fallback.first())
            assertTrue(fallback.any { it.size == single && it.form != look.form }, "$kind ${look.source}")
        }
    }

    @Test
    fun galleryShowsOnlySizesTheGridCanHold() {
        val gallery = galleryOf(PhoneSources, GridKind.ROW, CommandShell.SH, stepsSource = true)
        val all = gallery.builtin.map { it.variant } + gallery.values.map { it.entry.variant } + gallery.examples.map { it.variant }
        assertEquals(PhoneSources.size + 7, gallery.builtin.size)
        assertEquals(listOf("status"), gallery.values.map { it.id })
        assertTrue(all.all { it.size.rows == 1 })
    }

    @Test
    fun galleryFallsBackToAnotherFormWhenTheBestOneIsNotOffered() {
        assertEquals(
            TileVariant(Form.FORM_TIMER, GridSize(2, 1), "deadline"),
            galleryVariant(WidgetKind.MEASURE, "deadline", GridKind.ROW, ValueShape.TIME),
        )
        assertEquals(
            TileVariant(Form.FORM_TEXT, GridSize(2, 1), "status"),
            galleryVariant(WidgetKind.MEASURE, "status", GridKind.ROW, ValueShape.TEXT),
        )
    }

    @Test
    fun galleryOrdersSourcesTheSameOnEveryPlatform() {
        val gallery = galleryOf(listOf("app", "meeting", "battery", "alarm"))
        assertEquals(listOf("battery", "app"), gallery.builtin.mapNotNull { it.source })
    }

    @Test
    fun galleryOffersThePhotosAndClipsTileOnEveryPlatform() {
        assertTrue(galleryOf(emptyList()).builtin.any { it.kind == WidgetKind.PHOTOS })
    }

    @Test
    fun galleryGroupsWidgetsByWhatTheyShow() {
        val keys = { platform: List<String> ->
            galleryOf(platform).groups.mapValues { (_, entries) -> entries.map { it.name } }
        }
        assertEquals(
            mapOf(
                GalleryGroup.SYSTEM to listOf("COMPUTER", "battery", "uptime"),
                GalleryGroup.ACTIVITY to listOf("MEDIA", "GAME", "CHESS", "app"),
                GalleryGroup.TIME to listOf("CLOCK", "WEATHER"),
                GalleryGroup.PHOTO to listOf("PHOTOS", "IMAGE"),
            ),
            keys(DesktopSources),
        )
        assertEquals(listOf("battery"), keys(PhoneSources).getValue(GalleryGroup.SYSTEM))
        assertEquals(listOf("MEDIA", "GAME", "CHESS", "app"), keys(PhoneSources).getValue(GalleryGroup.ACTIVITY))
        assertEquals(listOf("CLOCK", "WEATHER"), keys(PhoneSources).getValue(GalleryGroup.TIME))
    }

    @Test
    fun examplesStayInTheOwnGroupAndCommandsFollowTheValueExamples() {
        val examples = galleryOf(DesktopSources, shell = CommandShell.SH).examples
        assertEquals(listOf(ValueKind.TEXT, ValueKind.FILL, ValueKind.DATE), examples.take(3).map { it.kind })
        assertTrue(examples.drop(3).all { it.kind == ValueKind.COMMAND })
    }

    @Test
    fun stepsAreOfferedOnlyWithTheExperimentOn() {
        val offered = { on: Boolean -> galleryOf(PhoneSources, stepsSource = on).builtin.mapNotNull { it.source } }
        assertFalse("steps" in offered(false))
        assertTrue("steps" in offered(true))
    }

    @Test
    fun sleepIsOfferedOnlyWithTheExperimentOn() {
        val offered = { on: Boolean -> galleryOf(PhoneSources + "sleep", stepsSource = on).builtin.mapNotNull { it.source } }
        assertFalse("sleep" in offered(false))
        assertTrue("sleep" in offered(true))
    }

    @Test
    fun aWideTileThatDoesNotFitTheRowStartsTheNextOne() {
        val entries = galleryOf(DesktopSources).groups.getValue(GalleryGroup.SYSTEM)
        val places = pack(entries.map { it.variant.size })
        assertEquals(
            mapOf("COMPUTER" to (0 to 0), "battery" to (0 to 3), "uptime" to (1 to 0)),
            entries.map { it.name }.zip(places.map { it.row to it.col }).toMap(),
        )
    }

    @Test
    fun theSystemGroupOffersOneComputerTileInsteadOfTheResourceValues() {
        val system = galleryOf(DesktopSources).groups.getValue(GalleryGroup.SYSTEM)
        assertEquals(1, system.count { it.kind == WidgetKind.COMPUTER })
        assertTrue(system.none { it.kind == WidgetKind.MEASURE && it.source in computerElements })
        assertTrue(galleryOf(PhoneSources).builtin.none { it.kind == WidgetKind.COMPUTER })
    }

    @Test
    fun aNewComputerTileIsBoundToThisDeviceWithAllParts() {
        val device = "this".encodeUtf8()
        val tile = checkNotNull(newTile(WidgetKind.COMPUTER, null, device = device)).withGridPlace(Place(col = 0, row = 0, cols = 3, rows = 1))
        assertEquals(null, computerIssue(checkNotNull(tile.computer)))
        assertEquals(device, tile.computer?.device)
    }

    @Test
    fun theComputerPartsFollowTheChosenChecksAndSetTheWidth() {
        val tile = checkNotNull(newTile(WidgetKind.COMPUTER, null, device = "this".encodeUtf8())).withGridPlace(Place(col = 0, row = 0, cols = 3, rows = 1))
        val twoParts = tile.togglingComputerPart("memory")
        assertEquals(listOf("cpu", "disk"), twoParts.computer?.elements)
        assertEquals(2, twoParts.gridPlace.cols)
        assertEquals(twoParts, twoParts.togglingComputerPart("cpu"))
        val back = twoParts.togglingComputerPart("memory")
        assertEquals(listOf("cpu", "memory", "disk"), back.computer?.elements)
        assertEquals(3, back.gridPlace.cols)
    }

    @Test
    fun packingNeverOverlapsAndStaysInFourColumns() {
        val sizes = listOf(GridSize(1, 1), GridSize(4, 1), GridSize(2, 2), GridSize(1, 1), GridSize(3, 1), GridSize(1, 1), GridSize(2, 1), GridSize(1, 2))
        val places = pack(sizes)
        assertEquals(sizes, places.map { GridSize(it.cols, it.rows) })
        assertTrue(places.all { it.col >= 0 && it.col + it.cols <= 4 })
        places.forEachIndexed { i, a -> places.drop(i + 1).forEach { b -> assertFalse(a.overlaps(b), "$a $b") } }
    }

    @Test
    fun widerGalleryPacksMoreTilesIntoARow() {
        val sizes = listOf(GridSize(1, 1), GridSize(1, 1), GridSize(2, 1), GridSize(2, 1), GridSize(1, 1), GridSize(4, 2))
        assertEquals(
            listOf(0 to 0, 0 to 1, 0 to 2, 0 to 4, 0 to 6, 1 to 0),
            pack(sizes, columns = 7).map { it.row to it.col },
        )
    }

    @Test
    fun mediaComesAsThePlayerAndTheVinyl() {
        fun media(kind: GridKind) = offeredVariants(WidgetKind.MEDIA, formsFor(WidgetKind.MEDIA), kind)
        assertEquals(
            listOf(TileVariant(Form.FORM_PLAYER, GridSize(4, 2)), TileVariant(Form.FORM_VINYL, GridSize(2, 2))),
            media(GridKind.DETAIL),
        )
        assertEquals(
            listOf(TileVariant(Form.FORM_PLAYER, GridSize(4, 1)), TileVariant(Form.FORM_VINYL, GridSize(2, 1))),
            media(GridKind.ROW),
        )
    }

    @Test
    fun squareMediaFallsBackToSmallerSizes() {
        assertEquals(
            listOf(GridSize(2, 2), GridSize(2, 1), GridSize(1, 1)),
            TileVariant(null, GridSize(2, 2)).fallbacks(WidgetKind.PHOTOS, GridKind.DETAIL),
        )
    }

    @Test
    fun timeClockFormGrowsIntoCountdownRingAndTimeline() {
        assertEquals(
            listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1)),
            preferredSizes(WidgetKind.MEASURE, Form.FORM_CLOCK),
        )
    }

    @Test
    fun textFormOffersSingleAndDoubleWidthTiles() {
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1)), preferredSizes(WidgetKind.MEASURE, Form.FORM_TEXT, "app"))
    }

    @Test
    fun figureFormGrowsIntoStorageSquareAndWideLayoutsOnlyForStorage() {
        val grown = listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1))
        assertEquals(grown, preferredSizes(WidgetKind.MEASURE, Form.FORM_FIGURE, "memory"))
        assertEquals(grown, preferredSizes(WidgetKind.MEASURE, Form.FORM_FIGURE, "disk"))
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1)), preferredSizes(WidgetKind.MEASURE, Form.FORM_FIGURE, "cpu"))
    }

    @Test
    fun ringFormGrowsIntoWideSizesOnlyForSleepWhileStepsStaysOneCell() {
        val grown = listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1))
        assertEquals(listOf(GridSize(1, 1)), preferredSizes(WidgetKind.MEASURE, Form.FORM_RING, "steps"))
        assertEquals(grown, preferredSizes(WidgetKind.MEASURE, Form.FORM_RING, "sleep"))
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1)), preferredSizes(WidgetKind.MEASURE, Form.FORM_RING, "cpu"))
    }

    @Test
    fun timerFormOffersHourPillSizes() {
        assertEquals(
            listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1)),
            preferredSizes(WidgetKind.MEASURE, Form.FORM_TIMER, "uptime"),
        )
    }

    @Test
    fun moonGrowsFromOneCellToTheLunarCycleRow() {
        assertEquals(
            listOf(GridSize(1, 1), GridSize(2, 1), GridSize(1, 2), GridSize(2, 2), GridSize(4, 1)),
            preferredSizes(WidgetKind.WEATHER, Form.FORM_MOON),
        )
    }

    @Test
    fun weatherComesAsSkyTemperatureMoonAndSun() {
        assertEquals(
            listOf(
                TileVariant(Form.FORM_SKY, GridSize(4, 2)),
                TileVariant(Form.FORM_TEMP, GridSize(4, 2)),
                TileVariant(Form.FORM_MOON, GridSize(2, 2)),
                TileVariant(Form.FORM_SUN, GridSize(2, 2)),
            ),
            offeredVariants(WidgetKind.WEATHER, formsFor(WidgetKind.WEATHER), GridKind.DETAIL),
        )
    }

    @Test
    fun chessComesAsRating() {
        fun chess(kind: GridKind) = offeredVariants(WidgetKind.CHESS, formsFor(WidgetKind.CHESS), kind)
        assertEquals(listOf(TileVariant(Form.FORM_RATING, GridSize(4, 2))), chess(GridKind.DETAIL))
        assertEquals(listOf(TileVariant(Form.FORM_RATING, GridSize(2, 1))), chess(GridKind.ROW))
    }

    @Test
    fun clockComesInAllForms() {
        val clock = offeredVariants(WidgetKind.CLOCK, formsFor(WidgetKind.CLOCK), GridKind.DETAIL)
        assertEquals(
            listOf(
                TileVariant(Form.FORM_CLOCK, GridSize(4, 2)),
                TileVariant(Form.FORM_FACE, GridSize(2, 2)),
            ),
            clock,
        )
        assertEquals(
            listOf(GridSize(4, 2), GridSize(2, 2), GridSize(4, 1), GridSize(2, 1), GridSize(1, 1)),
            clock.first().fallbacks(WidgetKind.CLOCK, GridKind.DETAIL),
        )
    }

    @Test
    fun clockWithoutAFormTakesTheClockFormSizes() {
        assertEquals(
            listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1), GridSize(4, 2)),
            preferredSizes(WidgetKind.CLOCK, Form.FORM_CLOCK),
        )
        assertEquals(preferredSizes(WidgetKind.CLOCK, Form.FORM_CLOCK), preferredSizes(WidgetKind.CLOCK, null))
        assertEquals(
            listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1), GridSize(4, 2), GridSize(2, 4), GridSize(3, 4)),
            preferredSizes(WidgetKind.CLOCK, Form.FORM_DAY),
        )
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 2)), preferredSizes(WidgetKind.CLOCK, Form.FORM_FACE))
    }

    @Test
    fun clockOffersTheFaceFirstAndKeepsTheDigitalClockAsTheDefault() {
        assertEquals(listOf(Form.FORM_FACE, Form.FORM_CLOCK), formsOffered(WidgetKind.CLOCK, null, ValueShape.FILL))
        assertEquals(Form.FORM_CLOCK, formsFor(WidgetKind.CLOCK).first())
        val bare = widget(WidgetKind.CLOCK, cols = 2, rows = 2)
        assertEquals(Form.FORM_CLOCK, bare.shownForm)
        assertEquals(Form.FORM_FACE, bare.copy(forms = listOf(Form.FORM_FACE)).shownForm)
    }

    @Test
    fun gallerySplitsBuiltinAndCustomValues() {
        val gallery = galleryOf(listOf("battery"), commands = listOf(Status, Command(id = "battery")))
        assertEquals(listOf("battery"), gallery.builtin.mapNotNull { it.source })
        assertEquals(listOf("status"), gallery.values.map { it.id })
    }

    @Test
    fun commandExamplesAreOfferedOnlyWhereCommandsRun() {
        assertEquals(listOf(ValueKind.TEXT, ValueKind.FILL, ValueKind.DATE), galleryOf(emptyList(), GridKind.ROW).examples.map { it.kind })
        CommandShell.entries.forEach { shell ->
            val commands = galleryOf(emptyList(), GridKind.ROW, shell).examples.filter { it.kind == ValueKind.COMMAND }
            assertEquals(2, commands.size, shell.name)
            assertTrue(commands.all { !it.command?.command?.command.isNullOrEmpty() && it.variant.size == GridSize(2, 1) }, shell.name)
        }
    }

    @Test
    fun examplesPreviewTheirOutputAndNotTheCommand() {
        val examples = galleryOf(emptyList(), shell = CommandShell.SH).examples
        val ping = examples.single { it.previewId == "example_ping" }
        assertEquals(Value(text = TextValue(text = "14 ms")), ping.sample("in a call"))
    }
}
