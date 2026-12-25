package app.fresence.desktop.windows

import app.fresence.desktop.linux.appName
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsWindowTest {
    @Test
    fun `description queries try the declared translations first`() {
        assertEquals(
            listOf(
                "\\StringFileInfo\\041904b0\\FileDescription",
                "\\StringFileInfo\\040904b0\\FileDescription",
                "\\StringFileInfo\\040904e4\\FileDescription",
            ),
            descriptionQueries(listOf(LangCodepage(0x0419, 0x04b0))),
        )
    }

    @Test
    fun `the app name is the file description`() {
        assertEquals("Firefox", appName("C:\\Program Files\\Mozilla Firefox\\firefox.exe", " Firefox "))
    }

    @Test
    fun `without a description the app name is the exe base name`() {
        val cases = mapOf(
            "C:\\Windows\\System32\\notepad.exe" to "notepad",
            "C:\\Games\\Hades\\Hades.EXE" to "Hades",
            "D:/tools/.exe" to ".exe",
            "C:\\bin\\tool" to "tool",
        )

        assertEquals(cases, cases.mapValues { (path, _) -> appName(path, "") })
    }

    @Test
    fun `a frame host window takes the first child of another process`() {
        val host = "C:\\Windows\\System32\\ApplicationFrameHost.exe"

        assertEquals(300, appProcessId(100, host, listOf(100, 0, 300, 400)))
        assertEquals(300, appProcessId(100, host.lowercase(), listOf(300)))
    }

    @Test
    fun `a frame host window without foreign children stays on the frame process`() {
        val host = "C:\\Windows\\System32\\ApplicationFrameHost.exe"

        assertEquals(100, appProcessId(100, host, emptyList()))
        assertEquals(100, appProcessId(100, host, listOf(100, 0)))
    }

    @Test
    fun `other windows stay on their own process`() {
        assertEquals(100, appProcessId(100, "C:\\Windows\\notepad.exe", listOf(300)))
        assertEquals(100, appProcessId(100, "", listOf(300)))
    }
}
