package app.fresence.client.refresh

import app.fresence.client.crypto.wireOf
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Refreshed
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val bob = AccountId("bob".encodeUtf8())
private val alice = AccountId("alice".encodeUtf8())
private val mark = AccountId("mark".encodeUtf8())
private val bobPhone = DeviceId("bob-phone".encodeUtf8())
private val now = Instant.parse("2027-03-04T12:00:00Z")
private val airTile = Widget(air = AirTile(ref = ElementRef(element = "air")))
private val flightTile = Widget(flight = FlightTile(ref = ElementRef(element = "flight"), callsign = "AFL1234"))

private fun air(aqi: Int = 80, lat: Int = 558, lon: Int = 376) = AirQuality(us_aqi = aqi, main_pollutant = "p2", lat_e1 = lat, lon_e1 = lon, city = "Moscow")

private fun ownerAir(at: Instant, body: AirQuality = air()) = OwnerValue(
    bobPhone,
    Element(id = "air", observed_at = wireOf(at), valid_for = com.squareup.wire.Duration.ofSeconds(6 * 3600, 0), air = body),
    at,
)

private fun refreshedAir(by: AccountId, at: Instant, body: AirQuality = air()) = Refresh(
    by,
    at,
    Element(id = refreshedId(bob, "air"), refreshed = Refreshed(owner_account = bob.bytes, element = "air", fetched_at = wireOf(at), air = body)),
)

private fun refreshedFlight(by: AccountId, at: Instant, callsign: String = "AFL1234", altitude: Float = 11_000f, speed: Float = 800f) = Refresh(
    by,
    at,
    Element(
        id = refreshedId(bob, "flight"),
        refreshed = Refreshed(
            owner_account = bob.bytes,
            element = "flight",
            fetched_at = wireOf(at),
            flight = Flight(callsign = callsign, lat_deg = 56f, lon_deg = 38f, altitude_m = altitude, ground_speed_kmh = speed, track_deg = 270f),
        ),
    ),
)

private fun selectAir(owner: OwnerValue?, vararg refreshes: Refresh) = select(RefreshSources.air, airTile, "air", owner, refreshes.toList(), now)

private fun selectFlight(vararg refreshes: Refresh) = select(RefreshSources.flight, flightTile, "flight", null, refreshes.toList(), now)

private fun Selection.checks() = drops.map { it.check }

class RefreshSelectionTest {
    @Test
    fun theOwnValueIsShownWhenNobodyRefreshed() {
        val choice = assertNotNull(selectAir(ownerAir(now - 2.hours)).choice)
        assertNull(choice.by)
        assertEquals(now - 2.hours, choice.at)
    }

    @Test
    fun aFriendsNewerValueBeatsTheOwnersOlderOne() {
        val owner = ownerAir(now - 2.hours, air(aqi = 40))
        val selection = selectAir(owner, refreshedAir(alice, now, air(aqi = 90)))
        val choice = assertNotNull(selection.choice)
        assertEquals(alice, choice.by)
        assertEquals(90, choice.element.air?.us_aqi)
        assertEquals(now, choice.at)
        assertEquals(emptyList(), selection.drops)
    }

    @Test
    fun theChosenElementCarriesTheFetchTimeAndTheSourcesLifetime() {
        val element = assertNotNull(selectAir(ownerAir(now - 2.hours), refreshedAir(alice, now)).choice).element
        assertEquals("air", element.id)
        assertEquals(wireOf(now), element.observed_at)
        assertEquals(6 * 3600L, element.valid_for?.getSeconds())
    }

    @Test
    fun theFreshestOfSeveralRefreshesWins() {
        val selection = selectAir(ownerAir(now - 5.hours), refreshedAir(alice, now - 2.hours), refreshedAir(mark, now - 1.hours))
        assertEquals(mark, selection.choice?.by)
    }

    @Test
    fun aValueFromTheFutureIsDroppedAndTheOlderValidOneStays() {
        val selection = selectAir(ownerAir(now - 3.hours), refreshedAir(mark, now + 1.hours))
        assertEquals(listOf(RefreshChecks.FUTURE), selection.checks())
        assertNull(selection.choice?.by)
        assertEquals(now - 3.hours, selection.choice?.at)
    }

    @Test
    fun twoMinutesAheadPassesAndMoreDoesNot() {
        assertEquals(emptyList(), selectAir(ownerAir(now - 3.hours), refreshedAir(mark, now + 2.minutes)).checks())
        assertEquals(listOf(RefreshChecks.FUTURE), selectAir(ownerAir(now - 3.hours), refreshedAir(mark, now + 2.minutes + 1.seconds)).checks())
    }

    @Test
    fun aValueOlderThanTheOwnersIsDropped() {
        val selection = selectAir(ownerAir(now - 1.hours), refreshedAir(alice, now - 2.hours))
        assertEquals(listOf(RefreshChecks.OLDER_THAN_OWNER), selection.checks())
        assertNull(selection.choice?.by)
    }

    @Test
    fun anAqiOutsideTheRangeIsDropped() {
        assertEquals(listOf(RefreshChecks.RANGE), selectAir(ownerAir(now - 2.hours), refreshedAir(alice, now, air(aqi = 900))).checks())
        assertEquals(listOf(RefreshChecks.RANGE), selectAir(ownerAir(now - 2.hours), refreshedAir(alice, now, air(aqi = -1))).checks())
        assertEquals(emptyList(), selectAir(ownerAir(now - 2.hours), refreshedAir(alice, now, air(aqi = 500))).checks())
    }

    @Test
    fun aCellOtherThanTheOwnersLastOneIsDropped() {
        val selection = selectAir(ownerAir(now - 2.hours), refreshedAir(alice, now, air(lat = 525, lon = 134)))
        assertEquals(listOf(RefreshChecks.INPUT), selection.checks())
        assertNull(selection.choice?.by)
    }

    @Test
    fun aRefreshedElementWithoutTheSourcesBodyIsDropped() {
        val wrong = Refresh(
            alice,
            now,
            Element(id = refreshedId(bob, "air"), refreshed = Refreshed(owner_account = bob.bytes, element = "air", fetched_at = wireOf(now))),
        )
        assertEquals(listOf(RefreshChecks.BODY), selectAir(ownerAir(now - 2.hours), wrong).checks())
    }

    @Test
    fun withoutAnOwnValueTheFreshestPlausibleRefreshStands() {
        val selection = selectAir(null, refreshedAir(alice, now - 1.hours))
        assertEquals(alice, selection.choice?.by)
    }

    @Test
    fun aFlightAltitudeOver20KmOrASpeedOver1300KmhIsDropped() {
        assertEquals(listOf(RefreshChecks.RANGE), selectFlight(refreshedFlight(alice, now, altitude = 21_000f)).checks())
        assertEquals(listOf(RefreshChecks.RANGE), selectFlight(refreshedFlight(alice, now, speed = 1_500f)).checks())
        assertEquals(emptyList(), selectFlight(refreshedFlight(alice, now)).checks())
    }

    @Test
    fun aFlightWithAnotherCallsignThanTheTileIsDropped() {
        assertEquals(listOf(RefreshChecks.INPUT), selectFlight(refreshedFlight(alice, now, callsign = "SBI4321")).checks())
    }

    @Test
    fun withoutAnOwnValueTheCellComesFromTheFreshestRefreshedValueAndAnotherCellIsDropped() {
        val other = air(lat = 525, lon = 134)
        val selection = selectAir(
            null,
            refreshedAir(alice, now - 10.minutes),
            refreshedAir(mark, now - 40.minutes),
            refreshedAir(mark, now - 30.minutes, other),
        )

        assertEquals(558 to 376, selection.input?.air?.let { it.lat_e1 to it.lon_e1 })
        assertEquals(listOf(RefreshChecks.INPUT), selection.checks())
        assertEquals(alice, selection.choice?.by)
    }

    @Test
    fun theOwnersCellOutranksRefreshedOnesWhileTheOwnerValueExists() {
        val other = air(lat = 525, lon = 134)
        val selection = selectAir(ownerAir(now - 3.hours), refreshedAir(mark, now, other))

        assertEquals(558 to 376, selection.input?.air?.let { it.lat_e1 to it.lon_e1 })
        assertEquals(listOf(RefreshChecks.INPUT), selection.checks())
    }

    @Test
    fun aRefreshedValueFromAClockAheadDoesNotSetTheCell() {
        val selection = selectAir(null, refreshedAir(alice, now - 10.minutes), refreshedAir(mark, now + 1.hours, air(lat = 525, lon = 134)))

        assertEquals(558 to 376, selection.input?.air?.let { it.lat_e1 to it.lon_e1 })
        assertEquals(listOf(RefreshChecks.FUTURE), selection.checks())
    }

    @Test
    fun aRefreshedValuePastItsLifeIsNotShownAndAnOlderOwnValueStays() {
        val selection = selectAir(ownerAir(now - 9.hours), refreshedAir(alice, now - 7.hours))

        assertEquals(emptyList(), selection.checks())
        assertNull(selection.choice?.by)
        assertEquals(now - 9.hours, selection.choice?.at)
    }
}
