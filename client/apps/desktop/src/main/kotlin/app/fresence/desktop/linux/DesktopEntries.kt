package app.fresence.desktop.linux

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val ENTRY_SUFFIX = ".desktop"
private const val ENTRY_GROUP = "[Desktop Entry]"
private const val MAX_DIRECTORY_DEPTH = 4
private const val DEFAULT_DATA_DIRS = "/usr/local/share:/usr/share"

private class DesktopEntry(val id: String, val name: String, val wmClass: String?, val noDisplay: Boolean)

internal class DesktopEntries(private val directories: List<File>) {
    private val names = ConcurrentHashMap<String, String>()

    fun name(windowClass: String): String? = names.getOrPut(windowClass) { find(windowClass)?.name.orEmpty() }.ifEmpty { null }

    private fun find(windowClass: String): DesktopEntry? {
        val entries = read()
        return entries.filter { it.wmClass == windowClass }.minWithOrNull(compareBy({ it.noDisplay }, { it.id != windowClass }))
            ?: entries.firstOrNull { it.id == windowClass }
            ?: entries.firstOrNull { it.id.equals(windowClass, ignoreCase = true) }
    }

    // The first directory that has a file id wins, also when that file hides the entry.
    private fun read(): List<DesktopEntry> {
        val files = LinkedHashMap<String, File>()
        for (directory in directories) {
            val found = directory.walkTopDown().maxDepth(MAX_DIRECTORY_DEPTH).filter { it.name.endsWith(ENTRY_SUFFIX) && it.isFile }
            for (file in found.sortedBy { it.path }) {
                files.putIfAbsent(file.relativeTo(directory).invariantSeparatorsPath.removeSuffix(ENTRY_SUFFIX).replace('/', '-'), file)
            }
        }
        return files.mapNotNull { (id, file) -> entry(id, file) }
    }

    private fun entry(id: String, file: File): DesktopEntry? {
        val keys = entryKeys(file)
        if (keys["Type"] != "Application" || keys["Hidden"] == "true") return null
        val name = keys["Name"]?.takeIf { it.isNotBlank() } ?: return null
        return DesktopEntry(id, name, keys["StartupWMClass"], keys["NoDisplay"] == "true")
    }

    private fun entryKeys(file: File): Map<String, String> = try {
        file.readLines()
            .dropWhile { it.trim() != ENTRY_GROUP }
            .drop(1)
            .takeWhile { !it.startsWith('[') }
            .filter { !it.startsWith('#') && '=' in it }
            .associate { it.substringBefore('=').trim() to unescaped(it.substringAfter('=').trim()) }
    } catch (_: IOException) {
        emptyMap()
    }

    private fun unescaped(value: String): String =
        value.replace(Regex("""\\(.)""")) { escape -> mapOf("s" to " ", "n" to " ", "t" to " ", "r" to " ")[escape.groupValues[1]] ?: escape.groupValues[1] }

    companion object {
        fun installed(env: (String) -> String? = System::getenv, home: String = System.getProperty("user.home")): DesktopEntries {
            val own = env("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.local/share"
            val shared = env("XDG_DATA_DIRS")?.takeIf { it.isNotEmpty() } ?: DEFAULT_DATA_DIRS
            val directories = (listOf(own) + shared.split(':')).map(::File).filter { it.isAbsolute }
            return DesktopEntries(directories.map { it.resolve("applications") })
        }
    }
}

internal val installedDesktopEntries: DesktopEntries by lazy { DesktopEntries.installed() }
