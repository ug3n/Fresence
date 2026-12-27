package app.fresence.client.flights

class Airport(val iata: String, val latitude: Double, val longitude: Double, val icao: String?, val zoneId: String)

class FlightTables(airlinesTsv: () -> String, airportsTsv: () -> String) {
    private val airlineRows by lazy { rowsByIata(airlinesTsv()) }
    private val airportRows by lazy { rowsByIata(airportsTsv()) }

    fun airlineIcao(iata: String): String? = airlineRows[iata.trim().uppercase()]?.split('\t')?.getOrNull(1)

    fun airport(iata: String): Airport? {
        val cells = airportRows[iata.trim().uppercase()]?.split('\t') ?: return null
        if (cells.size < AIRPORT_COLUMNS) return null
        val latitude = cells[1].toDoubleOrNull() ?: return null
        val longitude = cells[2].toDoubleOrNull() ?: return null
        return Airport(cells[0], latitude, longitude, cells[3].ifEmpty { null }, cells[4])
    }

    fun callsign(flightNumber: String): String? {
        val match = FLIGHT_NUMBER.matchEntire(flightNumber.trim().uppercase()) ?: return null
        val icao = airlineIcao(match.groupValues[1]) ?: return null
        return icao + match.groupValues[2].trimStart('0').ifEmpty { "0" }
    }

    private fun rowsByIata(tsv: String): Map<String, String> = buildMap {
        for (line in tsv.lineSequence()) putIfAbsent(line.substringBefore('\t'), line)
    }

    companion object {
        private const val AIRPORT_COLUMNS = 5
        private val FLIGHT_NUMBER = Regex("([A-Z0-9]{2}) ?(\\d{1,4}[A-Z]?)")

        val Bundled = FlightTables({ resource("airlines.tsv") }, { resource("airports.tsv") })

        private fun resource(name: String): String {
            val stream = FlightTables::class.java.getResourceAsStream("/app/fresence/client/flights/$name")
            checkNotNull(stream) { "flights_table_missing name=$name" }
            return stream.use { it.readBytes().decodeToString() }
        }
    }
}
