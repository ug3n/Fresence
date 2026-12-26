plugins {
    id("fresence.android-library")
    id("fresence.compose")
    alias(libs.plugins.android.lint)
}

val forbiddenProjects = setOf(":model", ":core", ":card", ":screens")

configurations.configureEach {
    val configuration = name
    dependencies.withType<ProjectDependency>().configureEach {
        if (path in forbiddenProjects) throw GradleException(":media must not depend on $path (configuration $configuration)")
    }
}

kotlin {
    jvmToolchain(25)

    android {
        namespace = "app.fresence.media"
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.mp.runtime)
            api(libs.compose.mp.foundation)
            api(libs.compose.mp.ui)
            api(libs.compose.mp.material3)
            api(libs.kotlinx.coroutines.core)
            api(project(":design"))
            implementation(libs.androidx.collection)
            implementation(libs.coil.compose)
        }
        androidMain.dependencies {
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.ui.compose)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest {
            kotlin.srcDir("../../ui/design/src/twitchy/kotlin")
            kotlin.srcDir("../../ui/design/src/frameProbe/kotlin")
            kotlin.srcDir("src/fakes/kotlin")
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.mp.ui.test)
        }
    }
}

tasks.named<Test>("jvmTest") {
    maxParallelForks = providers.gradleProperty("testForks").get().toInt()
    maxHeapSize = "1536m"
}
