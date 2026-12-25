plugins {
    id("fresence.jvm-library")
    id("fresence.compose")
}

val desktopJava: JavaLanguageVersion = JavaLanguageVersion.of(25)

kotlin {
    jvmToolchain { languageVersion = desktopJava }
    // The dir name keeps it out of detekt (BasePlugin mainSourceSets) and the main-source rules of :architecture (TOOLING_SOURCE_SETS).
    sourceSets.getByName("main").kotlin.setSrcDirs(listOf("src/render/kotlin"))
    sourceSets.getByName("main").kotlin.srcDir("../../ui/media/src/fakes/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../apps/desktop/src/audit/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../ui/screens/src/caseFixtures/kotlin")
    // Recorded back gestures (back-gestures/), one copy for the :screens replay tests and BackSwipeMockups.
    sourceSets.getByName("main").resources.srcDir("../../ui/screens/src/jvmTest/resources")
    providers.gradleProperty("skipExplore").orNull?.split(',')?.let { files ->
        sourceSets.getByName("main").kotlin.exclude(files.map { "**/explore/$it" })
    }
}

dependencies {
    implementation(project(":desktopApp"))
    implementation(project(":core"))
    implementation(project(":screens"))
    implementation(project(":demo"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.mp.resources)
    implementation(libs.coil.compose)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.material.kolor.material3)
    implementation(libs.quickjs.kt)
    implementation(libs.kotlin.test.junit)
    implementation(libs.kotlinx.coroutines.test)
    runtimeOnly("${libs.ffmpeg.get()}:$javacppPlatform")
    runtimeOnly("${libs.javacpp.get()}:$javacppPlatform")
}

// ShellCompareScenes encodes scenes with ApiScenes of :desktopApp and freezes their time with the player of :card.
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin") {
    friendPaths.from(
        configurations.compileClasspath.map { classpath -> classpath.filter { it.name.startsWith("card") || it.name.startsWith("desktopApp") } },
    )
}

val exploreDir = rootProject.layout.projectDirectory.dir("../unsynced/app/explore")
val explore = sourceSets.main.get()

tasks.register<Test>("renderExplore") {
    description = "Renders the explore mockups and tile audit sheets into unsynced/app/explore, they have no approved images and stay off the board"
    group = "verification"
    testClassesDirs = explore.output.classesDirs
    classpath = explore.runtimeClasspath
    outputs.upToDateWhen { false }
    maxHeapSize = "2g"
    maxParallelForks = providers.gradleProperty("testForks").get().toInt()
    useJUnit()
    val mainCheckout = providers.exec {
        commandLine("git", "rev-parse", "--path-format=absolute", "--git-common-dir")
    }.standardOutput.asText.get().trim().let { File(it).parentFile }
    systemProperty("render.dir", exploreDir.asFile.absolutePath)
    systemProperty("render.unsynced", mainCheckout.resolve("unsynced").absolutePath)
    systemProperty("render.video", providers.gradleProperty("renderVideo").orElse("true").get())
    jvmArgs("-Duser.language=en", "-Duser.country=US")
    filter.includeTestsMatching("app.fresence.desktop.explore.*")
}
