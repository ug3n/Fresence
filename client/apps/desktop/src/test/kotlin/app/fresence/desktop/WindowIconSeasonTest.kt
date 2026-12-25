package app.fresence.desktop

import app.fresence.ui.platform.AppIcon
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowIconSeasonTest {
    @Test
    fun theWindowShowsTheWreathInTheSeasonWithHolidayLookOn() = assertEquals(AppIcon.WREATH, iconOn("2026-12-15", seasonOff = false))

    @Test
    fun theWindowKeepsTheRingsInTheSeasonWithHolidayLookOff() = assertEquals(AppIcon.RINGS, iconOn("2026-12-15", seasonOff = true))

    @Test
    fun theWindowKeepsTheRingsOutOfSeason() = assertEquals(AppIcon.RINGS, iconOn("2026-06-15", seasonOff = false))

    private fun iconOn(date: String, seasonOff: Boolean): AppIcon {
        val property = "fresence.season-date"
        System.setProperty(property, date)
        try {
            return runBlocking { DesktopPlatform().appIcon(flowOf(seasonOff)).first() }
        } finally {
            System.clearProperty(property)
        }
    }
}
