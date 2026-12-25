import org.gradle.api.Project
import org.gradle.api.tasks.Internal
import org.gradle.process.CommandLineArgumentProvider
import java.io.File

// The private notes checkout is optional: <main checkout>-notes, absent in a public clone.
fun Project.notesCheckout(): File? {
    if (!rootDir.resolveSibling(".git").exists()) return null
    val common = providers.exec {
        workingDir(rootDir)
        commandLine("git", "rev-parse", "--path-format=absolute", "--git-common-dir")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    if (common.isEmpty()) return null
    val main = File(common).parentFile
    return main.resolveSibling("${main.name}-notes").takeIf { it.isDirectory }
}

class NotesArgument(@get:Internal val notes: File) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Dfresence.notes=${notes.absolutePath}")
}
