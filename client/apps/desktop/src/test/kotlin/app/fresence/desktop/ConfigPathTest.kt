package app.fresence.desktop

import app.fresence.desktop.linux.XdgDirs
import app.fresence.desktop.windows.WindowsDirs
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfigPathTest {
    @Test
    fun windowsConfigLivesInRoamingAppData() {
        val roaming = """C:\Users\Анна\AppData\Roaming"""
        val env = mapOf("APPDATA" to roaming, "XDG_CONFIG_HOME" to "/ignored")
        assertEquals(Path.of(roaming, "fresence", "config.json"), configPath(dirs = WindowsDirs, env = env::get, home = """C:\Users\Анна"""))
    }

    @Test
    fun linuxConfigFollowsXdgThenHome() {
        val xdg = mapOf("XDG_CONFIG_HOME" to "/x")
        assertEquals(Path.of("/x/fresence/config.json"), configPath(dirs = XdgDirs, env = xdg::get, home = "/home/a"))
        assertEquals(Path.of("/home/a/.config/fresence/config.json"), configPath(dirs = XdgDirs, env = { null }, home = "/home/a"))
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun stateFollowsXdgStateThenTheGoAgentDefaults() {
        val xdg = mapOf("XDG_STATE_HOME" to "/s", "LOCALAPPDATA" to "/l")
        assertEquals(Path.of("/s/fresence-core"), stateDir("fresence-core", dirs = WindowsDirs, env = xdg::get, home = "/home/a"))
        assertEquals(Path.of("/home/a/.local/state/fresence-core"), stateDir("fresence-core", dirs = XdgDirs, env = { null }, home = "/home/a"))
        val local = mapOf("LOCALAPPDATA" to """C:\Users\a\AppData\Local""")
        assertEquals(
            Path.of(local.getValue("LOCALAPPDATA"), "fresence-core"),
            stateDir("fresence-core", dirs = WindowsDirs, env = local::get, home = """C:\Users\a"""),
        )
    }

    @Test
    fun testsNeverTouchTheUsersOwnFiles() {
        val home = System.getProperty("user.home")
        val own = listOf(".config", ".cache", ".local").map { Path.of(home, it) }
        val used = listOf(userConfigDir(), userCacheDir(), stateDir("fresence"), applicationsDir(System::getenv, home))
        for (dir in used) assertTrue(own.none(dir::startsWith), "$dir is in the user's home")
    }
}
