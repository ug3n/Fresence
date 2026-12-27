package app.fresence.client.flights

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightTablesTest {
    private val tables = FlightTables.Bundled

    @Test
    fun flightNumberBecomesCallsign() {
        assertEquals("AFL1234", tables.callsign("SU1234"))
        assertEquals("AFL1234", tables.callsign("su 1234"))
        assertEquals("AFL1234", tables.callsign("  Su1234 "))
    }

    @Test
    fun airlineCodeWithADigitResolves() {
        assertEquals("EZY6019", tables.callsign("U26019"))
        assertEquals("EZY6019", tables.callsign("U2 6019"))
    }

    @Test
    fun leadingZerosOfTheNumberAreDropped() {
        assertEquals("AFL12", tables.callsign("SU0012"))
    }

    @Test
    fun unknownAirlineOrMalformedNumberHasNoCallsign() {
        assertNull(tables.callsign("ZZ999"))
        assertNull(tables.callsign("SU"))
        assertNull(tables.callsign("1234"))
        assertNull(tables.callsign("SU12345"))
        assertNull(tables.callsign(""))
    }

    @Test
    fun airportCarriesCoordinatesIcaoAndZone() {
        val svo = assertNotNull(tables.airport("SVO"))
        assertEquals(55.9775, svo.latitude, 0.01)
        assertEquals(37.3867, svo.longitude, 0.03)
        assertEquals("UUEE", svo.icao)
        assertEquals("Europe/Moscow", svo.zoneId)
        assertEquals("America/New_York", tables.airport("jfk")?.zoneId)
        assertNull(tables.airport("QQQ"))
    }

    @Test
    fun duplicateAirlineCodeKeepsTheFirstRow() {
        val airlines = "AB\tAAA\nAB\tBBB\nCD\tCCC\n"
        val small = FlightTables({ airlines }, { "" })
        assertEquals("AAA", small.airlineIcao("AB"))
        assertEquals("CCC", small.airlineIcao("CD"))
    }

    @Test
    fun bundledAirlineTableHasNoDuplicateCodes() {
        val codes = bundled("airlines.tsv").lines().filter { it.isNotEmpty() }.map { it.substringBefore('\t') }
        assertEquals(codes.size, codes.toSet().size)
        assertTrue(codes.size > 500)
    }

    @Test
    fun everyBundledAirportResolves() {
        val codes = bundled("airports.tsv").lines().filter { it.isNotEmpty() }.map { it.substringBefore('\t') }
        assertEquals(emptyList(), codes.filter { tables.airport(it) == null })
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun theStartOfTheEngineReadsNoTable() {
        val unread = { error("a table was read before a lookup") }
        FlightTables(unread, unread)
    }

    private fun bundled(name: String) = checkNotNull(FlightTables::class.java.getResourceAsStream("/app/fresence/client/flights/$name"))
        .use { it.readBytes().decodeToString() }
}
