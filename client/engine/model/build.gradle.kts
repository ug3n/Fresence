plugins {
    id("fresence.kmp-library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.wire)
}

wire {
    sourcePath { srcDir(rootProject.layout.projectDirectory.dir("../protocol/protobuf/proto")) }
    kotlin { rpcRole = "none" }
}

kotlin {
    jvmToolchain(17)
    compilerOptions.freeCompilerArgs.add("-Xwarning-level=UNNECESSARY_NOT_NULL_ASSERTION:disabled")

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

tasks.named<Test>("jvmTest") {
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/stickers")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/account")).withPathSensitivity(PathSensitivity.RELATIVE)
    listOf("tile-drawings", "tile-inputs", "tile-records", "tile-bounds", "tile-snapshots", "tile-facts", "tile-sharing", "tile-canvas").forEach {
        inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/$it")).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/testdata/golden/content")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/json/examples/local_api")).withPathSensitivity(PathSensitivity.RELATIVE)
}
