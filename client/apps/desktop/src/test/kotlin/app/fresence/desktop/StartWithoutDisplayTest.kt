package app.fresence.desktop

import app.fresence.desktop.os.HostOs
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.Path
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StartWithoutDisplayTest {
    private val home: Path = Files.createTempDirectory("fresence-nodisplay")

    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() {
        home.deleteRecursively()
    }

    @Test
    fun anAppWithoutADisplaySaysSoAndExits() = startsAndRefuses(display = null)

    @Test
    fun anAppWhoseDisplayRefusesItSaysSoAndExits() = startsAndRefuses(display = ":4242")

    @OptIn(ExperimentalPathApi::class)
    private fun startsAndRefuses(display: String?) {
        if (HostOs.current != HostOs.LINUX) return
        val output = home.resolve("output")
        val process = ProcessBuilder(
            Path(System.getProperty("java.home"), "bin", "java").toString(),
            "--enable-native-access=ALL-UNNAMED",
            "-Duser.home=$home",
            "-cp",
            System.getProperty("java.class.path"),
            "app.fresence.desktop.MainKt",
        ).redirectErrorStream(true).redirectOutput(output.toFile())
        process.environment().apply {
            clear()
            listOf("XDG_CONFIG_HOME", "XDG_CACHE_HOME", "XDG_STATE_HOME", "XDG_RUNTIME_DIR", "XDG_DATA_HOME").forEach {
                put(it, home.resolve(it).toString())
            }
            put("DBUS_SESSION_BUS_ADDRESS", "tcp:host=127.0.0.1,port=1")
            display?.let { put("DISPLAY", it) }
        }
        val app = process.start()
        val exited = app.waitFor(60, TimeUnit.SECONDS)
        if (!exited) app.destroyForcibly().waitFor()
        val printed = output.readText()
        assertTrue(exited, "the app hung:\n$printed")
        assertEquals(1, app.exitValue(), printed)
        assertContains(printed, "Fresence cannot start. ")
        val log = home.resolve("XDG_STATE_HOME").walk().single { it.fileName.toString() == "fresence.log" }
        assertContains(log.readText(), "desktop_display_unavailable")
    }
}
