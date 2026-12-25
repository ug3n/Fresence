import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register

val BUILD_VALUE_NAMES = listOf(
    "FRESENCE_FIREBASE_APP_ID",
    "FRESENCE_FIREBASE_PROJECT_ID",
    "FRESENCE_FIREBASE_API_KEY",
    "FRESENCE_FIREBASE_SENDER_ID",
    "FRESENCE_SENTRY_DSN",
)

abstract class GenerateBuildValues : DefaultTask() {
    @get:Input
    abstract val values: MapProperty<String, String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val file = output.get().asFile.resolve("fresence-build.properties")
        file.parentFile.mkdirs()
        file.writeText(BUILD_VALUE_NAMES.joinToString("") { "$it=${values.get()[it].orEmpty().replace("\\", "\\\\")}\n" })
    }
}

fun Project.registerBuildValues(): TaskProvider<GenerateBuildValues> = tasks.register<GenerateBuildValues>("generateBuildValues") {
    BUILD_VALUE_NAMES.forEach { name -> values.put(name, providers.environmentVariable(name).orElse("")) }
    output.set(layout.buildDirectory.dir("generated/buildValues"))
}
