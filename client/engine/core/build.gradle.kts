import java.security.MessageDigest

plugins {
    id("fresence.jvm-library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.wire)
    `java-test-fixtures`
}

kotlin {
    jvmToolchain(17)
}

wire {
    sourcePath {
        srcDir(rootProject.layout.projectDirectory.dir("../protocol/protobuf/proto"))
        srcJar(libs.proto.google.common.protos)
        include("fresence/**/*.proto", "google/rpc/status.proto", "google/rpc/error_details.proto")
    }
    kotlin {
        rpcRole = "client"
        includes = listOf(
            "fresence.identity.v1.AccountService",
            "fresence.identity.v1.SessionService",
            "fresence.rooms.v1.RoomService",
            "fresence.delivery.v1.DeliveryService",
            "fresence.media.v1.MediaService",
            "fresence.catalog.v1.PackService",
            "fresence.health.v1.HealthService",
            "google.rpc.Status",
            "google.rpc.ErrorInfo",
        )
    }
}

// A resource folder cannot be listed inside an APK, so the build lists the style packs.
val listTileStyles = tasks.register("listTileStyles") {
    val packs = layout.projectDirectory.dir("src/main/resources/app/fresence/client/tiles/styles")
    val out = layout.buildDirectory.dir("generated/tileStyles")
    inputs.files(fileTree(packs)).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(out)
    doLast {
        val list = out.get().file("app/fresence/client/tiles/styles.txt").asFile
        list.parentFile.mkdirs()
        list.writeText(packs.asFile.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted().joinToString("\n"))
    }
}
sourceSets.main { resources.srcDir(listTileStyles) }

val repo = rootDir.parentFile
val nextBin = layout.buildDirectory.dir("server")
val serverInTree = repo.resolve("server/testenv/test-env").isFile
val buildFresenceNext = tasks.register<Exec>("buildFresenceNext") {
    workingDir = repo
    val out = nextBin.get().asFile.absolutePath + "/"
    commandLine(
        "go", "build", "-trimpath", "-buildvcs=false", "-tags", "faults", "-o", out,
        "./server/cmd/fresence-server", "github.com/nats-io/nats-server/v2",
    )
    inputs.files(
        repo.resolve("go.mod"),
        repo.resolve("go.sum"),
        fileTree(repo.resolve("server")) { exclude("**/*_test.go") },
        fileTree(repo.resolve("protocol")) { exclude("**/*_test.go", "tests/testdata/**") },
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(nextBin)
}

class ServerBinary(@get:InputDirectory @get:PathSensitive(PathSensitivity.NONE) val next: Provider<Directory>, @get:Internal val testEnv: File) :
    CommandLineArgumentProvider {
    override fun asArguments() = listOf(
        "-Dfresence.next-dir=${next.get().asFile.absolutePath}",
        "-Dfresence.test-env=${testEnv.absolutePath}",
    )
}

tasks.withType<Test>().configureEach {
    if (serverInTree) {
        dependsOn(buildFresenceNext)
        jvmArgumentProviders += ServerBinary(nextBin, repo.resolve("server/testenv/test-env"))
    }
    maxParallelForks = 2
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    inputs.property("standUrl", providers.environmentVariable("FRESENCE_STAND_URL").orElse(""))
    val recordDemoTiles = providers.gradleProperty("fresence.recordDemoTiles").isPresent.toString()
    inputs.property("recordDemoTiles", recordDemoTiles)
    systemProperty("fresence.recordDemoTiles", recordDemoTiles)
    inputs.files(repo.resolve("client/engine/demo/src/commonMain/kotlin/app/fresence/demo/SampleTileScenes.kt"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

val mlsNative = layout.projectDirectory.dir("native")
val mlsPrebuiltRoot = providers.gradleProperty("fresence.mlsNatives").map { layout.projectDirectory.dir(it) }
val mlsPrebuilt = mlsPrebuiltRoot.map { it.dir("libs") }
val mlsHostLibrary = repo.resolve("unsynced/native/target/debug/libfresence_mls.so")
val buildMlsHost = tasks.register<Exec>("buildMlsHost") {
    enabled = !mlsPrebuiltRoot.isPresent
    workingDir = mlsNative.asFile
    commandLine("cargo", "build", "--locked", "-p", "fresence-mls", "--features", "test-hooks")
    inputs.files(fileTree(mlsNative) { include("Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "src/**") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(mlsHostLibrary)
    outputs.cacheIf { true }
}
val mlsBindings = layout.buildDirectory.dir("generated/uniffi")
val generateMlsBindings = tasks.register<Exec>("generateMlsBindings") {
    enabled = !mlsPrebuiltRoot.isPresent
    workingDir = mlsNative.asFile
    val library = mlsHostLibrary.toRelativeString(mlsNative.asFile)
    val out = mlsBindings.get().asFile.toRelativeString(mlsNative.asFile)
    commandLine("cargo", "run", "--locked", "-q", "-p", "uniffi-bindgen", "--", "generate")
    args("--library", library, "--language", "kotlin", "--out-dir", out, "--no-format")
    inputs.files(buildMlsHost).withPathSensitivity(PathSensitivity.NONE)
    inputs.files(mlsNative.file("uniffi.toml"), mlsNative.dir("uniffi-bindgen")).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(mlsBindings)
    outputs.cacheIf { true }
}
kotlin.sourceSets.main { kotlin.srcDir(if (mlsPrebuiltRoot.isPresent) mlsPrebuiltRoot.map { it.dir("uniffi") } else generateMlsBindings) }

class MlsHostLibrary(@get:InputFiles @get:PathSensitive(PathSensitivity.NONE) val library: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Djna.library.path=${library.singleFile.parentFile.absolutePath}")
}

val mlsShippedContract = "app.fresence.mls.ShippedLibraryContractTest"
tasks.test {
    jvmArgumentProviders += MlsHostLibrary(files(buildMlsHost))
    filter.excludeTestsMatching(mlsShippedContract)

    // The nightly set also runs every class of this runner or of this sweep: a rename of either takes them out of that set without a red.
    val nightlyMarkers = listOf("app/fresence/client/SeededRunner", "sweepSampledCrashPoints")
    val nightlyMode = providers.systemProperty("fresence.nightlyTests").orElse(providers.gradleProperty("nightlyTests")).orElse("")
    doFirst {
        if (nightlyMode.get() != "only") return@doFirst
        val test = this as Test
        test.testClassesDirs.asFileTree.visit {
            if (isDirectory || !name.endsWith(".class")) return@visit
            val bytes = file.readText(Charsets.ISO_8859_1)
            if (nightlyMarkers.any { it in bytes }) {
                test.filter.includeTestsMatching(relativePath.pathString.removeSuffix(".class").replace('/', '.').substringBefore('$'))
            }
        }
    }
}

val buildMlsHostRelease = tasks.register<Exec>("buildMlsHostRelease") {
    enabled = !mlsPrebuiltRoot.isPresent
    workingDir = mlsNative.asFile
    commandLine("cargo", "build", "--locked", "--release", "-p", "fresence-mls")
    inputs.files(fileTree(mlsNative) { include("Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "src/**") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(repo.resolve("unsynced/native/target/release/libfresence_mls.so"))
}

val mlsShippedLibraryTest = tasks.register<Test>("mlsShippedLibraryTest") {
    enabled = !mlsPrebuiltRoot.isPresent
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    jvmArgumentProviders += MlsHostLibrary(files(buildMlsHostRelease))
    filter.includeTestsMatching(mlsShippedContract)
}
tasks.check { dependsOn(mlsShippedLibraryTest) }

val mlsReleaseTarget = repo.resolve("unsynced/native/target")
val mlsSources = fileTree(mlsNative) { include("Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "src/**") }
val ndkBin = providers.environmentVariable("ANDROID_HOME")
    .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
    .map { "$it/ndk/${libs.versions.ndk.get()}/toolchains/llvm/prebuilt/linux-x86_64/bin" }

val mlsReleaseBuild = providers.gradleProperty("releaseVersionName").isPresent
val mlsBuildFlags = "cargo build --locked --release -p fresence-mls; remap-path-prefix; build-id=none; linker=ndk-${libs.versions.ndk.get()}-api31"
val mlsTree = fileTree(mlsNative) { exclude("target/**") }

fun mlsCacheKey(target: String): String? {
    if (mlsReleaseBuild) return null
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update("$target\n$mlsBuildFlags\n".toByteArray())
    val root = mlsNative.asFile.toPath()
    mlsTree.files.sortedBy { root.relativize(it.toPath()).toString() }.forEach {
        digest.update(root.relativize(it.toPath()).toString().toByteArray())
        digest.update(0)
        digest.update(it.readBytes())
        digest.update(0)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

tasks.register("mlsNativeCacheKey") {
    val targets = listOf("aarch64-linux-android", "x86_64-linux-android", "x86_64-unknown-linux-gnu", "x86_64-pc-windows-gnu")
    notCompatibleWithConfigurationCache("hashes the native tree at execution")
    doLast {
        targets.forEach { println("$it ${mlsCacheKey(it) ?: "release build, cache bypassed"}") }
    }
}

fun registerMlsRelease(name: String, layoutByTarget: Map<String, String>, configure: Exec.() -> Unit = {}): TaskProvider<Sync> {
    val build = tasks.register<Exec>("build$name") {
        workingDir = mlsNative.asFile
        commandLine("cargo", "build", "--locked", "--release", "-p", "fresence-mls")
        layoutByTarget.keys.forEach { args("--target", it.substringBefore('/')) }
        inputs.files(mlsSources).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("buildFlags", mlsBuildFlags)
        layoutByTarget.keys.forEach {
            outputs.file(mlsReleaseTarget.resolve(it.replace("/", "/release/"))).withPropertyName(it.substringBefore('/').replace('-', '_'))
        }
        val cached = !mlsReleaseBuild
        outputs.cacheIf { cached }
        configure()
    }
    val layoutDir = layout.buildDirectory.dir("mls/$name")
    val sync = tasks.register<Sync>(name) {
        layoutByTarget.forEach { (target, dir) ->
            val file = target.substringAfterLast('/')
            if (mlsPrebuilt.isPresent) {
                from(mlsPrebuilt.map { it.file("$dir-$file") }) {
                    into(dir)
                    rename { file }
                }
            } else {
                from(build.map { mlsReleaseTarget.resolve(target.replace("/", "/release/")) }) { into(dir) }
            }
        }
        into(layoutDir)
    }
    configurations.consumable(name) { outgoing.artifact(layoutDir) { builtBy(sync) } }
    return sync
}

registerMlsRelease(
    "mlsAndroidLibs",
    mlsAndroidAbis.mapKeys { (target, _) -> "$target/libfresence_mls.so" },
) {
    val found = ndkBin.orNull
    doFirst {
        val bin = found?.takeIf { File(it).isDirectory }
            ?: throw GradleException("No Android NDK: set ANDROID_HOME to an SDK with the NDK (looked in ${found ?: "nothing, ANDROID_HOME is unset"})")
        (this as Exec).environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", "$bin/aarch64-linux-android31-clang")
        environment("CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER", "$bin/x86_64-linux-android31-clang")
    }
}
registerMlsRelease(
    "mlsDesktopLibs",
    mapOf("x86_64-unknown-linux-gnu/libfresence_mls.so" to "linux-x86-64", "x86_64-pc-windows-gnu/fresence_mls.dll" to "win32-x86-64"),
)

dependencies {
    api(project(":model"))
    api(libs.ktor.client.core)
    implementation(libs.ktor.client.websockets)
    implementation(libs.wire.grpc.client)
    implementation(libs.tink.android)
    implementation(libs.bouncycastle.prov)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jna)
    implementation(libs.quickjs4j.core)
    testFixturesImplementation(libs.quickjs4j.core)
    testFixturesImplementation(libs.kotlin.test)
    testFixturesImplementation(libs.kotlin.test.junit)
    testFixturesImplementation(libs.ktor.client.okhttp)
    testFixturesApi(libs.wire.grpc.client)
    testFixturesApi(libs.kotlinx.coroutines.test)
    testImplementation(project(":demo"))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.jna)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.okhttp)
}
