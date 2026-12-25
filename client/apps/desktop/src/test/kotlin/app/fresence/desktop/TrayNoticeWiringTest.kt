package app.fresence.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class TrayNoticeWiringTest {
    private val trays = listOf("linux/LinuxTray.kt", "windows/WindowsTray.kt")

    @Test
    fun aNewPostOnWindowsShowsNoNoticeWithoutTheTrayIconWiring() {
        trays.forEach { tray ->
            val source = File("src/main/kotlin/app/fresence/desktop/$tray").readText()
            val sinks = Regex("""\bnotifier\.showThrough\b(?!\(null\))""").findAll(source).count()
            assertEquals(1, sinks, "$tray must give the notifier a sink")
        }
    }
}
