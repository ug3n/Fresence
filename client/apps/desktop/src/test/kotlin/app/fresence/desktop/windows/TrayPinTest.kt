package app.fresence.desktop.windows

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val WINDOW = "Fresence.exe"
private const val TRAY = "FresenceTray.exe"

private class FakeTrayIcons(vararg entries: Pair<String, Boolean?>) : TrayIconSettings {
    val entries = mutableMapOf(*entries)

    override fun known(exe: String) = exe in entries

    override fun shown(exe: String) = entries[exe]

    override fun show(exe: String, shown: Boolean) {
        if (exe in entries) entries[exe] = shown
    }
}

class TrayPinTest {
    @Test
    fun aPinnedIconStaysOnTheTaskbarWhenTheTrayLauncherShowsItFirst() = runTest {
        val icons = FakeTrayIcons(WINDOW to true)
        val taking = launch { TrayPin(TRAY, WINDOW, icons).take() }
        advanceTimeBy(1_000)
        icons.entries[TRAY] = null
        taking.join()
        assertEquals(true, icons.entries[TRAY])
    }

    @Test
    fun aChoiceMadeForThisLauncherIsNotOverwrittenAtItsStart() = runTest {
        val icons = FakeTrayIcons(WINDOW to true, TRAY to false)
        TrayPin(TRAY, WINDOW, icons).take()
        assertEquals(false, icons.entries[TRAY])
    }

    @Test
    fun anIconHiddenUnderOneLauncherIsHiddenUnderTheOther() {
        val icons = FakeTrayIcons(WINDOW to true, TRAY to false)
        TrayPin(TRAY, WINDOW, icons).give()
        assertEquals(false, icons.entries[WINDOW])
    }

    @Test
    fun aLauncherWithoutAChoiceDoesNotEraseTheOther() {
        val icons = FakeTrayIcons(WINDOW to true, TRAY to null)
        TrayPin(TRAY, WINDOW, icons).give()
        assertEquals(true, icons.entries[WINDOW])
    }

    @Test
    fun anIconWindowsNeverListsEndsTheWait() = runTest {
        val icons = FakeTrayIcons(WINDOW to true)
        TrayPin(TRAY, WINDOW, icons).take()
        assertNull(icons.entries[TRAY])
    }
}
