package app.fresence.ui.editor

import fresence.content.v1.Date
import fresence.content.v1.FlightTile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val AIRPORT_LENGTH = 3
private const val NUMBER_LIMIT = 7
private const val CALLSIGN_LIMIT = 8
private const val NUMBER_HINT_LENGTH = 3
private val FlightNumber = Regex("[A-Z0-9]{2}\\d{1,4}[A-Z]?")

// date: ISO yyyy-mm-dd, the local date of departure.
@Serializable
data class FlightEntry(
    @SerialName("number") val number: String = "",
    @SerialName("callsign") val callsign: String = "",
    @SerialName("date") val date: String? = null,
    @SerialName("origin") val origin: String = "",
    @SerialName("destination") val destination: String = "",
)

class FlightLookup(val callsign: (String) -> String?, val airport: (String) -> Boolean)

enum class FlightProblem { Number, Origin, Destination }

private fun String.ascii() = filter { it.code < 128 && it.isLetterOrDigit() }.uppercase()

val FlightEntry.hasNumber: Boolean get() = FlightNumber.matches(number)

fun FlightEntry.callsignDerived(lookup: FlightLookup): Boolean = hasNumber && lookup.callsign(number) != null

fun FlightEntry.airlineUnknown(lookup: FlightLookup): Boolean = hasNumber && lookup.callsign(number) == null

fun FlightEntry.withNumber(text: String, lookup: FlightLookup): FlightEntry {
    val next = text.ascii().take(NUMBER_LIMIT)
    val derived = next.takeIf { FlightNumber.matches(it) }?.let(lookup.callsign)
    return copy(number = next, callsign = derived ?: callsign.takeUnless { callsignDerived(lookup) }.orEmpty())
}

fun FlightEntry.withCallsign(text: String): FlightEntry = copy(callsign = text.ascii().take(CALLSIGN_LIMIT))

fun FlightEntry.withDate(date: LocalDate?): FlightEntry = copy(date = date?.toString())

private fun String.airport() = filter { it.code < 128 && it.isLetter() }.uppercase().take(AIRPORT_LENGTH)

fun FlightEntry.withOrigin(text: String): FlightEntry = copy(origin = text.airport())

fun FlightEntry.withDestination(text: String): FlightEntry = copy(destination = text.airport())

val FlightEntry.localDate: LocalDate? get() = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

fun FlightEntry.problems(lookup: FlightLookup): Set<FlightProblem> = buildSet {
    if (number.length >= NUMBER_HINT_LENGTH && !hasNumber) add(FlightProblem.Number)
    if (origin.length == AIRPORT_LENGTH && !lookup.airport(origin)) add(FlightProblem.Origin)
    if (destination.length == AIRPORT_LENGTH && !lookup.airport(destination)) add(FlightProblem.Destination)
}

internal fun FlightTile.withEntry(entry: FlightEntry): FlightTile {
    val before = toEntry()
    val editedDate = if (entry.date == before.date) {
        date
    } else {
        entry.localDate?.let {
            (date ?: Date()).copy(year = it.year, month = it.month.number, day = it.day)
        }
    }
    return copy(
        flight_number = entry.number,
        callsign = entry.callsign,
        date = editedDate,
        origin = entry.origin,
        destination = entry.destination,
    )
}

internal fun FlightTile.toEntry(): FlightEntry = FlightEntry(
    number = flight_number,
    callsign = callsign,
    date = date?.takeIf { it.year > 0 }?.let { runCatching { LocalDate(it.year, it.month, it.day).toString() }.getOrNull() },
    origin = origin,
    destination = destination,
)
