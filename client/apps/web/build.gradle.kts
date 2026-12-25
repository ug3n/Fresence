plugins {
    alias(libs.plugins.kotlin.multiplatform)
    id("fresence.base")
    id("fresence.compose")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
}

val demoVersion = if (rootDir.parentFile.resolve(".git").exists()) {
    providers.exec { commandLine("git", "describe", "--tags", "--match", "v[0-9]*", "--dirty", "--always") }
        .standardOutput.asText.map { it.trim().removePrefix("v") }
} else {
    providers.provider { "dev" }
}

val generateDemoVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    val version = demoVersion
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        out.get().file("app/fresence/web/DemoVersion.kt").asFile.apply {
            parentFile.mkdirs()
            writeText("package app.fresence.web\n\nconst val DEMO_VERSION = \"${version.get()}\"\n")
        }
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "demo"
        browser { commonWebpackConfig { outputFileName = "demo.js" } }
        binaries.executable()
    }
    sourceSets {
        wasmJsMain { kotlin.srcDir(generateDemoVersion) }
        wasmJsMain.dependencies {
            implementation(project(":screens"))
            implementation(project(":demo"))
            implementation(libs.coil.compose)
            implementation(libs.compose.mp.resources)
            implementation(libs.material.kolor.material3)
            implementation(libs.navigationevent.compose)
        }
    }
}

// skiko.mjs puts a JS function between the app and every Skia export: it allocates an array per call, and Safari 27.2 turns
// its float arguments into NaN (https://bugs.webkit.org/show_bug.cgi?id=329421). The app gets the exports themselves instead.
tasks.named("wasmJsProductionExecutableCompileSync") {
    doLast {
        val module = outputs.files.asFileTree.single { it.name == "demo.mjs" }
        val streamed = Regex("""\(await WebAssembly\.instantiateStreaming\((fetch\(.+\)), importObject, wasmOptions\)\)\.instance""")
        // The sync copies a file only when it changed, so the module of a second build is the one written here.
        val source = inputs.files.asFileTree.single { it.name == "demo.mjs" }.readText()
        val start = checkNotNull(streamed.find(source)) { "demo.mjs starts the wasm in another way, the direct Skia imports are not applied" }
        module.writeText(
            "import * as skiko from './skiko.mjs'\n" + source.replaceRange(
                start.range,
                """await (async () => {
      const app = WebAssembly.compileStreaming(${start.groupValues[1]}, wasmOptions);
      await skiko.awaitSkiko;
      return WebAssembly.instantiate(await app, { ...importObject, './skiko.mjs': { ...skiko, ...skiko.loadedWasm._ } });
    })()""",
            ),
        )
    }
}

val licenseConfig by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory.dir("release/licenses")) {
        exclude("libraries/rust_*", "libraries/androidx_*", "libraries/jna.json")
    }
    into(layout.buildDirectory.dir("licenses"))
}

apply(from = rootProject.layout.projectDirectory.file("gradle/licences.gradle.kts"))

@Suppress("UNCHECKED_CAST")
val licenceExclusions = extra["licenceExclusions"] as List<String>

aboutLibraries {
    collect {
        configPath = layout.dir(licenseConfig.map { it.destinationDir })
        includePlatform = false
        filterVariants.add("wasmJs")
    }
    library {
        mergePlatformArtifacts = true
        licenceExclusions.forEach { exclusionPatterns.add(it.toPattern()) }
    }
}

tasks.named<ProcessResources>("wasmJsProcessResources") { from(tasks.named("exportLibraryDefinitions")) }

plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin> {
    the<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec>().downloadBaseUrl = null
}
