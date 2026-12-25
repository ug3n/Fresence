package app.fresence.client.refresh

import app.fresence.model.AccountId
import app.fresence.model.IQAIR
import okio.ByteString.Companion.decodeHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import app.fresence.model.Elements as Registry

class RefreshSourcesTest {
    @Test
    fun onlyAirQualityAndFlightAreRefreshable() {
        val refreshable = Registry.all.map { it.id }.filter(RefreshSources::refreshable)
        assertEquals(listOf("air", "flight"), refreshable)
        assertFalse(RefreshSources.refreshable("weather"))
        assertFalse(RefreshSources.refreshable("chess"))
    }

    @Test
    fun airHasHourlyAndTrayLimitsOfThreeHoursAndAKey() {
        val air = assertNotNull(RefreshSources.of("air"))
        assertEquals(1.hours, air.openLimit)
        assertEquals(3.hours, air.trayLimit)
        assertEquals(IQAIR, air.provider)
        assertEquals(6.hours, air.validFor)
    }

    @Test
    fun flightHasFiveAndFifteenMinuteLimitsAndNeedsNoKey() {
        val flight = assertNotNull(RefreshSources.of("flight"))
        assertEquals(5.minutes, flight.openLimit)
        assertEquals(15.minutes, flight.trayLimit)
        assertEquals(null, flight.provider)
        assertEquals(30.minutes, flight.validFor)
    }

    @Test
    fun refreshedIdNamesTheOwnerAccountInHexAndTheElement() {
        val owner = AccountId("0a0b".decodeHex())
        assertEquals("refreshed:0a0b:air", refreshedId(owner, "air"))
        assertTrue(refreshedId(owner, "flight").startsWith(REFRESHED_PREFIX))
    }
}
