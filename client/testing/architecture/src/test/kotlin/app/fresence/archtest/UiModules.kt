package app.fresence.archtest

import java.io.File

// Tests run in client/testing/architecture.
internal val CLIENT_ROOT = File("../..")
internal val REPO_ROOT = File("../../..")

private val moduleDirs: Map<String, File> =
    checkNotNull(System.getProperty("fresence.modules")) { "fresence.modules is not set, run the tests through Gradle" }
        .split(';')
        .associate { it.substringBefore('=') to File(CLIENT_ROOT, it.substringAfter('=')) }

internal val moduleNames: Set<String> get() = moduleDirs.keys

internal fun moduleDir(name: String): File = checkNotNull(moduleDirs[name]) { "no module $name in ${moduleDirs.keys}" }

internal fun moduleOf(file: File): String {
    val path = file.invariantSeparatorsPath
    val owners = moduleDirs.entries.filter { path.startsWith(it.value.invariantSeparatorsPath + "/") }
    return checkNotNull(owners.maxByOrNull { it.value.path.length }) { "$path is in no module" }.key
}

internal fun sourceSets(module: String): List<File> {
    val sets = File(moduleDir(module), "src").listFiles().orEmpty().filter { it.isDirectory }
    check(sets.isNotEmpty()) { "no source sets in ${moduleDir(module).absolutePath}" }
    return sets
}

internal fun ktFiles(vararg dirs: File): List<File> {
    check(dirs.isNotEmpty()) { "no source directories to walk" }
    return dirs.flatMap { dir ->
        val files = dir.walk().filter { it.isFile && it.extension == "kt" }.toList()
        check(files.isNotEmpty()) { "no Kotlin sources under ${dir.absolutePath}" }
        files
    }
}

private val uiModules = listOf("screens", "design", "card")

internal fun inUiModules(path: String): List<File> {
    val dirs = uiModules.map { File(moduleDir(it), path) }.filter { it.exists() }
    check(dirs.isNotEmpty()) { "no $path in any of $uiModules" }
    return dirs
}
