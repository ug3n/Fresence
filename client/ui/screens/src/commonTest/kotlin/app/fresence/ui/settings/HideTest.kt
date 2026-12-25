package app.fresence.ui.settings

import app.fresence.protocol.HIDE_PACKS
import app.fresence.ui.platform.InstalledApp
import kotlin.test.Test
import kotlin.test.assertEquals

class HideTest {
    @Test
    fun everyPackHasALabel() {
        assertEquals(HIDE_PACKS.keys, HidePackLabels.keys)
    }

    @Test
    fun checkedAppsComeFirstThenTheRestAlphabetically() {
        val apps = listOf("Zoom", "Chrome", "slack", "Firefox", "Arc").map { InstalledApp(it.lowercase(), it, icon = null) }
        assertEquals(
            listOf("Firefox", "slack", "Arc", "Chrome", "Zoom"),
            apps.checkedFirst(setOf("slack", "firefox")).map { it.label },
        )
    }
}
