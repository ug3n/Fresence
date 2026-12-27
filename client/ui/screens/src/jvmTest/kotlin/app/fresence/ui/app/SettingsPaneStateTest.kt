package app.fresence.ui.app

import androidx.navigation3.runtime.NavBackStack
import app.fresence.ui.settings.SettingsSection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsPaneStateTest {
    private val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
    private val pane = SettingsPaneState(pages)

    @Test
    fun theProfileIsShownWithoutBeingPushedUntilTheUserWorksInIt() {
        assertEquals(HomeRoute.Profile, pane.shown)
        assertEquals(SettingsSection.Profile, pane.section)
        assertEquals(SettingsPath, pages.entries)

        pane.keep()

        assertEquals(SettingsPath + HomeRoute.Profile, pages.entries)
    }

    @Test
    fun selectingASectionReplacesTheOneBeforeAndItsNestedPages() {
        pane.select(SettingsSection.Advanced)
        pages.open(HomeRoute.View)

        pane.select(SettingsSection.About)

        assertEquals(SettingsPath + HomeRoute.About, pages.entries)
        assertEquals(SettingsSection.About, pane.section)
        assertFalse(pane.nested)
    }

    @Test
    fun backFromANestedPageReturnsToItsSection() {
        pane.select(SettingsSection.Advanced)
        pages.open(HomeRoute.Integrations)
        assertTrue(pane.nested)
        assertEquals(HomeRoute.Integrations, pane.shown)
        assertEquals(SettingsSection.Advanced, pane.section)

        pages.pop()

        assertEquals(HomeRoute.Advanced, pane.shown)
        assertFalse(pane.nested)
    }

    @Test
    fun closingLeavesSettingsAndThePaneKeepsItsPageWhileItLeaves() {
        pages.layOut(ListDetailPages)
        pane.select(SettingsSection.Rooms)
        assertEquals(HomeRoute.Rooms, pane.shown)

        pane.close()

        assertEquals(HomePath, pages.entries)
        assertEquals(HomeRoute.Rooms, pane.shown)
    }

    @Test
    fun aChangeOfWidthDoesNotChangeWhatThePaneShows() {
        pages.layOut(ListDetailPages)
        pane.select(SettingsSection.Advanced)
        pages.open(HomeRoute.View)

        pages.layOut(pages.asPushed)
        assertEquals(HomeRoute.View, pages.top)
        pages.layOut(ListDetailPages)

        assertEquals(HomeRoute.View, pane.shown)
        assertEquals(SettingsSection.Advanced, pane.section)
    }
}
