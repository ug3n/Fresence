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

// A style pack brings its fonts in its own folder, so shared code names none of them.
val listPackFonts = tasks.register("listPackFonts") {
    val packs = rootProject.layout.projectDirectory.dir("engine/core/src/main/resources/app/fresence/client/tiles/styles")
    val out = layout.buildDirectory.dir("generated/packFonts")
    inputs.files(fileTree(packs) { include("*/fonts/*.ttf") }).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(out)
    doLast {
        val names = packs.asFile.listFiles().orEmpty().flatMap { pack ->
            pack.resolve("fonts").listFiles().orEmpty().filter { it.extension == "ttf" }.map { "${pack.name}/${it.nameWithoutExtension}" }
        }.sorted()
        // The card takes no other name for a font of a pack: CanvasDrawing.kt, PackFont.
        val refused = names.filterNot { it.matches(Regex("[a-z0-9_-]+@[0-9]+/[A-Za-z0-9_-]+")) }
        check(refused.isEmpty()) { "a canvas cannot name these pack fonts: $refused" }
        val list = out.get().file("app/fresence/model/canvas/PackFonts.kt").asFile
        list.parentFile.mkdirs()
        list.writeText(
            "package app.fresence.model.canvas\n\n" +
                "internal val PACK_FONTS: Set<String> = setOf<String>(${names.joinToString { "\"$it\"" }})\n",
        )
    }
}
kotlin.sourceSets.commonMain { kotlin.srcDir(listPackFonts) }

tasks.named<Test>("jvmTest") {
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/stickers")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/account")).withPathSensitivity(PathSensitivity.RELATIVE)
    listOf("tile-drawings", "tile-inputs", "tile-records", "tile-bounds", "tile-snapshots", "tile-facts", "tile-sharing", "tile-canvas").forEach {
        inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases/$it")).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/testdata/golden/content")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/json/examples/local_api")).withPathSensitivity(PathSensitivity.RELATIVE)
}
