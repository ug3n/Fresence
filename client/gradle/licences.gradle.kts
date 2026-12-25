import groovy.json.JsonSlurper
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import javax.xml.parsers.DocumentBuilderFactory

// One component published as sibling modules sharing a POM name: AboutLibraries 15.3.0 merges only platform variants
// of one KMP publication. Key is the surviving "group:artifact", value the full-match regexes of the dropped ones.
val licenceFamilies = mapOf(
    "com.materialkolor.palette:core" to listOf("com\\.materialkolor\\.palette:(androidx-palette|loader)"),
    "com.materialkolor:material-kolor-core" to listOf("com\\.materialkolor:(material-kolor-(material3|palette)|material-color-utilities)"),
    "io.github.alexzhirkevich:qrose" to listOf("io\\.github\\.alexzhirkevich:qrose-.*"),
    "io.sentry:sentry" to listOf("io\\.sentry:sentry-android-core"),
    "org.jetbrains.compose.desktop:desktop" to listOf("org\\.jetbrains\\.compose\\.desktop:desktop-jvm-.*"),
)

extra["licenceExclusions"] = licenceFamilies.values.flatten()

val android = pluginManager.hasPlugin("com.android.application")
val exportName = if (android) "exportLibraryDefinitionsGithubRelease" else "exportLibraryDefinitions"
val classpathName = when {
    android -> "githubReleaseRuntimeClasspath"
    pluginManager.hasPlugin("org.jetbrains.kotlin.multiplatform") -> "wasmJsRuntimeClasspath"
    else -> "runtimeClasspath"
}

fun pomLicences(project: Project, id: ModuleComponentIdentifier): Set<String> {
    val pom = project.dependencies.createArtifactResolutionQuery()
        .forComponents(id)
        .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
        .execute().resolvedComponents.flatMap { it.getArtifacts(MavenPomArtifact::class.java) }
        .filterIsInstance<org.gradle.api.artifacts.result.ResolvedArtifactResult>().single().file
    val licences = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom).getElementsByTagName("license")
    return (0 until licences.length).map { licences.item(it).textContent.trim().replace(Regex("\\s+"), " ") }.toSet()
}

val checkLicenceFamilies by tasks.registering {
    group = "verification"
    description = "Each dropped sibling family keeps exactly one survivor on the licences screen, with the licences of the dropped POMs."
    dependsOn(provider { tasks.named(exportName) })
    notCompatibleWithConfigurationCache("resolves POMs of the runtime classpath")
    doLast {
        val exported = tasks.getByName(exportName).outputs.files.asFileTree.matching { include("**/aboutlibraries.json") }.singleFile
        val rowsOfExport = (JsonSlurper().parse(exported) as Map<*, *>)["libraries"] as List<*>
        val shown = rowsOfExport.map { it as Map<*, *> }.associate { it["uniqueId"] as String to it["name"] as String }
        val onClasspath = configurations.getByName(classpathName).incoming.resolutionResult.allComponents
            .mapNotNull { it.id as? ModuleComponentIdentifier }.associateBy { "${it.group}:${it.module}" }
        val failures = mutableListOf<String>()
        for ((survivor, dropped) in licenceFamilies) {
            val patterns = dropped.map { it.toRegex() }
            val members = onClasspath.keys.filter { it == survivor || patterns.any { p -> p.matches(it) } }
            if (members.isEmpty()) continue
            val rows = shown.filter { (id, name) -> id == survivor || patterns.any { it.matches(id) } || name == shown[survivor] }.keys.toList()
            if (rows != listOf(survivor)) failures += "$survivor: licences screen rows $rows, want exactly the survivor"
            val kept = onClasspath[survivor]
            if (kept == null) {
                failures += "$survivor: not on the classpath, the dropped $members leave no row"
                continue
            }
            val want = pomLicences(project, kept)
            (members - survivor).forEach { member ->
                val got = pomLicences(project, onClasspath.getValue(member))
                if (got != want) failures += "$member: licences $got differ from $survivor $want"
            }
        }
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }
}

tasks.named("check") { dependsOn(checkLicenceFamilies) }
