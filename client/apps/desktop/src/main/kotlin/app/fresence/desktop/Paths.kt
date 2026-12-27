package app.fresence.desktop

import app.fresence.desktop.os.osCapabilities
import java.nio.file.Path

internal interface UserDirs {
    fun config(env: (String) -> String?, home: String): Path

    fun cache(env: (String) -> String?, home: String): Path

    fun state(app: String, env: (String) -> String?, home: String): Path

    fun runtime(app: String, env: (String) -> String?): Path

    fun launchSocket(app: String, env: (String) -> String?): Path = runtime(app, env).resolve("desktop.sock")
}

// Agents up to v0.11 kept config.json in Go's os.UserConfigDir(), the same file.
internal fun configPath(dirs: UserDirs = osCapabilities.dirs, env: (String) -> String? = System::getenv, home: String = System.getProperty("user.home")): Path =
    userConfigDir(dirs, env, home).resolve(APP_DIR).resolve(CONFIG_FILE)

internal fun userConfigDir(
    dirs: UserDirs = osCapabilities.dirs,
    env: (String) -> String? = System::getenv,
    home: String = System.getProperty("user.home"),
): Path = dirs.config(env, home)

internal fun userCacheDir(
    dirs: UserDirs = osCapabilities.dirs,
    env: (String) -> String? = System::getenv,
    home: String = System.getProperty("user.home"),
): Path = dirs.cache(env, home)

// Where agents up to v0.11 keep their state file.
internal fun stateDir(
    app: String,
    dirs: UserDirs = osCapabilities.dirs,
    env: (String) -> String? = System::getenv,
    home: String = System.getProperty("user.home"),
): Path = dirs.state(app, env, home)

internal fun runtimeDir(app: String): Path = osCapabilities.dirs.runtime(app, System::getenv)

internal fun ((String) -> String?).dir(name: String): Path? = this(name)?.takeIf { it.isNotEmpty() }?.let { Path.of(it) }
