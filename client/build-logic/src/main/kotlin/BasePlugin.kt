import dev.detekt.gradle.extensions.DetektExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.FileTreeElement
import org.gradle.api.specs.Spec
import org.gradle.kotlin.dsl.add
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask
import org.jlleitschuh.gradle.ktlint.tasks.GenerateReportsTask

private val mainSourceSets = listOf("main", "commonMain", "jvmMain", "androidMain", "jvmAndAndroidMain", "wasmJsMain")

class BasePlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("../unsynced/app/build/$name"))

        val libs = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

        if (name != "baselineprofile") {
            pluginManager.apply("org.jlleitschuh.gradle.ktlint")
            extensions.configure<KtlintExtension> {
                version.set(libs.findVersion("ktlint-engine").get().requiredVersion)
                filter {
                    exclude("**/protocol/Types.kt", "**/protocol/TileRules.kt")
                }
            }
            tasks.withType<BaseKtLintCheckTask>().configureEach {
                exclude(Spec<FileTreeElement> { it.file.path.contains("/generated/") })
                outputs.doNotCacheIf("ktlint results hold absolute paths of the tree that produced them", Spec<Task> { true })
            }
            tasks.withType<GenerateReportsTask>().configureEach {
                outputs.doNotCacheIf("ktlint reports hold absolute paths of the tree that produced them", Spec<Task> { true })
            }
            dependencies.add("ktlintRuleset", libs.findLibrary("ktlint-compose-rules").get())
        }

        if (name != "baselineprofile" && name != "watchdog") {
            pluginManager.apply("dev.detekt")
            extensions.configure<DetektExtension> {
                buildUponDefaultConfig.set(false)
                config.setFrom(listOf(rootProject.file("detekt.yml"), file("detekt.yml")).filter { it.exists() })
                baseline.set(file("detekt-baseline.xml"))
                basePath.set(rootProject.layout.projectDirectory)
                source.setFrom(mainSourceSets.map { file("src/$it") })
            }
            dependencies.add("detektPlugins", libs.findLibrary("detekt-compose-rules").get())
        }

        tasks.withType<KotlinCompilationTask<*>>().configureEach {
            compilerOptions.allWarningsAsErrors.set(!name.contains("test", ignoreCase = true))
            compilerOptions.optIn.addAll("kotlinx.coroutines.ExperimentalCoroutinesApi", "kotlinx.coroutines.FlowPreview")
            if (name.contains("WasmJs")) compilerOptions.optIn.add("kotlin.js.ExperimentalWasmJsInterop")
        }

        pluginManager.apply(TestPlugin::class.java)
    }
}
