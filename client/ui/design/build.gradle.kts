plugins {
    id("fresence.android-library")
    id("fresence.compose")
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(25)

    android {
        namespace = "app.fresence.uikit"
        androidResources.enable = true
    }

    sourceSets {
        all { languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi") }
        commonMain.dependencies {
            api(project(":model"))
            api(libs.compose.mp.runtime)
            api(libs.compose.mp.foundation)
            api(libs.compose.mp.ui)
            api(libs.compose.mp.material3)
            api(libs.compose.mp.resources)
            api(libs.navigationevent.compose)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.serialization.json)
            implementation(libs.material.kolor.material3)
            implementation(libs.material.kolor.palette)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest {
            kotlin.srcDir("src/frameProbe/kotlin")
        }
        jvmTest.dependencies {
            implementation(libs.coil.compose)
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.mp.ui.test)
        }
    }
}

lint {
    baseline = file("lint-baseline.xml")
}

compose.resources {
    packageOfResClass = "app.fresence.uikit.resources"
    publicResClass = true
}

tasks.named<Test>("jvmTest") {
    maxHeapSize = "1536m"
}
