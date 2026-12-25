plugins {
    id("fresence.android-library")
    id("fresence.compose")
}

kotlin {
    jvmToolchain(25)

    android {
        namespace = "app.fresence.demo"
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(project(":screens"))
            implementation(libs.compose.mp.runtime)
            implementation(libs.compose.mp.resources)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}
