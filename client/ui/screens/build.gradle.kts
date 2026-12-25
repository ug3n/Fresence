import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

plugins {
    id("fresence.android-library")
    id("fresence.compose")
    alias(libs.plugins.android.lint)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(25)

    android {
        namespace = "app.fresence.ui"
        androidResources.enable = true
    }

    sourceSets {
        all { languageSettings.optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi") }
        getByName("jvmAndAndroidMain").dependencies {
            api(libs.sentry)
        }
        commonMain.dependencies {
            api(project(":model"))
            api(project(":card"))
            api(libs.compose.mp.runtime)
            api(libs.compose.mp.foundation)
            api(libs.compose.mp.ui)
            api(libs.compose.mp.material3)
            implementation(libs.compose.mp.resources)
            implementation(libs.navigationevent.compose)
            api(libs.navigation3.runtime)
            api(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.viewmodel.navigation3)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.datetime)
            implementation(libs.qrose)
            implementation(libs.coil.compose)
            implementation(libs.material.kolor.material3)
            implementation(libs.material.kolor.palette)
            implementation(libs.aboutlibraries.compose.m3)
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
            kotlin.srcDir("../../ui/media/src/fakes/kotlin")
            kotlin.srcDir("src/caseFixtures/kotlin")
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.mp.ui.test)
            implementation(project(":demo"))
        }
    }
}

lint {
    baseline = file("lint-baseline.xml")
}

val wholeJvmTest = tasks.named<Test>("jvmTest")

abstract class UiTestSlot : BuildService<BuildServiceParameters.None>

val uiTestSlot = gradle.sharedServices.registerIfAbsent("uiTestSlot", UiTestSlot::class) { maxParallelUsages = 1 }

fun Test.configureUiTests() {
    usesService(uiTestSlot)
    maxParallelForks = providers.gradleProperty("testForks").get().toInt()
    maxHeapSize = "1536m"
    inputs.dir(rootProject.layout.projectDirectory.dir("../protocol/tests/cases")).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperties(providers.systemPropertiesPrefixedBy("twitchy.").get())
    providers.gradleProperty("impactLog").orNull?.let { dir ->
        forkEvery = 1
        jvmArgs("-Xlog:class+load=info:file=$dir/load-%p.log")
    }
}

wholeJvmTest.configure { configureUiTests() }

val sourceScanningGuards = listOf(
    "app.fresence.ui.app.ViewerEntryParityTest",
    "app.fresence.ui.app.NoNetworkInUiTest",
    "app.fresence.ui.app.RingOverFillGuardTest",
    "app.fresence.ui.app.KeyboardRulesTest",
    "app.fresence.ui.app.DesktopPointerRulesTest",
    "app.fresence.ui.app.TranslationsTest",
    "app.fresence.ui.app.ShellClockGuardTest",
    "app.fresence.ui.app.TwitchyScreensTest",
    "app.fresence.ui.app.ComposeReportRatchetsTest",
    "app.fresence.ui.settings.LicensesTest",
).flatMap { listOf(it, "$it$*") }

val jvmTestPartPatterns = linkedMapOf(
    "Card" to listOf("app.fresence.card.*"),
    "Editor" to listOf(
        "app.fresence.ui.editor.*",
        "app.fresence.ui.rooms.*",
        "app.fresence.ui.security.*",
        "app.fresence.ui.season.*",
        "app.fresence.ui.feedback.*",
    ),
    "Room" to listOf("app.fresence.ui.room.*"),
    "Guards" to sourceScanningGuards,
)

val jvmTestParts = (jvmTestPartPatterns.keys + "Rest").map { part ->
    tasks.register<Test>("jvmTest$part") {
        group = "verification"
        description = "The $part part of :screens:jvmTest"
        testClassesDirs = wholeJvmTest.get().testClassesDirs
        classpath = wholeJvmTest.get().classpath
        configureUiTests()
        filter.isFailOnNoMatchingTests = false
        val own = jvmTestPartPatterns[part]
        if (own != null) {
            own.forEach { filter.includeTestsMatching(it) }
        } else {
            jvmTestPartPatterns.values.flatten().forEach { filter.excludeTestsMatching(it) }
        }
    }
}

tasks.register("jvmTestParts") {
    group = "verification"
    description = "Every part of :screens:jvmTest, each cached on its own"
    dependsOn(jvmTestParts)
}

compose.resources {
    packageOfResClass = "app.fresence.ui.resources"
    publicResClass = true
}

composeCompiler {
    if (providers.gradleProperty("composeReports").orNull?.toBoolean() == true) {
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}
