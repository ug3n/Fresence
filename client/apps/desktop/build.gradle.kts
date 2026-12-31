import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.Internal
import org.gradle.process.CommandLineArgumentProvider
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.TimeUnit

plugins {
    id("fresence.jvm-library")
    id("fresence.compose")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.aboutlibraries)
    alias(libs.plugins.roborazzi)
}

val desktopJava: JavaLanguageVersion = JavaLanguageVersion.of(25)

kotlin {
    jvmToolchain { languageVersion = desktopJava }
    target.compilations.create("snapshot") {
        associateWith(target.compilations.getByName("main"))
    }
    listOf("snapshot", "test").forEach {
        sourceSets.getByName(it).kotlin.srcDir("src/audit/kotlin")
        sourceSets.getByName(it).kotlin.srcDir("../../ui/screens/src/caseFixtures/kotlin")
        sourceSets.getByName(it).kotlin.srcDir("../../ui/design/src/frameProbe/kotlin")
    }
}

val javacppNatives by configurations.creating { isTransitive = false }

dependencies {
    javacppNatives("${libs.javacpp.get()}:$javacppPlatform")
}

// JavaCPP preloads its bundled MSVC runtime and UCRT beside the copies the JVM and Skia already loaded;
// without these files in the jar it falls back to the loaded ones.
val javacppWithoutCrt by tasks.registering(Jar::class) {
    archiveFileName = "javacpp-$javacppPlatform-without-crt.jar"
    destinationDirectory = layout.buildDirectory.dir("javacpp")
    from({ zipTree(javacppNatives.singleFile) }) {
        exclude(
            "**/api-ms-win-*.dll",
            "**/ucrtbase.dll",
            "**/vcruntime140*.dll",
            "**/msvcp140*.dll",
            "**/concrt140.dll",
            "**/vcomp140.dll",
            "**/libomp140*.dll",
        )
    }
}

val licenseConfig by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory.dir("release/licenses"))
    from("licenses") {
        expand(
            "javacpp" to libs.versions.javacv.get(),
            "ffmpeg" to libs.versions.ffmpeg.get().substringBefore("-"),
        )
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
        filterVariants.add("runtimeClasspath")
    }
    library {
        mergePlatformArtifacts = true
        exclusionPatterns.add("org\\.bytedeco:.*".toPattern())
        exclusionPatterns.add("net\\.java\\.dev\\.jna:jna".toPattern())
        licenceExclusions.forEach { exclusionPatterns.add(it.toPattern()) }
    }
}

val buildValues = registerBuildValues()

tasks.processResources {
    from(tasks.exportLibraryDefinitions)
    from(buildValues)
}

val mlsDesktopLibs = configurations.dependencyScope("mlsDesktopLibs")
val mlsDesktopLibsPath = configurations.resolvable("mlsDesktopLibsPath") { extendsFrom(mlsDesktopLibs.get()) }
dependencies { mlsDesktopLibs(project(":core", "mlsDesktopLibs")) }
val bundleMlsNatives = when (hostOs) {
    HostOs.LINUX -> true
    HostOs.WINDOWS -> providers.gradleProperty("fresence.mlsNatives").isPresent
}
if (bundleMlsNatives) tasks.jar { from(mlsDesktopLibsPath) }

dependencies {
    implementation(project(":core"))
    implementation(project(":screens"))
    implementation(project(":card"))
    implementation(libs.ktor.client.okhttp)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.mp.resources)
    implementation(libs.material.kolor.material3)
    implementation(libs.coil.compose)
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.unixsocket)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.javacv.get().toString()) { isTransitive = false }
    implementation(libs.ffmpeg)
    runtimeOnly("${libs.ffmpeg.get()}:$javacppPlatform")
    runtimeOnly(files(javacppWithoutCrt))
    testImplementation(libs.kotlin.test)
    testImplementation(libs.compose.mp.ui.test)
    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.androidx.sqlite.bundled)
    testImplementation(project(":demo"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.quickjs.kt)
    testImplementation(libs.zxing.core)
}

// Internal in their modules: the scene player of :card (SceneScriptTwinTest against shell/scene.mjs) and
// onSideButtons of :screens (SideButtonsTest against the AWT buttons of XToolkit).
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileTestKotlin") {
    friendPaths.from(
        configurations.testCompileClasspath.map { classpath ->
            classpath.filter { it.name.startsWith("card") || it.name.startsWith("screens") }
        },
    )
}
tasks.named<Test>("test") {
    val shellScripts = files("shell/scene.mjs", "shell/hues.mjs", "shell/outlines.mjs", "shell/shapes.mjs", "shell/fonts.mjs", "shell/link.mjs")
    inputs.files(shellScripts).withPropertyName("shellScripts").withPathSensitivity(PathSensitivity.RELATIVE)
    val recordShell = providers.gradleProperty("fresence.recordShell").isPresent.toString()
    inputs.property("recordShell", recordShell)
    systemProperty("fresence.recordShell", recordShell)
}

tasks.named<ProcessResources>("processSnapshotResources") {
    from(rootProject.layout.projectDirectory.dir("apps/android/src/main/res/drawable-nodpi"))
}

dependencies {
    "snapshotImplementation"(compose.desktop.currentOs)
    "snapshotImplementation"(project(":demo"))
    "snapshotImplementation"(libs.kotlin.test.junit)
    "snapshotImplementation"(libs.compose.mp.ui.test)
    "snapshotImplementation"(libs.roborazzi.compose.desktop)
    "snapshotImplementation"(libs.kotlinx.coroutines.test)
}

val snapshotCompilation = kotlin.target.compilations.getByName("snapshot")

val snapshotStabilityTest = "*SnapshotSuiteTest.snapshotsAreIdenticalBetweenRuns"

val repoRoot = rootDir.parentFile
val snapshotGoldens = repoRoot.resolve("unsynced/app/snapshots")
val snapshotManifest = layout.projectDirectory.file("snapshots.manifest")
val snapshotStoreDir = providers.environmentVariable("FRESENCE_SNAPSHOT_STORE")

val snapshotStoreScript = repoRoot.resolve("tools/test/snapshot_store.py")

fun snapshotStoreTask(name: String, description: String, vararg command: String) = tasks.register<Exec>(name) {
    this.description = description
    group = "verification"
    enabled = snapshotStoreScript.isFile
    workingDir = repoRoot
    commandLine("python3", "-I", snapshotStoreScript.absolutePath, *command)
    snapshotStoreDir.orNull?.let { environment("FRESENCE_SNAPSHOT_STORE", it) }
    outputs.upToDateWhen { false }
}

val materializeSnapshots = snapshotStoreTask(
    "materializeSnapshots",
    "Makes unsynced/app/snapshots equal to client/apps/desktop/snapshots.manifest from the snapshot store",
    "materialize",
)
val captureSnapshots = snapshotStoreTask(
    "captureSnapshots",
    "Stores the images of unsynced/app/snapshots and writes unsynced/app/snapshots.local.manifest",
    "capture",
)

val snapshotFontsDir = layout.projectDirectory.dir("src/snapshot/fonts")
val appFontsDir = rootProject.layout.projectDirectory.dir("ui/design/src/commonMain/composeResources/font")

// The snapshot JVM sees only the fonts the sources ship: the app bundles Google Sans, and glyphs it lacks would fall back to the fonts of the host.
val writeSnapshotFontConfig = tasks.register("writeSnapshotFontConfig") {
    val config = layout.buildDirectory.file("snapshot-fontconfig/fonts.conf")
    val ours = snapshotFontsDir.asFile.absolutePath
    val bundled = appFontsDir.asFile.absolutePath
    inputs.property("fontDirs", "$ours $bundled")
    outputs.file(config)
    doLast {
        val file = config.get().asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            <?xml version="1.0"?>
            <!DOCTYPE fontconfig SYSTEM "fonts.dtd">
            <fontconfig>
              <dir>$ours</dir>
              <dir>$bundled</dir>
              <cachedir>${file.parentFile.absolutePath}/cache</cachedir>
              <selectfont><rejectfont><glob>*/material_symbols_rounded.ttf</glob></rejectfont></selectfont>
              <alias binding="same"><family>sans-serif</family><prefer><family>Google Sans</family></prefer></alias>
            </fontconfig>
            """.trimIndent(),
        )
    }
}

// Absolute paths of the checkout as JVM arguments: a system property is a cache key input, an unannotated provider is not, and its files are inputs already.
class CheckoutPaths(@get:Internal val goldens: File, @get:Internal val classes: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() = listOf(
        "-Dfresence.snapshots=${goldens.absolutePath}",
        "-Dsnapshot.classes=${classes.asPath}",
    )
}

// The stability test renders the whole suite twice in one JVM, so it has a task of its own instead of holding one fork of the suite.
fun Test.snapshotSuite(recording: Boolean = false) {
    group = "verification"
    dependsOn(writeSnapshotFontConfig)
    inputs.dir(snapshotFontsDir).withPropertyName("snapshotFonts").withPathSensitivity(PathSensitivity.RELATIVE)
    environment("FONTCONFIG_FILE", layout.buildDirectory.file("snapshot-fontconfig/fonts.conf").get().asFile.absolutePath)
    maxParallelForks = providers.gradleProperty("testForks").get().toInt()
    filter.excludeTestsMatching(snapshotStabilityTest)
    providers.gradleProperty("impactLog").orNull?.let { dir ->
        forkEvery = 1
        jvmArgs("-Xlog:class+load=info:file=$dir/load-%p.log")
    }
    testClassesDirs = project.files(snapshotCompilation.output.classesDirs)
    classpath = project.files(snapshotCompilation.output.allOutputs, snapshotCompilation.runtimeDependencyFiles)
    useJUnit()
    maxHeapSize = "2g"
    timeout.set(Duration.ofMinutes(30))
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {
            if (suite.isComposite && suite.className != null) logger.lifecycle("snapshot_class_start ${suite.className}")
        }

        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.isComposite && suite.className != null) {
                val seconds = (result.endTime - result.startTime) / 1000
                val counts = "tests=${result.testCount} failed=${result.failedTestCount}"
                logger.lifecycle("snapshot_class_done ${suite.className} $counts seconds=$seconds")
            }
        }

        override fun beforeTest(testDescriptor: TestDescriptor) = Unit

        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) = Unit
    })
    // The goldens folder is the output of a record run, so an up-to-date or cached run restores the images it would render.
    if (recording) {
        notesCheckout()?.let { notes ->
            val specs = fileTree(notes.resolve("checks/specs")) {
                include("specs/**/spec.md", "changes/*/specs/**/spec.md")
                exclude("changes/archive/**")
            }
            inputs.files(specs).withPropertyName("snapshotSpecs").withPathSensitivity(PathSensitivity.RELATIVE)
        }
        outputs.dir(snapshotGoldens).withPropertyName("snapshotImages")
        val images = snapshotGoldens
        doFirst { images.deleteRecursively() }
    } else {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Duser.language=en", "-Duser.country=US")
    jvmArgumentProviders.add(CheckoutPaths(snapshotGoldens, snapshotCompilation.output.classesDirs))
}

// The Roborazzi plugin drives only the task named test, so a run of its tasks turns test into the snapshot suite.
val roborazziRun = gradle.startParameter.taskNames.any { "Roborazzi" in it }
val roborazziCompares = gradle.startParameter.taskNames.any { "verifyRoborazzi" in it || "compareRoborazzi" in it }

tasks.matching { it.name == "recordRoborazziJvm" }.configureEach { finalizedBy(captureSnapshots) }

tasks.register<Test>("snapshotTest") {
    description = "Runs the snapshot suite without recording or verifying"
    snapshotSuite()
}

tasks.register<Test>("snapshotStability") {
    description = "Renders every snapshot twice and fails when the bytes differ between the runs"
    snapshotSuite()
    maxParallelForks = 1
    timeout.set(Duration.ofMinutes(40))
    systemProperty("fresence.test.timeout.seconds", Duration.ofMinutes(40).seconds)
    filter.setExcludePatterns()
    filter.setIncludePatterns(snapshotStabilityTest)
}

val releaseVersionName = findProperty("releaseVersionName") as String?

kotlin.sourceSets.getByName("main").kotlin.srcDir(if (releaseVersionName == null) "src/demo/kotlin" else "src/release/kotlin")
if (releaseVersionName == null) dependencies { implementation(project(":demo")) }

val helperResources = layout.buildDirectory.dir("helper")
// Compose takes app resources from the subfolder named after the target OS; the name must match HELPER_EXE in Helper.kt.
val helperBinary = helperResources.map { it.file("windows/fresence-helper.exe") }
val buildHelper = tasks.register<Exec>("buildHelper") {
    enabled = when (hostOs) {
        HostOs.LINUX -> false
        HostOs.WINDOWS -> true
    }
    workingDir = rootDir.parentFile
    environment("CGO_ENABLED", "0")
    commandLine("go", "build", "-trimpath", "-ldflags", "-s -w -H=windowsgui", "-o", helperBinary.get().asFile.absolutePath, "./cli/fresence-helper")
    outputs.file(helperBinary)
    outputs.upToDateWhen { false }
}

// The path is repeated in install.sh and PKGBUILD as lib/app/resources/fresence; the name must match CLI_NAME in CliLink.kt.
val cliBinary = helperResources.map { it.file("linux/fresence") }
val buildCli = tasks.register<Exec>("buildCli") {
    enabled = when (hostOs) {
        HostOs.LINUX -> true
        HostOs.WINDOWS -> false
    }
    workingDir = rootDir.parentFile
    environment("CGO_ENABLED", "0")
    val flags = "-s -w -X main.version=${releaseVersionName ?: "dev"}"
    commandLine("go", "build", "-trimpath", "-ldflags", flags, "-o", cliBinary.get().asFile.absolutePath, "./cli/fresence")
    outputs.file(cliBinary)
    outputs.upToDateWhen { false }
}

// install.sh and PKGBUILD link these files from lib/app/resources/completions.
val stageCompletions = tasks.register<Sync>("stageCompletions") {
    from(rootProject.layout.projectDirectory.dir("../packaging/completions"))
    into(helperResources.map { it.dir("linux/completions") })
}

// A desktop shell imports lib/app/resources/shell by path; FresenceScene.qml loads its fonts from fonts/ there.
val shellModule = helperResources.map { it.dir("linux/shell") }
val stageShell = tasks.register<Sync>("stageShell") {
    from("shell")
    into("fonts") {
        from(appFontsDir)
        from(rootProject.layout.projectDirectory.dir("ui/design/src/commonMain/composeResources/files")) { include("*_ofl.txt") }
    }
    into("protocol") {
        from(rootProject.layout.projectDirectory.dir("../protocol")) { include("scene.md", "json/schema/local_api.json") }
    }
    into(shellModule)
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(buildHelper, buildCli, stageShell, stageCompletions) }

tasks.named<Test>("test") {
    inputs.files(stageShell).withPropertyName("shellModule").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("fresence.shellModule", shellModule.get().asFile.absolutePath)
}

val bouncyCastle = configurations.detachedConfiguration(libs.bouncycastle.prov.get()).apply { isTransitive = false }

// Only Argon2 uses BouncyCastle. The jlinked runtime lacks some providers java.security names, and looking them up
// instantiates every provider a classpath jar declares, so the shipped jar declares none.
val argon2Jar by tasks.registering(Jar::class) {
    archiveFileName = "bcprov-argon2.jar"
    destinationDirectory = layout.buildDirectory.dir("argon2")
    isReproducibleFileOrder = true
    isPreserveFileTimestamps = false
    // CryptoServicesRegistrar, which every digest initialises, builds asn1 and math values.
    val kept = listOf("asn1", "crypto", "math", "util").map { "org/bouncycastle/$it/**" } + "META-INF/LICENSE.md"
    from({ zipTree(bouncyCastle.singleFile) }) {
        include(kept)
    }
    // Gradle fingerprints a zipTree source as the whole archive, so a changed pattern alone leaves the task up to date.
    inputs.property("kept", kept)
}

// jpackage copies app resources without their file mode.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val cli = layout.buildDirectory.file("compose/binaries/main/app/Fresence/lib/app/resources/fresence").get().asFile
    val os = hostOs
    val image = layout.buildDirectory.dir("compose/binaries/main/app/Fresence")
    // A launcher reads its JVM options from the cfg of its own name; Launchers.kt starts into the tray through this copy.
    val trayCopies = when (os) {
        HostOs.LINUX -> mapOf("bin/Fresence" to "bin/FresenceTray", "lib/app/Fresence.cfg" to "lib/app/FresenceTray.cfg")
        HostOs.WINDOWS -> mapOf("Fresence.exe" to "FresenceTray.exe", "app/Fresence.cfg" to "app/FresenceTray.cfg")
    }
    val trimmed = argon2Jar.flatMap { it.archiveFile }
    dependsOn(argon2Jar)
    inputs.file(trimmed).withPropertyName("argon2Jar").withPathSensitivity(PathSensitivity.NONE)
    doLast {
        val shipped = image.get().asFile.walk().single { it.name.startsWith("bcprov-") && it.extension == "jar" }
        trimmed.get().asFile.copyTo(shipped, overwrite = true)
        when (os) {
            HostOs.LINUX -> check(cli.setExecutable(true, false)) { "cli_not_executable path=$cli" }
            HostOs.WINDOWS -> Unit
        }
        trayCopies.forEach { (from, to) ->
            val root = image.get().asFile.toPath()
            Files.copy(root.resolve(from), root.resolve(to), StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

compose.desktop {
    application {
        mainClass = "app.fresence.desktop.MainKt"
        javaHome = javaToolchains.launcherFor { languageVersion = desktopJava }.get().metadata.installationPath.asFile.absolutePath
        jvmArgs("--enable-native-access=ALL-UNNAMED", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED", "-Dslf4j.internal.verbosity=ERROR")
        // The AOT cache copies its heap objects into the initial old generation; the JVM does not start when they do not fit.
        jvmArgs(
            "-XX:+UseSerialGC",
            "-XX:MinHeapSize=16m",
            "-XX:InitialHeapSize=32m",
            "-Xmx256m",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=15",
            "-XX:-ShrinkHeapInSteps",
            "-Xmn8m",
            "-XX:TieredStopAtLevel=1",
            "-XX:TrimNativeHeapInterval=30000",
            "-XX:+UnlockDiagnosticVMOptions",
            "-XX:ArchiveRelocationMode=0",
        )
        // JavaCPP caps the process working set at 4x -Xmx by default, shared DLL pages included, and fails every FFmpeg allocation above it.
        jvmArgs("-Dorg.bytedeco.javacpp.maxPhysicalBytes=0")
        releaseVersionName?.let {
            // Beside the app-image, so reinstalls and updates keep the logs: $APPDIR is Fresence/app on Windows and Fresence/lib/app on Linux.
            val crashDir = when (hostOs) {
                HostOs.LINUX -> "\$APPDIR/../../../crashes"
                HostOs.WINDOWS -> "\$APPDIR/../../crashes"
            }
            jvmArgs("-Dfresence.release=$it", "-Dfresence.crashDir=$crashDir", "-XX:ErrorFile=$crashDir/hs_err_pid%p.log")
        }
        nativeDistributions {
            modules("jdk.security.auth", "java.management", "jdk.management", "jdk.httpserver")
            appResourcesRootDir = helperResources
            packageName = "Fresence"
            packageVersion = releaseVersionName?.substringBefore("-") ?: "0.1.0"
            linux.iconFile = file("src/main/resources/fresence.png")
            windows.iconFile = file("fresence.ico")
        }
    }
}

// A cold start of the app-image with throwaway user dirs records a JDK AOT cache, which the launcher maps on every later start.
// jpackage strips bin/java from the runtime, so both steps go through the launcher and JAVA_TOOL_OPTIONS.
tasks.register("trainAotCache") {
    dependsOn("createDistributable")
    val image = layout.buildDirectory.dir("compose/binaries/main/app/Fresence").get().asFile
    val (appDirPath, launcherPath, trayLauncherPath) = when (hostOs) {
        HostOs.LINUX -> Triple("lib/app", "bin/Fresence", "bin/FresenceTray")
        HostOs.WINDOWS -> Triple("app", "Fresence.exe", "FresenceTray.exe")
    }
    doLast {
        val appDir = image.resolve(appDirPath)
        val launcher = image.resolve(launcherPath)
        val cache = appDir.resolve("fresence.aot")
        val trayCache = appDir.resolve("fresence-tray.aot")
        val aotConfig = temporaryDir.resolve("fresence.aotconf")
        // The single-instance socket lives under XDG_RUNTIME_DIR or LOCALAPPDATA, and a unix socket path is capped at 108 bytes.
        val home = Files.createTempDirectory("fresence-aot").toFile()
        fun launch(log: String, options: String, vararg args: String, through: File = launcher): Process = ProcessBuilder(through.path, *args).apply {
            environment()["JAVA_TOOL_OPTIONS"] = options
            listOf("APPDATA", "LOCALAPPDATA", "XDG_CONFIG_HOME", "XDG_CACHE_HOME", "XDG_STATE_HOME", "XDG_DATA_HOME", "XDG_RUNTIME_DIR")
                .forEach { environment()[it] = home.resolve(it).apply { mkdirs() }.path }
            redirectErrorStream(true)
            redirectOutput(temporaryDir.resolve("$log.log"))
        }.start()
        val record = launch("record", "-XX:AOTMode=record -XX:AOTConfiguration=$aotConfig -Dfresence.aot-training=true -Dfresence.origin=http://127.0.0.1:9")
        check(!record.waitFor(20, TimeUnit.SECONDS)) { "aot_train_app_exited code=${record.exitValue()} log=$temporaryDir/record.log" }
        val trained = generateSequence { Thread.sleep(500) }.take(120).any {
            home.walk().any { it.extension == "log" && "desktop_pages_trained" in it.readText() }
        }
        check(trained) { "aot_train_pages_missing log=$temporaryDir/record.log" }
        launch("quit", "", "--quit").waitFor(30, TimeUnit.SECONDS)
        if (!record.waitFor(60, TimeUnit.SECONDS)) {
            record.destroyForcibly()
            error("aot_train_quit_timeout log=$temporaryDir/record.log")
        }
        check(aotConfig.isFile) { "aot_train_no_config log=$temporaryDir/record.log" }
        fun create(log: String, into: File, vararg extra: String): Boolean {
            // Cached adapters fail to link at run time on Temurin 25.0.4 and print a warning per adapter.
            val options = listOf(
                "-XX:AOTMode=create",
                "-XX:AOTConfiguration=$aotConfig",
                "-XX:AOTCache=$into",
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:-AOTAdapterCaching",
                "-XX:-AOTStubCaching",
                *extra,
            )
            val process = launch(log, options.joinToString(" "))
            if (!process.waitFor(5, TimeUnit.MINUTES)) process.destroyForcibly()
            return !process.isAlive && process.exitValue() == 0 && into.isFile
        }
        check(create("create", cache)) { "aot_train_create_failed log=$temporaryDir/create.log" }
        // Linking every cached class at start costs a tray, which loads under half of them, tens of MB.
        val lazy = create("create-tray", trayCache, "-XX:-AOTClassLinking")
        if (!lazy) {
            trayCache.delete()
            logger.warn("aot_train_tray_create_failed log=$temporaryDir/create-tray.log")
        }
        val options = Regex("""\[JavaOptions](\r?\n)""")
        listOf(launcher to cache, image.resolve(trayLauncherPath) to if (lazy) trayCache else cache).forEach { (each, used) ->
            val name = each.nameWithoutExtension
            val cfg = appDir.resolve("$name.cfg")
            cfg.writeText(cfg.readText().replace(options, "[JavaOptions]\$1java-options=-XX:AOTCache=\\\$APPDIR/${used.name}\$1"))
            check("AOTCache" in cfg.readText()) { "aot_train_cfg_unchanged cfg=$cfg" }
            val start = launch("start-$name", "", "--quit", through = each)
            val log = temporaryDir.resolve("start-$name.log")
            check(start.waitFor(30, TimeUnit.SECONDS) && start.exitValue() == 0 && "AOT cache" !in log.readText()) {
                "aot_train_cache_refused log=$log"
            }
        }
        home.deleteRecursively()
    }
}

fun gitOutput(vararg args: String) = providers.exec { commandLine("git", *args) }.standardOutput.asText.map { it.trim() }

// Above any FRESENCE_MIN_CLIENT the server may set; tools/run/desktop, tools/run/hot and tools/run/win use the same version.
val devRelease = if (repoRoot.resolve(".git").exists()) {
    gitOutput("rev-parse", "--short", "HEAD").map { "99.0.0-dev+$it" }
} else {
    providers.provider { "99.0.0-dev" }
}

// DesktopPlatform keeps config, seen media, caches and state under the XDG dirs, so a test run reading the user's own would depend on the host.
tasks.withType<Test>().configureEach {
    val home = layout.buildDirectory.dir("test-home/$name").get().asFile
    val dirs = mapOf("XDG_CONFIG_HOME" to "config", "XDG_CACHE_HOME" to "cache", "XDG_STATE_HOME" to "state", "XDG_DATA_HOME" to "data")
    dirs.forEach { (variable, dir) -> environment(variable, home.resolve(dir).absolutePath) }
    doFirst {
        home.deleteRecursively()
        dirs.values.forEach { home.resolve(it).mkdirs() }
    }
}

tasks.test {
    if (roborazziRun) {
        snapshotSuite(recording = !roborazziCompares)
        if (roborazziCompares) {
            dependsOn(materializeSnapshots)
            inputs.file(snapshotManifest).withPropertyName("snapshotManifest").withPathSensitivity(PathSensitivity.NONE)
        }
    } else {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
        val release = devRelease
        inputs.property("devRelease", release)
        jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dfresence.devRelease=${release.get()}") })
        val trimmed = argon2Jar.flatMap { it.archiveFile }
        inputs.file(trimmed).withPropertyName("argon2Jar").withPathSensitivity(PathSensitivity.NONE)
        jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dfresence.argon2Jar=${trimmed.get().asFile.absolutePath}") })
        maxParallelForks = providers.gradleProperty("testForks").get().toInt()
        if (rootDir.parentFile.resolve("server/testenv/test-env").isFile) {
            dependsOn(":core:buildFresenceNext")
            systemProperty("fresence.next-dir", project(":core").layout.buildDirectory.dir("server").get().asFile.absolutePath)
            systemProperty("fresence.test-env", rootDir.parentFile.resolve("server/testenv/test-env").absolutePath)
        }
        val mlsLibrary = rootDir.parentFile.resolve("unsynced/native/target/debug/libfresence_mls.so")
        dependsOn(":core:buildMlsHost")
        inputs.files(mlsLibrary).withPropertyName("mlsLibrary").withPathSensitivity(PathSensitivity.NONE)
        systemProperty("jna.library.path", mlsLibrary.parentFile.absolutePath)
        systemProperty("fresence.journeyReports", layout.buildDirectory.dir("reports/journeys").get().asFile.absolutePath)
        // The outer runTest of runDesktopComposeUiTest takes this default and not testTimeout, as long as JOURNEY_TIMEOUT.
        systemProperty("kotlinx.coroutines.test.default_timeout", "3m")
        systemProperty("fresence.keyringTest", providers.gradleProperty("keyringTest").isPresent)
        systemProperty("fresence.journey", providers.gradleProperty("journey").getOrElse(""))
        systemProperty("fresence.season-date", "2026-06-15")
        systemProperty("fresence.jnaVersion", libs.versions.jna.get())
    }
}
