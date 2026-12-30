import com.android.build.api.artifact.SingleArtifact
import org.gradle.work.DisableCachingByDefault
import java.nio.file.Files
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    id("fresence.base")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.aboutlibraries.android)
    alias(libs.plugins.sentry.android)
}

// Above any FRESENCE_MIN_CLIENT the server may set, so a local build is never told to update.
val DEV_VERSION = "99.0.0"

android {
    namespace = "app.fresence"
    compileSdk = 37

    val releaseVersionName = findProperty("releaseVersionName") as String?
    fun versionCodeFor(version: String): Int {
        val parts = version.substringBefore("-").split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return major * 10000 + minor * 100 + patch
    }

    signingConfigs {
        create("release") {
            val keystoreFile = System.getenv("FRESENCE_KEYSTORE_FILE")
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("FRESENCE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FRESENCE_KEY_ALIAS")
                keyPassword = System.getenv("FRESENCE_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "app.fresence"
        minSdk = 31
        targetSdk = 36
        versionCode = releaseVersionName?.let { versionCodeFor(it) } ?: 1
        versionName = releaseVersionName ?: providers.gradleProperty("clientVersion").orNull ?: DEV_VERSION
        buildConfigField("boolean", "NEUTRAL_COLORS", (providers.gradleProperty("neutralColors").orNull?.toBoolean() ?: false).toString())
        buildConfigField("boolean", "REPORT_CRASHES", (releaseVersionName != null).toString())
        buildConfigField("String", "DEV_REPORT_HOST", "\"\"")
        buildConfigField("String", "DEV_PROXY", "\"${providers.gradleProperty("devProxy").orNull.orEmpty()}\"")
        buildConfigField("String", "BUILD_ID", "\"${providers.gradleProperty("buildId").orNull.orEmpty()}\"")
        buildConfigField("String", "DEV_REPORT_TOKEN", "\"\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += mlsAndroidAbis.values }
    }

    providers.gradleProperty("testBuildType").orNull?.let { testBuildType = it }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE", "true")
            buildConfigField("boolean", "HEALTH_ACCESS", "true")
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "HEALTH_ACCESS", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The map engine is ~36 MB of uncompressed .so per APK, past the 64 MiB self-update cap (ANDROID_APK in ReleaseUpdater.kt).
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += "**/libfresence_mls.so"
        // Each jar of the tile engine lists its own dependencies under this name; the licences screen covers them.
        resources.excludes += "THIRD-PARTY.txt"
    }

    androidResources {
        // Android maps a stored font; a compressed one is inflated whole on the main thread for every weight and width used.
        noCompress += "ttf"
        // A string is read at its offset in this file; in a compressed one Android inflates everything before it, for every string.
        noCompress += "cvr"
        generateLocaleConfig = true
        localeFilters += "en"
        localeFilters += file("src/main/res").listFiles().orEmpty()
            .filter { it.name.startsWith("values-") && it.resolve("strings.xml").isFile }
            .map { it.name.removePrefix("values-") }
            .sorted()
    }

    lint {
        baseline = file("lint-baseline.xml")
        fatal += "NewApi"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric's sdk 36 sandbox sets FileDescriptor fields through jdk.internal.access, not exported by default on JDK 17+.
        unitTests.all { it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED") }
    }

    // The profile is generated on dev, which shares release code but signs with the debug key.
    sourceSets.getByName("release").baselineProfiles.directories += "src/dev/generated/baselineProfiles"

    val productionOrigin = "\"https://fresence.ug3n.com\""
    val localOrigin = "\"http://10.0.2.2:18080\""

    buildTypes {
        debug {
            buildConfigField("String", "SERVER_ORIGIN", productionOrigin)
        }
        release {
            buildConfigField("String", "SERVER_ORIGIN", productionOrigin)
            val release = signingConfigs.getByName("release")
            signingConfig = release.takeIf { it.storeFile != null }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("dev") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".dev" + (providers.gradleProperty("devIdSuffix").orNull ?: "")
            versionNameSuffix = "-dev"
            buildConfigField("String", "DEV_REPORT_TOKEN", "\"${providers.gradleProperty("devReportToken").orNull.orEmpty()}\"")
            buildConfigField("String", "DEV_REPORT_HOST", "\"${providers.gradleProperty("devReportHost").orNull.orEmpty()}\"")
            buildConfigField("String", "SERVER_ORIGIN", providers.gradleProperty("serverOrigin").orNull?.let { "\"$it\"" } ?: localOrigin)
            matchingFallbacks += "release"
            if (providers.gradleProperty("fastDev").orNull?.toBoolean() == true) {
                isMinifyEnabled = false
                isShrinkResources = false
            }
            if (providers.gradleProperty("devNoObfuscate").orNull?.toBoolean() == true) {
                proguardFile("proguard-no-obfuscate.pro")
            }
        }
    }

    listOf("debug", "dev").forEach { sourceSets.getByName(it).kotlin.directories += "src/demo/kotlin" }
    listOf("debug", "release").forEach { sourceSets.getByName(it).kotlin.directories += "src/nodev/kotlin" }
    sourceSets.getByName("test").kotlin.directories += listOf("src/testDev/kotlin", "src/dev/kotlin/app/fresence/devcapture")
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf"))
    if (providers.gradleProperty("composeReports").orNull?.toBoolean() == true) {
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}

// The jars DefaultSdkProvider of libs.robolectric names for sdk 33-36: change them together with its version.
val robolectricSdkJars = listOf(libs.android.all.sdk33, libs.android.all.sdk34, libs.android.all.sdk35, libs.android.all.sdk36)
    .map { configurations.detachedConfiguration(it.get()) }

@DisableCachingByDefault(because = "links files of the local Gradle cache")
abstract class LinkRobolectricSdks : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jars: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val directory: DirectoryProperty

    @TaskAction
    fun link() {
        directory.get().asFile.listFiles().orEmpty().forEach { Files.delete(it.toPath()) }
        jars.forEach { jar ->
            val link = directory.get().asFile.toPath().resolve(jar.name)
            runCatching { Files.createSymbolicLink(link, jar.toPath()) }.onFailure { Files.copy(jar.toPath(), link) }
        }
    }
}

val linkRobolectricSdks = tasks.register<LinkRobolectricSdks>("linkRobolectricSdks") {
    jars.from(robolectricSdkJars)
    directory.set(layout.buildDirectory.dir("robolectric-sdks"))
}

abstract class OfflineRobolectric : CommandLineArgumentProvider {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sdks: DirectoryProperty

    override fun asArguments() = listOf("-Drobolectric.offline=true", "-Drobolectric.dependency.dir=${sdks.get().asFile.absolutePath}")
}

val offlineRobolectric = objects.newInstance<OfflineRobolectric>().apply { sdks.set(linkRobolectricSdks.flatMap { it.directory }) }

tasks.withType<Test>().configureEach { jvmArgumentProviders += offlineRobolectric }

abstract class VerifyManifestPermission : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val permission: Property<String>

    @get:Input
    abstract val declared: Property<Boolean>

    @TaskAction
    fun verify() {
        val present = "android.permission.${permission.get()}\"" in manifest.get().asFile.readText()
        check(present == declared.get()) {
            "${permission.get()} is ${if (present) "declared" else "missing"} in ${manifest.get().asFile}, expected ${if (declared.get()) "declared" else "missing"}"
        }
    }
}

abstract class VerifyManifestPermissionList : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val expected: SetProperty<String>

    @get:Input
    abstract val dropped: SetProperty<String>

    @TaskAction
    fun verify() {
        val declared = Regex("""<uses-permission(?:-sdk-23)?\s[^>]*?android:name="([^"]+)"""")
            .findAll(manifest.get().asFile.readText()).map { it.groupValues[1] }.toSet()
        val revived = declared.filter { it.substringAfterLast('.') in dropped.get() }
        check(revived.isEmpty()) { "dropped permissions are back in ${manifest.get().asFile}: $revived" }
        check(declared == expected.get()) {
            "permissions of ${manifest.get().asFile} differ from the pinned list: added ${declared - expected.get()}, removed ${expected.get() - declared}"
        }
    }
}

abstract class VerifyNoSelfUpdateClasses : DefaultTask() {
    @get:InputFile
    abstract val mapping: RegularFileProperty

    @TaskAction
    fun verify() {
        val shipped = mapping.get().asFile.useLines { lines ->
            lines.filter { !it.startsWith(" ") && !it.startsWith("#") }.map { it.substringBefore(" -> ") }
                .filter { it.startsWith("app.fresence.client.selfupdate.") || it.startsWith("app.fresence.platform.update.") }
                .toList()
        }
        check(shipped.isEmpty()) { "self-update classes are in the play release: $shipped" }
    }
}

abstract class VerifyNativeAbis : DefaultTask() {
    @get:InputDirectory
    abstract val apks: DirectoryProperty

    @TaskAction
    fun verify() {
        val built = apks.get().asFile.walk().filter { it.extension == "apk" }.toList()
        check(built.isNotEmpty()) { "no APK in ${apks.get().asFile}" }
        built.forEach { apk ->
            val libs = ZipFile(apk).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }.toSet() }
            val abis = libs.map { it.split('/')[1] }.toSortedSet()
            val withoutMls = abis.filter { "lib/$it/libfresence_mls.so" !in libs }
            check(abis.isNotEmpty() && withoutMls.isEmpty()) {
                "${apk.name}: ABIs without libfresence_mls.so: ${withoutMls.ifEmpty { "the APK has no native library" }}"
            }
        }
    }
}

val verifyDistribution = tasks.register("verifyDistribution")

val playPermissions = setOf(
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.CAMERA",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.INTERNET",
    "android.permission.PACKAGE_USAGE_STATS",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.RECORD_AUDIO",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
    "android.permission.VIBRATE",
    "android.permission.WAKE_LOCK",
    "app.fresence.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "com.google.android.c2dm.permission.RECEIVE",
)

val playDroppedPermissions = setOf(
    "ACTIVITY_RECOGNITION",
    "POST_PROMOTED_NOTIFICATIONS",
    "READ_CALENDAR",
    "READ_HEALTH_DATA_IN_BACKGROUND",
    "READ_SLEEP",
    "READ_STEPS",
)

abstract class CopyJniLibs : DefaultTask() {
    @get:InputFiles
    abstract val libs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(libs)
            into(outputDir)
        }
    }
}

val mlsAndroidLibs = configurations.dependencyScope("mlsAndroidLibs")
val mlsAndroidLibsPath = configurations.resolvable("mlsAndroidLibsPath") { extendsFrom(mlsAndroidLibs.get()) }
dependencies { mlsAndroidLibs(project(":core", "mlsAndroidLibs")) }
val mlsJniLibs = tasks.register<CopyJniLibs>("mlsJniLibs") {
    libs.from(mlsAndroidLibsPath)
    outputDir.set(layout.buildDirectory.dir("mls/jniLibs"))
}

val buildValues = registerBuildValues()

androidComponents {
    onVariants { variant -> variant.sources.jniLibs?.addGeneratedSourceDirectory(mlsJniLibs, CopyJniLibs::outputDir) }
    beforeVariants { variant ->
        if (variant.productFlavors.contains("distribution" to "play") && variant.buildType != "release") variant.enable = false
    }
    onVariants(selector().withBuildType("dev")) { variant ->
        val lintVital = "${project.path}:lintVital${variant.name.replaceFirstChar { it.uppercase() }}"
        gradle.startParameter.setExcludedTaskNames(gradle.startParameter.excludedTaskNames + lintVital)
    }
    onVariants { variant ->
        variant.sources.resources?.addGeneratedSourceDirectory(buildValues, GenerateBuildValues::output)
    }
    onVariants(selector().withBuildType("release")) { variant ->
        val flavor = variant.flavorName ?: return@onVariants
        val installs = flavor == "github"
        val manifestCheck = tasks.register<VerifyManifestPermission>("verify${flavor.replaceFirstChar { it.uppercase() }}ReleaseManifest") {
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            permission.set("REQUEST_INSTALL_PACKAGES")
            declared.set(installs)
        }
        verifyDistribution { dependsOn(manifestCheck) }
        val abiCheck = tasks.register<VerifyNativeAbis>("verify${flavor.replaceFirstChar { it.uppercase() }}ReleaseNativeAbis") {
            apks.set(variant.artifacts.get(SingleArtifact.APK))
        }
        verifyDistribution { dependsOn(abiCheck) }
        if (!installs) {
            val classesCheck = tasks.register<VerifyNoSelfUpdateClasses>("verifyPlayReleaseNoSelfUpdate") {
                mapping.set(variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE))
            }
            verifyDistribution { dependsOn(classesCheck) }
            val permissionsCheck = tasks.register<VerifyManifestPermissionList>("verifyPlayReleasePermissions") {
                manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                expected.set(playPermissions)
                dropped.set(playDroppedPermissions)
            }
            verifyDistribution { dependsOn(permissionsCheck) }
        }
    }
}

sentry {
    org = "fresence"
    projectName = "fresence"
    url = "https://de.sentry.io"
    authToken = providers.environmentVariable("SENTRY_AUTH_TOKEN")
    autoUploadProguardMapping = providers.environmentVariable("SENTRY_AUTH_TOKEN").filter { it.isNotBlank() }.isPresent
    ignoredBuildTypes = setOf("debug", "dev")
    includeSourceContext = false
    includeDependenciesReport = false
    includeNativeSources = false
    uploadNativeSymbols = false
    telemetry = false
    autoInstallation.enabled = false
    tracingInstrumentation.enabled = false
}

apply(from = rootProject.layout.projectDirectory.file("gradle/licences.gradle.kts"))

@Suppress("UNCHECKED_CAST")
val licenceExclusions = extra["licenceExclusions"] as List<String>

aboutLibraries {
    collect {
        configPath = rootProject.layout.projectDirectory.dir("release/licenses")
        includePlatform = false
    }
    library {
        mergePlatformArtifacts = true
        exclusionPatterns.add("net\\.java\\.dev\\.jna:jna".toPattern())
        licenceExclusions.forEach { exclusionPatterns.add(it.toPattern()) }
    }
}

dependencies {
    implementation(project(":core")) { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation("${libs.jna.get()}@aar")
    implementation(project(":screens"))
    debugImplementation(project(":demo"))
    debugImplementation(libs.leakcanary.android)
    "devImplementation"(project(":demo"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.core)
    implementation(libs.argon2kt)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.glance.appwidget)
    implementation(libs.health.connect)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.video)
    implementation(libs.camera.view)
    implementation(libs.media3.transformer)
    implementation(libs.androidx.heifwriter)
    implementation(libs.compose.mp.resources)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.zxing.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.metrics.performance)
    implementation(libs.sentry.android.core)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.play.services.location)
    "devImplementation"(libs.compose.runtime.tracing)
    "devImplementation"(libs.tracing.perfetto)
    "devImplementation"(libs.tracing.perfetto.binary)
    baselineProfile(project(":baselineprofile"))
    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
