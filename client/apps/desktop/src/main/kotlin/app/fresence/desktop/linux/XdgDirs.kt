package app.fresence.desktop.linux

import app.fresence.desktop.UserDirs
import app.fresence.desktop.dir
import java.nio.file.Path

internal object XdgDirs : UserDirs {
    override fun config(env: (String) -> String?, home: String): Path = env.dir("XDG_CONFIG_HOME") ?: Path.of(home, ".config")

    override fun cache(env: (String) -> String?, home: String): Path = env.dir("XDG_CACHE_HOME") ?: Path.of(home, ".cache")

    override fun state(app: String, env: (String) -> String?, home: String): Path =
        env.dir("XDG_STATE_HOME")?.resolve(app) ?: Path.of(home, ".local", "state", app)

    override fun runtime(app: String, env: (String) -> String?): Path =
        Path.of(env("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() } ?: System.getProperty("java.io.tmpdir"), app)
}
