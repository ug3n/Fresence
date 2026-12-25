import java.time.LocalDate

plugins {
    id("fresence.jvm-library")
}

kotlin {
    jvmToolchain(17)
}

// Every module dir relative to client/, the one list the source walks read (UiModules.kt).
val moduleDirs = rootProject.subprojects.associate { it.name to it.projectDir.relativeTo(rootDir).invariantSeparatorsPath } +
    ("build-logic" to "build-logic")

tasks.withType<Test>().configureEach {
    systemProperty("fresence.modules", moduleDirs.entries.joinToString(";") { "${it.key}=${it.value}" })
    moduleDirs.forEach { (module, dir) ->
        val sources = fileTree(rootDir.resolve("$dir/src")) { include("**/*.kt") }
        inputs.files(sources).withPropertyName("sources-$module").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.files(
        rootProject.layout.projectDirectory.dir("..").asFileTree.matching {
            include("dev/**", "tools/**", ".claude/**", "client/ui/render/src/**", "**/*.kts")
            exclude("**/build/**", "**/node_modules/**", ".claude/worktrees/**", "unsynced/**")
        },
    ).withPropertyName("mockup-references").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        rootProject.layout.projectDirectory.asFileTree.matching {
            include("**/detekt-baseline.xml", "engine/model/src/**/*.kt", "apps/web/src/**/*.kt")
        },
    ).withPropertyName("baselined-functions").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("today", LocalDate.now().toString())
    maxHeapSize = "2g"
    testLogging.showStandardStreams = true
}

dependencies {
    testImplementation(libs.konsist)
    testImplementation(libs.kotlin.test.junit)
}
