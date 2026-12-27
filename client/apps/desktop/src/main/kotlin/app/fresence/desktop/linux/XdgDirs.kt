package app.fresence.desktop.linux

import app.fresence.desktop.UserDirs
import app.fresence.desktop.api.claimPrivateDir
import app.fresence.desktop.api.processUid
import app.fresence.desktop.dir
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.nio.file.Path

private const val MAX_SOCKET_PATH_BYTES = 100

// cli/fresence/socket.go picks the same path; the two change together.
internal fun reachableSocketPath(app: String, path: Path, shared: Path = Path.of("/tmp"), uid: () -> Any = ::processUid): Path {
    if (path.toString().toByteArray().size <= MAX_SOCKET_PATH_BYTES) return path
    return try {
        val owner = uid()
        val dir = shared.resolve("$app-$owner")
        val name = path.parent.toString().encodeUtf8().sha256().hex().take(16)
        if (claimPrivateDir(dir, owner)) dir.resolve("$name.sock") else path
    } catch (_: IOException) {
        path
    }
}

internal object XdgDirs : UserDirs {
    override fun launchSocket(app: String, env: (String) -> String?): Path = reachableSocketPath(app, super.launchSocket(app, env))

    override fun config(env: (String) -> String?, home: String): Path = env.dir("XDG_CONFIG_HOME") ?: Path.of(home, ".config")

    override fun cache(env: (String) -> String?, home: String): Path = env.dir("XDG_CACHE_HOME") ?: Path.of(home, ".cache")

    override fun state(app: String, env: (String) -> String?, home: String): Path =
        env.dir("XDG_STATE_HOME")?.resolve(app) ?: Path.of(home, ".local", "state", app)

    override fun runtime(app: String, env: (String) -> String?): Path =
        Path.of(env("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() } ?: System.getProperty("java.io.tmpdir"), app)
}
