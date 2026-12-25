package app.fresence.client.refresh

import app.fresence.client.flights.Airport
import app.fresence.client.flights.FlightTables
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import fresence.content.v1.Date
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val EARTH_RADIUS_KM = 6371.0088
private const val LANDED_ON_GROUND_KM = 30.0
private const val NEAR_DESTINATION_KM = 100.0
private const val LANDING_ALTITUDE_M = 3000f
private const val MIN_SPEED_KMH = 50f
private val LOST_AFTER = 15.minutes
private val HIDE_AFTER_LANDING = 12.hours
private val HIDE_AFTER_DATE_START = 36.hours
private val WINDOW_LEAD = 3.hours

data class Sighting(val flight: Flight, val at: Instant)

// eta is the time to the destination from the last position, so it counts from lastSeen.
class FlightStatus(val phase: FlightPhase, val eta: Duration?, val lastSeen: Instant?)

object FlightTimeline {
    fun dateStart(date: Date, origin: Airport): Instant? = try {
        val zone = ZoneId.of(origin.zoneId)
        Instant.fromEpochMilliseconds(LocalDate.of(date.year, date.month, date.day).atStartOfDay(zone).toInstant().toEpochMilli())
    } catch (_: DateTimeException) {
        null
    }

    fun window(dateStart: Instant): ClosedRange<Instant> = (dateStart - WINDOW_LEAD)..(dateStart + HIDE_AFTER_DATE_START)

    fun status(sighting: Sighting?, destination: Airport, dateStart: Instant, now: Instant): FlightStatus {
        val seen = sighting?.at
        if (now >= dateStart + HIDE_AFTER_DATE_START) return FlightStatus(FlightPhase.Hidden, null, seen)
        if (sighting == null) return FlightStatus(FlightPhase.Scheduled, null, null)
        val flight = sighting.flight
        val km = distanceKm(flight.lat_deg.toDouble(), flight.lon_deg.toDouble(), destination.latitude, destination.longitude)
        val unseen = now - sighting.at
        val near = km <= NEAR_DESTINATION_KM
        val landed = (flight.on_ground && km <= LANDED_ON_GROUND_KM) || (unseen >= LOST_AFTER && near)
        return when {
            landed && now >= sighting.at + HIDE_AFTER_LANDING -> FlightStatus(FlightPhase.Hidden, null, seen)
            landed -> FlightStatus(FlightPhase.Landed, null, seen)
            flight.on_ground -> FlightStatus(FlightPhase.Scheduled, null, seen)
            unseen >= LOST_AFTER -> FlightStatus(FlightPhase.LostSignal, null, seen)
            near && flight.altitude_m < LANDING_ALTITUDE_M -> FlightStatus(FlightPhase.Landing, null, seen)
            else -> FlightStatus(FlightPhase.InAir, eta(km, flight.ground_speed_kmh), seen)
        }
    }

    // No entry for a tile without a date or with an airport the tables do not know. LostSignal keeps the last position's share.
    fun view(tables: FlightTables, tile: FlightTile, seen: Sighting?, now: Instant): FlightView? {
        val date = tile.date ?: return null
        val origin = tables.airport(tile.origin) ?: return null
        val destination = tables.airport(tile.destination) ?: return null
        val start = dateStart(date, origin) ?: return null
        val status = status(seen, destination, start, now)
        val progress = when (status.phase) {
            FlightPhase.Scheduled, FlightPhase.Hidden -> 0f
            FlightPhase.Landed -> 1f
            else -> seen?.let { flownShare(origin, destination, it.flight) } ?: 0f
        }
        return FlightView(status.phase, status.eta, status.lastSeen, progress)
    }

    private fun flownShare(origin: Airport, destination: Airport, last: Flight): Float {
        val total = distanceKm(origin.latitude, origin.longitude, destination.latitude, destination.longitude)
        if (total <= 0.0) return 0f
        val remaining = distanceKm(last.lat_deg.toDouble(), last.lon_deg.toDouble(), destination.latitude, destination.longitude)
        return (1 - remaining / total).coerceIn(0.0, 1.0).toFloat()
    }

    private fun eta(km: Double, speedKmh: Float): Duration? = if (speedKmh < MIN_SPEED_KMH) null else (km / speedKmh).hours
}

// Whether the owner's own flight source keeps polling: inside the date window and until the aircraft has landed. The
// landing is remembered per tile because the landed sighting expires long before the window closes.
class FlightPolling(private val tables: FlightTables, private val latch: LandedLatch = LandedLatch.InMemory()) {
    suspend fun active(tile: FlightTile?, seen: Sighting?, now: Instant): Boolean {
        val date = tile?.date ?: return false
        val origin = tables.airport(tile.origin) ?: return false
        val start = FlightTimeline.dateStart(date, origin) ?: return false
        val window = FlightTimeline.window(start)
        if (now !in window || latch.isOver(tile, window.endInclusive)) return false
        val destination = tables.airport(tile.destination) ?: return true
        val phase = FlightTimeline.status(seen, destination, start, now).phase
        if (phase != FlightPhase.Landed && phase != FlightPhase.Hidden) return true
        latch.markOver(tile, window.endInclusive)
        return false
    }
}

interface LandedLatch {
    fun isOver(tile: FlightTile, until: Instant): Boolean

    suspend fun markOver(tile: FlightTile, until: Instant)

    class InMemory : LandedLatch {
        private var over: FlightTile? = null

        override fun isOver(tile: FlightTile, until: Instant) = tile == over

        override suspend fun markOver(tile: FlightTile, until: Instant) {
            over = tile
        }
    }
}

fun distanceKm(latA: Double, lonA: Double, latB: Double, lonB: Double): Double {
    val phiA = Math.toRadians(latA)
    val phiB = Math.toRadians(latB)
    val dPhi = phiB - phiA
    val dLambda = Math.toRadians(lonB - lonA)
    val a = sin(dPhi / 2).pow(2) + cos(phiA) * cos(phiB) * sin(dLambda / 2).pow(2)
    return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(a)))
}
