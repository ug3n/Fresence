package app.fresence.desktop.snapshot

import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test

class SnapshotMethod(val owner: Class<*>, val name: String, val spec: String?)

fun snapshotClasses(): List<Class<*>> = System.getProperty("snapshot.classes").split(File.pathSeparator).map(::File).flatMap { dir ->
    dir.walkTopDown().filter { it.extension == "class" }.map { it.relativeTo(dir).path.removeSuffix(".class").replace(File.separatorChar, '.') }
}.map { Class.forName(it) }.filter { !Modifier.isAbstract(it.modifiers) && it.holdsSnapshotRule() }.sortedBy { it.name }

private fun Class<*>.holdsSnapshotRule(): Boolean =
    generateSequence(this) { it.superclass }.any { type -> type.declaredFields.any { it.type == SnapshotRule::class.java && !it.isSynthetic } }

fun snapshotMethods(): List<SnapshotMethod> = snapshotClasses().flatMap { type ->
    type.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.map { SnapshotMethod(type, it.name, it.getAnnotation(Snapshot::class.java)?.spec) }
}

class SpecIndex(openspec: File) {
    private val requirements: Map<String, Set<String>> = buildMap<String, MutableSet<String>> {
        val changes = openspec.resolve("changes").listFiles { it.isDirectory && it.name != "archive" }.orEmpty()
        (listOf(openspec.resolve("specs")) + changes.map { it.resolve("specs") }).filter { it.isDirectory }.forEach { root ->
            root.walkTopDown().filter { it.name == "spec.md" }.forEach { file ->
                val capability = file.parentFile.relativeTo(root).invariantSeparatorsPath
                val links = getOrPut(capability) { mutableSetOf() }
                var requirement = ""
                file.readLines().forEach { line ->
                    when {
                        line.startsWith("### Requirement:") -> requirement = slug(line.substringAfter(':')).also { links += it }
                        line.startsWith("#### Scenario:") -> links += "$requirement/${slug(line.substringAfter(':'))}"
                    }
                }
            }
        }
    }

    fun resolves(spec: String) = requirements[spec.substringBefore('#')]?.contains(spec.substringAfter('#', "")) == true

    private fun slug(title: String) = title.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
}
