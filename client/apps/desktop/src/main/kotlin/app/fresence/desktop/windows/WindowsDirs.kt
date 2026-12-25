package app.fresence.desktop.windows

import app.fresence.desktop.UserDirs
import app.fresence.desktop.dir
import java.nio.file.Path

internal object WindowsDirs : UserDirs {
    override fun config(env: (String) -> String?, home: String): Path = env.dir("APPDATA") ?: Path.of(home, "AppData", "Roaming")

    override fun cache(env: (String) -> String?, home: String): Path = env.dir("LOCALAPPDATA") ?: Path.of(home, "AppData", "Local")

    override fun state(app: String, env: (String) -> String?, home: String): Path = (env.dir("XDG_STATE_HOME") ?: cache(env, home)).resolve(app)

    override fun runtime(app: String, env: (String) -> String?): Path = Path.of(requireNotNull(env("LOCALAPPDATA")) { "LOCALAPPDATA is not set" }, app)
}
