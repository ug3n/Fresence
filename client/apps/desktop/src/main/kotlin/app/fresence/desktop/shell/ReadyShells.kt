package app.fresence.desktop.shell

import app.fresence.model.shell.DesktopShell
import app.fresence.model.shell.ShellPlace
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.relativeTo

private const val READY = "ready"
private const val DESCRIPTION = "shell.json"
private const val PLACES = "places.json"
private const val FILES = "files"
private const val MODULE = "shell"
private val format = Json { ignoreUnknownKeys = true }

/** Where the widgets are found once connected. `text` is by language, `picture` a file beside the description. */
@Serializable
internal class FindStep(val text: Map<String, String>, val picture: String? = null)

/** `shell.json` of a shell with ready files. `open` is the command that opens its widget list, one word per entry. */
@Serializable
internal class ShellDescription(
    val name: String,
    val config: String,
    val has: List<String>,
    val fullName: String? = null,
    val author: String? = null,
    val open: List<String> = emptyList(),
    val find: List<FindStep> = emptyList(),
)

internal class ReadyShell(val directory: Path, val description: ShellDescription) {
    val shown: DesktopShell = DesktopShell(
        name = description.fullName ?: description.name,
        author = description.author,
        find = description.find.map { step -> ShellPlace(step.text, step.picture?.let { directory.resolve(it).toString() }) },
    )

    /** Files that are in the shell's folder once the ready files are copied. */
    fun files(): List<String> {
        val files = directory.resolve(FILES)
        if (!files.isDirectory()) return emptyList()
        return Files.walk(files).use { found -> found.filter { it.isRegularFile() }.map { it.relativeTo(files).toString() }.toList() }
    }
}

/** `folder` is the real one, whatever links lead to it. */
internal class FoundShell(val ready: ReadyShell?, val folder: Path?)

/** Finds the desktop shell of this computer by its files and starts nothing. */
internal class ShellSearch(private val module: Path, private val configHome: Path, private val onUnreadable: (Path, Exception) -> Unit) {
    fun find(): FoundShell {
        for (ready in readyShells()) {
            val folder = folderAt(ready.description.config) ?: continue
            if (ready.description.has.isNotEmpty() && ready.description.has.all { folder.resolve(it).exists() }) return FoundShell(ready, folder)
        }
        return FoundShell(ready = null, folder = places().mapNotNull(::folderAt).distinct().singleOrNull())
    }

    private fun readyShells(): List<ReadyShell> {
        val ready = module.resolve(READY)
        if (!ready.isDirectory()) return emptyList()
        return ready.listDirectoryEntries().sorted().mapNotNull { directory ->
            read<ShellDescription>(directory.resolve(DESCRIPTION))?.let { ReadyShell(directory, it) }
        }
    }

    private fun places(): List<String> = read<List<String>>(module.resolve(PLACES)).orEmpty()

    /** A folder that holds the whole configuration of the user is not the folder of a shell. */
    private fun folderAt(path: String): Path? = try {
        configHome.resolve(path).takeIf { it.isDirectory() }?.toRealPath()?.takeUnless { configHome.toRealPath().startsWith(it) }
    } catch (e: IOException) {
        onUnreadable(configHome.resolve(path), e)
        null
    }

    private inline fun <reified T> read(file: Path): T? = try {
        if (file.isRegularFile()) format.decodeFromString<T>(file.readText()) else null
    } catch (e: IOException) {
        onUnreadable(file, e)
        null
    } catch (e: SerializationException) {
        onUnreadable(file, e)
        null
    }
}

/** Null in a build without packaged resources. */
internal fun shellModuleDir(): Path? = System.getProperty("compose.application.resources.dir")?.let { Path.of(it, MODULE) }?.takeIf { it.isDirectory() }
