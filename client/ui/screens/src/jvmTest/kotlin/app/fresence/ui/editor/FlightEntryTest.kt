package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.FLIGHT_ELEMENT
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.WidgetKind
import fresence.content.v1.AirTile
import fresence.content.v1.Date
import fresence.content.v1.ElementRef
import fresence.content.v1.FlightTile
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightEntryTest {
    private val lookup = FlightLookup(
        callsign = { number -> number.takeIf { it.startsWith("SU") }?.let { "AFL" + it.drop(2) } },
        airport = { it in setOf("SVO", "LED") },
    )

    private fun FlightEntry.toTile() = FlightTile(ref = ElementRef(element = FLIGHT_ELEMENT)).withEntry(this)

    @Test
    fun aKnownAirlineFillsTheCallsignFromTheNumber() {
        val entry = FlightEntry().withNumber("su1234", lookup)

        assertEquals("SU1234", entry.number)
        assertEquals("AFL1234", entry.callsign)
        assertTrue(entry.callsignDerived(lookup))
        assertFalse(entry.airlineUnknown(lookup))
    }

    @Test
    fun anUnknownAirlineAsksForTheCallsignAndKeepsWhatWasTyped() {
        val entry = FlightEntry().withNumber("XX99", lookup)

        assertTrue(entry.airlineUnknown(lookup))
        assertEquals("", entry.callsign)
        assertEquals("XYZ99", entry.withCallsign("xyz 99").callsign)
        assertEquals("XYZ99", entry.withCallsign("xyz99").withNumber("XX98", lookup).callsign)
    }

    @Test
    fun aDerivedCallsignDoesNotOutliveTheNumberItCameFrom() {
        val entry = FlightEntry().withNumber("SU1234", lookup)

        assertEquals("", entry.withNumber("XX1234", lookup).callsign)
        assertEquals("", entry.withNumber("S", lookup).callsign)
        assertEquals("AFL12", entry.withNumber("SU12", lookup).callsign)
    }

    @Test
    fun airportCodesAreUppercaseLettersOfThreeAndAnUnknownOneIsAProblem() {
        val entry = FlightEntry().withOrigin("sv1o2").withDestination("xyz")

        assertEquals("SVO", entry.origin)
        assertEquals("XYZ", entry.destination)
        assertEquals(setOf(FlightProblem.Destination), entry.problems(lookup))
        assertEquals(emptySet(), entry.withOrigin("sv").withDestination("le").problems(lookup))
    }

    @Test
    fun aMalformedNumberIsAProblemOnlyOnceItLooksTyped() {
        assertEquals(emptySet(), FlightEntry(number = "SU").problems(lookup))
        assertEquals(setOf(FlightProblem.Number), FlightEntry(number = "SUA").problems(lookup))
        assertEquals(emptySet(), FlightEntry(number = "SU1").problems(lookup))
    }

    @Test
    fun theDateIsKeptAsAnIsoDayAndAnEmptyOneReadsAsNone() {
        val entry = FlightEntry().withDate(LocalDate(2026, 11, 10))

        assertEquals("2026-11-10", entry.date)
        assertEquals(LocalDate(2026, 11, 10), entry.localDate)
        assertNull(entry.withDate(null).localDate)
        assertNull(entry.copy(date = "soon").localDate)
    }

    @Test
    fun aFlightEntryGoesIntoTheTileAndBackWithItsDate() {
        val entry = FlightEntry("SU1234", "AFL1234", "2026-11-10", "SVO", "LED")

        val tile = entry.toTile()

        assertEquals("flight", tile.ref?.element)
        assertEquals(Triple(2026, 11, 10), tile.date?.let { Triple(it.year, it.month, it.day) })
        assertEquals(entry, tile.toEntry())
        assertNull(FlightEntry().toTile().date)
        assertNull(FlightEntry().toTile().toEntry().date)
    }

    @Test
    fun airAndFlightWidgetsKeepTheirOtherFieldsWhenTheFlightIsEdited() {
        val unknown = ByteString.of(0x98.toByte(), 0x06, 0x01)
        val ref = ElementRef(element = "flight", device = ByteString.of(1, 2, 3), unknownFields = unknown)
        val air = Widget(place = Place(col = 0, row = 0, cols = 2, rows = 1), air = AirTile())
        val tile = FlightTile(
            ref = ref,
            flight_number = "SU1234",
            callsign = "AFL1234",
            origin = "SVO",
            destination = "LED",
            date = Date(year = 2026, month = 11, day = 10, unknownFields = unknown),
            unknownFields = unknown,
        )
        val flight = Widget(place = Place(col = 2, row = 0, cols = 2, rows = 1), flight = tile, unknownFields = unknown)
        val layout = Layout(row = listOf(air, flight))
        val edited = flight.copy(flight = tile.withEntry(tile.toEntry().withOrigin("LED")))
        val written = layout.copy(row = listOf(air, edited))

        assertEquals(listOf(air, flight.copy(flight = tile.copy(origin = "LED"))), written.row)
        assertNull(edited.fallback)
        val dated = tile.withEntry(tile.toEntry().withDate(LocalDate(2026, 11, 12)))
        assertEquals(tile.copy(date = tile.date!!.copy(day = 12)), dated)
        val unrecognisedDate = tile.copy(date = Date(year = 0, unknownFields = unknown))
        assertEquals(
            unrecognisedDate.copy(origin = "LED"),
            unrecognisedDate.withEntry(unrecognisedDate.toEntry().withOrigin("LED")),
        )
    }

    @Test
    fun theAirTileOffersOneByOneAndTheFlightTileDoesNot() {
        assertEquals(listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2)), preferredSizes(WidgetKind.AIR, null))
        assertEquals(listOf(GridSize(2, 1), GridSize(2, 2), GridSize(4, 1)), preferredSizes(WidgetKind.FLIGHT, null))
        assertTrue(galleryVariant(WidgetKind.FLIGHT, null, GridKind.ROW, ValueShape.FILL)!!.size != GridSize(1, 1))
    }
}
