package app.fresence.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class SchemeHandlerTest {
    private val legacy = "[Desktop Entry]\nName=Fresence\nExec=/home/a/.local/bin/fresence-desktop\nCategories=Network;\n"

    @Suppress("ktlint:standard:max-line-length")
    private val current = "[Desktop Entry]\nName=Fresence\nExec=/home/a/.local/bin/fresence-desktop %u\nCategories=Network;\nMimeType=x-scheme-handler/fresence;\nStartupWMClass=fresence\n"

    @Test
    fun legacyEntryGetsUrlArgumentMimeTypeAndWmClass() {
        assertEquals(current, upgradeEntry(legacy))
    }

    @Test
    fun currentEntryStaysUntouched() {
        assertEquals(current, upgradeEntry(current))
    }

    @Test
    fun existingMimeTypeLineIsExtended() {
        val entry = "[Desktop Entry]\nExec=f %u\nMimeType=text/plain;\n"
        assertEquals("[Desktop Entry]\nExec=f %u\nMimeType=text/plain;x-scheme-handler/fresence;\nStartupWMClass=fresence\n", upgradeEntry(entry))
    }

    @Test
    fun applicationsDirFollowsXdgThenHome() {
        assertEquals(Path.of("/x/applications"), applicationsDir(mapOf("XDG_DATA_HOME" to "/x")::get, "/home/a"))
        assertEquals(Path.of("/home/a/.local/share/applications"), applicationsDir({ null }, "/home/a"))
    }
}
