package app.fresence.client.refresh

import app.fresence.model.AccountId
import app.fresence.model.IQAIR
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import app.fresence.model.Elements as Registry

private const val AQI_MAX = 500
private const val LAT_E1_MAX = 900
private const val LON_E1_MAX = 1800
private const val ALTITUDE_MIN_M = -500f
private const val ALTITUDE_MAX_M = 20_000f
private const val SPEED_MAX_KMH = 1300f
private const val LAT_MAX = 90f
private const val LON_MAX = 180f
private const val TRACK_MAX = 360f
const val REFRESHED_PREFIX = "refreshed:"

class RefreshSource(
    val element: String,
    val provider: String?,
    val openLimit: Duration,
    val trayLimit: Duration,
    val tileOf: (Widget) -> ElementRef?,
    val hasBody: (Element) -> Boolean,
    val inRange: (Element) -> Boolean,
    val inputMatches: (input: Element?, tile: Widget, value: Element) -> Boolean,
) {
    val validFor: Duration = checkNotNull(Registry.spec(element)) { "refresh_source_without_element id=$element" }.validFor
}

object RefreshChecks {
    const val FUTURE = "future"
    const val OLDER_THAN_OWNER = "older_than_owner"
    const val RANGE = "range"
    const val INPUT = "input"
    const val BODY = "body"
}

object RefreshSources {
    const val AIR = "air"
    const val FLIGHT = "flight"

    val air = RefreshSource(
        element = AIR,
        provider = IQAIR,
        openLimit = 1.hours,
        trayLimit = 3.hours,
        tileOf = { it.air?.ref },
        hasBody = { it.air != null },
        inRange = { element ->
            val air = element.air
            air != null && air.us_aqi in 0..AQI_MAX && air.lat_e1 in -LAT_E1_MAX..LAT_E1_MAX && air.lon_e1 in -LON_E1_MAX..LON_E1_MAX
        },
        inputMatches = { input, _, value ->
            val own = input?.air
            val air = value.air
            own == null || (air != null && own.lat_e1 == air.lat_e1 && own.lon_e1 == air.lon_e1)
        },
    )

    val flight = RefreshSource(
        element = FLIGHT,
        provider = null,
        openLimit = 5.minutes,
        trayLimit = 15.minutes,
        tileOf = { it.flight?.ref },
        hasBody = { it.flight != null },
        inRange = { element ->
            val flight = element.flight
            flight != null && flight.altitude_m in ALTITUDE_MIN_M..ALTITUDE_MAX_M && flight.ground_speed_kmh in 0f..SPEED_MAX_KMH &&
                flight.lat_deg in -LAT_MAX..LAT_MAX && flight.lon_deg in -LON_MAX..LON_MAX && flight.track_deg in 0f..TRACK_MAX
        },
        inputMatches = { _, tile, value ->
            val wanted = tile.flight?.callsign.orEmpty()
            wanted.isNotEmpty() && value.flight?.callsign.equals(wanted, ignoreCase = true)
        },
    )

    val all: List<RefreshSource> = listOf(air, flight)

    private val byElement = all.associateBy { it.element }

    fun of(element: String): RefreshSource? = byElement[element]

    fun refreshable(element: String): Boolean = element in byElement
}

fun refreshedId(owner: AccountId, element: String): String = "$REFRESHED_PREFIX${owner.bytes.hex()}:$element"
