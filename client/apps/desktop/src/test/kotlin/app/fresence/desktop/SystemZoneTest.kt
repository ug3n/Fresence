package app.fresence.desktop

import app.fresence.desktop.linux.zoneIdOfLocaltimeLink
import app.fresence.desktop.windows.windowsOffsetSeconds
import kotlin.test.Test
import kotlin.test.assertEquals

class SystemZoneTest {
    @Test
    fun bishkekIsSixHoursAheadOfUtc() {
        assertEquals(6 * 3600, windowsOffsetSeconds(biasMinutes = -360, activeBiasMinutes = 0))
    }

    @Test
    fun daylightBiasShiftsTheOffset() {
        assertEquals(2 * 3600, windowsOffsetSeconds(biasMinutes = -60, activeBiasMinutes = -60))
    }

    @Test
    fun westernZonesAreNegative() {
        assertEquals(-5 * 3600, windowsOffsetSeconds(biasMinutes = 300, activeBiasMinutes = 0))
    }

    @Test
    fun localtimeLinkNamesTheZone() {
        assertEquals("Asia/Bishkek", zoneIdOfLocaltimeLink("/usr/share/zoneinfo/Asia/Bishkek"))
        assertEquals("Europe/Berlin", zoneIdOfLocaltimeLink("/var/db/timezone/zoneinfo/Europe/Berlin"))
        assertEquals("UTC", zoneIdOfLocaltimeLink("../usr/share/zoneinfo/UTC"))
    }

    @Test
    fun localtimeLinkOutsideZoneinfoIsUnknown() {
        assertEquals(null, zoneIdOfLocaltimeLink("/etc/localtime.custom"))
    }
}
