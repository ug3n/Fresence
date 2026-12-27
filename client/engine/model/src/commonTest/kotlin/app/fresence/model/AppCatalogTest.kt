package app.fresence.model

import app.fresence.protocol.APP_CATALOG
import app.fresence.protocol.AppTile
import app.fresence.protocol.KnownApp
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun read(local: String) = AppCatalog(overlaidApps(APP_CATALOG, local))

class AppCatalogTest {
    @Test
    fun aLocalEntryAddsAPlayerATileAndAWindowClass() {
        val apps = read(
            """[{"id": "tunes", "name": "My Tunes", "player": "music", "tile": "music", "desktop": ["tunes"],
                 "smtc": ["vendor.tunes"], "window_classes": ["Tunes"]}]""",
        )

        assertTrue(apps.isKnownPlayer("Tunes"))
        assertEquals("My Tunes", apps.smtcName("Vendor.Tunes"))
        assertEquals("My Tunes", apps.windowName("Tunes"))
        assertEquals(AppTile.MUSIC, apps.tileOf("My Tunes"))
    }

    @Test
    fun aRenamedAppKeepsWhatTheEntryDoesNotWrite() {
        val apps = read("""[{"id": "spotify", "name": "Spot"}]""")

        assertEquals("Spot", apps.windowName("spotify"))
        assertTrue(apps.isKnownPlayer("spotify"))
        assertEquals(AppTile.MUSIC, apps.tileOf("Spot"))
        assertEquals(AppTile.MUSIC, apps.tileOf("Spotify"))
    }

    @Test
    fun aWindowClassALocalEntryClaimsIsItsOwn() {
        val apps = read("""[{"id": "my-browser", "name": "Work", "window_classes": ["firefox"]}]""")

        assertEquals("Work", apps.windowName("firefox"))
        assertEquals("Firefox", apps.windowName("org.mozilla.firefox"))
    }

    @Test
    fun aNullFieldSwitchesABuiltInOneOff() {
        val apps = read("""[{"id": "spotify", "player": null}]""")

        assertFalse(apps.isKnownPlayer("spotify"))
        assertNull(apps.smtcName("unknown"))
    }

    @Test
    fun theBuiltInCatalogPassesTheRulesOfALocalFile() {
        val builtIn = Json.encodeToString(ListSerializer(KnownApp.serializer()), APP_CATALOG)

        overlaidApps(emptyList(), builtIn)
    }

    @Test
    fun aFileWithAnyBadEntryIsRefused() {
        val good = """{"id": "good", "name": "Good", "window_classes": ["good"]}"""
        val bad = listOf(
            """{"name": "No id"}""",
            """{"id": "", "name": "Empty"}""",
            """{"id": "Upper", "name": "Upper"}""",
            """{"id": "good", "name": "Twice"}""",
            """{"id": "nameless"}""",
            """{"id": "other", "name": "Other", "window_classes": ["good"]}""",
            """{"id": "other", "name": "Other", "desktop": ["Upper"]}""",
            """{"id": "other", "name": "Other", "tile": "spreadsheet"}""",
            """{"id": "other", "name": "Other", "colour": "red"}""",
        )

        for (entry in bad) assertFailsWith<IllegalArgumentException>(entry) { overlaidApps(APP_CATALOG, "[$good, $entry]") }
        for (file in listOf("", "{}", "[", "[1]")) assertFailsWith<IllegalArgumentException>(file) { overlaidApps(APP_CATALOG, file) }
    }
}
