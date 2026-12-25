import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

class KmpLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply(BasePlugin::class.java)

        extensions.configure<KotlinMultiplatformExtension> {
            jvm()
            @OptIn(ExperimentalWasmDsl::class)
            wasmJs { browser() }
        }
    }
}
