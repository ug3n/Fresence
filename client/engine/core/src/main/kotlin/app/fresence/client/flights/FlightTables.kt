package app.fresence.client.flights

class Airport(val iata: String, val latitude: Double, val longitude: Double, val icao: String?, val zoneId: String)

class FlightTables(airlinesTsv: String, airportsTsv: String) {
    private val icaoByIata: Map<String, String> = buildMap {
        for (line in airlinesTsv.lineSequence()) {
            val cells = line.split('\t')
            if (cells.size >= AIRLINE_COLUMNS) putIfAbsent(cells[0], cells[1])
        }
    }

    private val airportsByIata: Map<String, Airport> = buildMap {
        for (line in airportsTsv.lineSequence()) {
            val cells = line.split('\t')
            if (cells.size < AIRPORT_COLUMNS) continue
            val latitude = cells[1].toDoubleOrNull() ?: continue
            val longitude = cells[2].toDoubleOrNull() ?: continue
            putIfAbsent(cells[0], Airport(cells[0], latitude, longitude, cells[3].ifEmpty { null }, cells[4]))
        }
    }

    fun airlineIcao(iata: String): String? = icaoByIata[iata.trim().uppercase()]

    fun airport(iata: String): Airport? = airportsByIata[iata.trim().uppercase()]

    fun callsign(flightNumber: String): String? {
        val match = FLIGHT_NUMBER.matchEntire(flightNumber.trim().uppercase()) ?: return null
        val icao = icaoByIata[match.groupValues[1]] ?: return null
        return icao + match.groupValues[2].trimStart('0').ifEmpty { "0" }
    }

    companion object {
        private const val AIRLINE_COLUMNS = 2
        private const val AIRPORT_COLUMNS = 5
        private val FLIGHT_NUMBER = Regex("([A-Z0-9]{2}) ?(\\d{1,4}[A-Z]?)")

        val Bundled: FlightTables by lazy {
            FlightTables(resource("airlines.tsv"), resource("airports.tsv"))
        }

        private fun resource(name: String): String {
            val stream = FlightTables::class.java.getResourceAsStream("/app/fresence/client/flights/$name")
            checkNotNull(stream) { "flights_table_missing name=$name" }
            return stream.use { it.readBytes().decodeToString() }
        }
    }
}
