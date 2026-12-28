package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import java.io.IOException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** What the folder a run may use as its home is called, or starts with. */
internal const val RUN_HOME = "settings"
private const val SIGN_IN = "auth.json"
private const val API_KEY = "CODEX_API_KEY"

internal fun codexSignIn(environment: Map<String, String>, userHome: Path): Path {
    val home = environment["CODEX_HOME"]?.takeIf { it.isNotEmpty() }?.let(Path::of) ?: userHome.resolve(".codex")
    return home.resolve(SIGN_IN).toAbsolutePath()
}

/** A version manager's shim looks for its tools under `HOME`. */
internal fun isShim(program: Path): Boolean = program.parent?.fileName?.toString() == "shims" || program.any { it.toString() == ".volta" }

/** Never a copy of the sign-in: a token refresh writes through the link, and a copy would leave the account with a spent token. */
internal fun codexHome(run: RunPlace, environment: Map<String, String>, userHome: Path): Map<String, String> {
    val signIn = codexSignIn(environment, userHome)
    val linked = signIn.isRegularFile()
    if (!linked && environment[API_KEY].isNullOrBlank()) return accountHome(run.log, "no_sign_in_file")
    try {
        run.settings.createDirectories()
        if (linked) run.settings.resolve(SIGN_IN).createSymbolicLinkPointingTo(signIn)
    } catch (_: IOException) {
        return accountHome(run.log, if (linked) "link_failed" else "home_failed")
    } catch (_: UnsupportedOperationException) {
        return accountHome(run.log, "link_failed")
    }
    val home = run.settings.toString()
    val own = mapOf("CODEX_HOME" to home)
    return if (isShim(run.program)) own else own + ("HOME" to home)
}

private fun accountHome(log: Logger, reason: String): Map<String, String> {
    log.warn("codex_home_not_made", "reason" to reason)
    return emptyMap()
}

/** A plain sign-in in a home of a run was written by Codex in place of the link and may be the only one that still works: that home stays. */
@OptIn(ExperimentalPathApi::class)
internal fun deleteUnlessSignIn(path: Path, log: Logger): Boolean {
    if (path.name.startsWith(RUN_HOME) && path.resolve(SIGN_IN).isRegularFile(NOFOLLOW_LINKS)) {
        log.warn("codex_home_kept")
        return false
    }
    path.deleteRecursively()
    return true
}

internal fun deleteRunFolder(folder: Path, log: Logger) {
    if (!folder.isDirectory(NOFOLLOW_LINKS)) {
        folder.deleteIfExists()
        return
    }
    val kept = folder.listDirectoryEntries().count { !deleteUnlessSignIn(it, log) }
    if (kept == 0) folder.deleteIfExists()
}
