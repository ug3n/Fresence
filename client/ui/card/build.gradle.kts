plugins {
    id("fresence.android-library")
    id("fresence.compose")
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(25)

    android {
        namespace = "app.fresence.card"
        androidResources.enable = true
    }

    sourceSets {
        all { languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi") }
        commonMain.dependencies {
            api(project(":model"))
            api(project(":design"))
            api(project(":media"))
            api(libs.kotlinx.serialization.json)
            implementation(libs.compose.mp.resources)
            implementation(libs.coil.compose)
            implementation(libs.material.kolor.material3)
            implementation(libs.material.kolor.utilities)
        }
        androidMain.dependencies {
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.ui.compose)
            implementation(libs.coil.network.okhttp)
        }
        wasmJsMain.dependencies {
            implementation(libs.coil.network.ktor3)
        }
        jvmMain.dependencies {
            implementation(libs.coil.network.okhttp)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest {
            kotlin.srcDir("../../ui/design/src/frameProbe/kotlin")
            kotlin.srcDir("../../ui/design/src/twitchy/kotlin")
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.mp.ui.test)
        }
    }
}

lint {
    baseline = file("lint-baseline.xml")
}

tasks.named<Test>("jvmTest") {
    maxParallelForks = providers.gradleProperty("testForks").get().toInt()
    maxHeapSize = "1536m"
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/scene")).withPathSensitivity(PathSensitivity.RELATIVE)
}

compose.resources {
    packageOfResClass = "app.fresence.card.resources"
    publicResClass = true
}

composeCompiler {
    if (providers.gradleProperty("composeReports").orNull?.toBoolean() == true) {
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}
