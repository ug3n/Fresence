package app.fresence.desktop.linux

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

private fun recorded(name: String): String = File(requireNotNull(object {}.javaClass.getResource("/desktop-entries/$name")).toURI()).path

private val entries = DesktopEntries.installed(
    env = { mapOf("XDG_DATA_HOME" to recorded("user"), "XDG_DATA_DIRS" to recorded("system"))[it] },
)

class DesktopEntriesTest {
    private fun named(windowClass: String) = appName(windowClass, entries::name)

    @Test
    fun `an unknown window class takes the name of its desktop entry`() {
        val names = mapOf(
            "org.kde.dolphin" to "Dolphin",
            "dolphin" to "Dolphin",
            "PrismLauncher" to "Prism Launcher",
            "libreoffice-writer" to "LibreOffice Writer",
        )

        assertEquals(names, names.mapValues { (windowClass, _) -> named(windowClass) })
    }

    @Test
    fun `the catalog goes before a desktop entry and a window class without an entry keeps the old name`() {
        val names = mapOf("firefox" to "Firefox", "libreoffice-calc" to "LibreOffice", "org.example.tool" to "tool")

        assertEquals(names, names.mapValues { (windowClass, _) -> named(windowClass) })
    }

    @Test
    fun `an entry the user hid gives no name`() {
        assertEquals("Zeal", DesktopEntries.installed(env = { if (it == "XDG_DATA_DIRS") recorded("system") else null }, home = "/nowhere").name("Zeal"))
        assertEquals(null, entries.name("Zeal"))
    }
}
