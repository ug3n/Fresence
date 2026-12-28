import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.FileTreeElement
import org.gradle.api.specs.Spec
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import org.gradle.process.CommandLineArgumentProvider
import java.io.File

class TestPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val sameZoneOnEveryMachine = "Etc/GMT-6"
        val shortLivedJvmArgs = listOf("-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1")
        // Skia frees its native memory only after a GC collects the Java wrapper, and glibc keeps the freed pages until a trim:
        // the tight free ratios make full collections frequent and give the idle heap back.
        val smallFootprintJvmArgs = listOf(
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:-ShrinkHeapInSteps",
            "-XX:TrimNativeHeapInterval=5000",
        )
        // A hung case is stopped by the :watchdog agent; this only bounds a whole task, which runs past 20 min under a neighbour build.
        val testTaskTimeout = java.time.Duration.ofMinutes(40)

        val testScratch = gradle.sharedServices.registerIfAbsent("testScratch", TestScratch::class.java) {}
        val testWatchdog = configurations.create("testWatchdog") {
            isCanBeConsumed = false
            isTransitive = false
        }
        if (name != "watchdog") dependencies.add(testWatchdog.name, dependencies.project(mapOf("path" to ":watchdog")))
        val testWatchdogJar = files(testWatchdog)
        fun testFilterProperty(name: String) = providers.systemProperty("fresence.$name").orElse(providers.gradleProperty(name))
        val testCaseTimeoutSeconds = testFilterProperty("testCaseTimeoutSeconds").orElse("300")
        val chaosSeeds = testFilterProperty("chaosSeeds")
        val keptClasses = testFilterProperty("slowTestsKeep").orElse("").map { it.split(',').toSet() }

        fun listedText(file: String) = providers.fileContents(layout.projectDirectory.file(file)).asText.orElse("")
        fun listedTests(file: String, touchedKeeps: Boolean) = listedText(file).zip(keptClasses) { text, kept ->
            text.lines()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") && (!touchedKeeps || it.substringBefore('.') !in kept) }
                .flatMap { if ('.' in it) listOf("*.$it") else listOf("*.$it", "*.$it$*") }
        }

        val skippedSlowTests = testFilterProperty("slowTests").orElse("")
            .zip(listedTests("slow-tests.txt", touchedKeeps = true)) { mode, tests -> if (mode == "skip") tests else emptyList() }
        val nightlyMode = testFilterProperty("nightlyTests").orElse("")
        val nightlyList = listedTests("nightly-tests.txt", touchedKeeps = false)
        val nightlyTests = nightlyMode.zip(nightlyList) { mode, tests -> if (mode == "skip" || mode == "only") tests else emptyList() }

        val impactLog = providers.gradleProperty("impactLog")
        val testShard = testFilterProperty("testShard")
        val testShardTasks = providers.gradleProperty("testShardTasks").orElse(":screens:jvmTest").get().split(',')
        val shardWeights = layout.projectDirectory.file("test-weights.tsv")
        val shardMethods = layout.projectDirectory.file("test-weights.methods.tsv")
        val shardScript = rootProject.layout.projectDirectory.file("../tools/test/test_shard.py")

        fun testClassNames(test: Test) = test.testClassesDirs.files.filter { it.isDirectory }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "class" }
                .map { it.relativeTo(dir).path.removeSuffix(".class").replace('/', '.').substringBefore('$') }.toList()
        }.distinct()

        fun shardScriptLines(args: List<String>, input: List<String>): List<String> {
            val process = ProcessBuilder(listOf("python3", "-I", shardScript.asFile.path) + args)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start()
            process.outputStream.bufferedWriter().use { it.write(input.joinToString("\n")) }
            val lines = process.inputStream.bufferedReader().readLines().filter { it.isNotBlank() }
            check(process.waitFor() == 0) { "test_shard.py ${args.first()} failed" }
            return lines
        }

        // Gradle runs the classes of a Test task in the order it scans them, so each class that failed lately gets a directory of its
        // own class files in front of the real ones and its original files are left out of the scan.
        val stagingRoot = layout.buildDirectory.dir("test-first")
        val fileCollections = objects

        fun scanFailedClassesFirst(test: Test) {
            val dirs = test.testClassesDirs.files.filter { it.isDirectory }
            val first = shardScriptLines(listOf("order", shardWeights.asFile.path, test.path), testClassNames(test))
            if (first.isEmpty()) return
            val staging = stagingRoot.get().asFile.resolve(test.name)
            staging.deleteRecursively()
            val originals = mutableSetOf<String>()
            val stagedDirs = first.mapIndexed { i, name ->
                val root = File(staging, "%03d".format(i))
                dirs.forEach { dir ->
                    val classFile = File(dir, name.replace('.', '/') + ".class")
                    val simple = classFile.name.removeSuffix(".class")
                    classFile.parentFile?.listFiles { f -> f.name == classFile.name || (f.name.startsWith("$simple$") && f.extension == "class") }
                        ?.forEach {
                            val copy = File(root, it.relativeTo(dir).path)
                            copy.parentFile.mkdirs()
                            it.copyTo(copy)
                            originals += it.path
                        }
                }
                root
            }
            test.exclude(Spec<FileTreeElement> { it.file.path in originals })
            test.testClassesDirs = fileCollections.fileCollection().from(stagedDirs, test.testClassesDirs)
            test.logger.lifecycle("test_first ${test.path}: ${first.size} classes that failed lately are scanned first")
        }

        val appDir = rootProject.layout.projectDirectory
        val repoDir = appDir.dir("..")
        fun appFiles(vararg patterns: String) = fileTree(appDir) {
            include(*patterns)
            exclude("build-logic/**", "**/build/**")
        }
        fun repoFiles(vararg patterns: String) = fileTree(repoDir) {
            include(*patterns)
            exclude("**/build/**")
        }
        val notes = notesCheckout()
        fun notesFiles(vararg patterns: String) = notes?.let { fileTree(it) { include(*patterns) } }
        val notesArgument = notes?.takeIf { name == "architecture" || name == "desktopApp" }?.let(::NotesArgument)
        val uiSourceScans = listOf(
            appFiles("ui/screens/src/**", "ui/design/src/**", "ui/card/src/**", "release/licenses/**"),
            appFiles("apps/android/src/main/res/**", "apps/desktop/src/snapshot/**", "apps/desktop/src/test/**"),
        )
        val uiCardScans = listOf(appFiles("ui/screens/src/**", "ui/design/src/**", "ui/card/src/**", "engine/model/src/**", "ui/media/src/**"))
        fun readsOutsideTheClasspath(task: String) = when {
            name == "screens" && (task == "jvmTest" || task == "jvmTestGuards") -> uiSourceScans + uiCardScans
            name == "screens" && task == "jvmTestCard" -> uiCardScans
            name == "screens" -> emptyList()
            name == "architecture" -> listOfNotNull(
                appFiles("**/src/**", "apps/web/*", "**/detekt-baseline.xml", "flaky-quarantine.txt", "ui/screens/test-weights.tsv"),
                repoFiles("protocol/protobuf/proto/**"),
                notesFiles("**"),
            )
            name == "core" -> listOf(
                appFiles("engine/core/src/**", "engine/model/src/**", "engine/demo/src/commonMain/**"),
                repoFiles("protocol/protobuf/proto/**", "protocol/tests/testdata/**", "protocol/tests/cases/**", "server/**"),
            )
            name == "desktopApp" -> listOfNotNull(
                appFiles("apps/desktop/src/**", "ui/design/src/commonMain/composeResources/font/**"),
                repoFiles("protocol/tests/cases/scene/**"),
                notesFiles("checks/tile-looks.md"),
            )
            name == "androidApp" -> listOf(appFiles("apps/android/src/**", "ui/screens/src/androidMain/**"))
            name == "card" -> listOf(appFiles("ui/card/src/**", "ui/design/src/commonMain/composeResources/font/**"))
            name == "media" -> listOf(appFiles("ui/media/src/**", "ui/card/src/**", "ui/screens/src/**"))
            name == "model" -> listOf(repoFiles("protocol/json/schema/**", "protocol/protobuf/proto/**", "protocol/tests/cases/**"))
            name == "demo" -> listOf(repoFiles("protocol/tests/cases/**"))
            else -> emptyList()
        }

        tasks.withType<Test>().configureEach {
            notesArgument?.let(jvmArgumentProviders::add)
            if (!name.startsWith("render")) {
                readsOutsideTheClasspath(name).forEachIndexed { i, tree ->
                    inputs.files(tree).withPropertyName("repoReads$i").withPathSensitivity(PathSensitivity.RELATIVE)
                }
                inputs.property("skippedSlowTests", skippedSlowTests)
                inputs.property("nightlyMode", nightlyMode)
                inputs.property("nightlyTests", nightlyTests)
                val recordTileFit = providers.environmentVariable("FRESENCE_RECORD_TILEFIT").orElse("")
                inputs.property("recordTileFit", recordTileFit)
                // A recording writes goldens into the source tree, which a result restored from the cache or kept up to date never does.
                outputs.upToDateWhen { recordTileFit.get() != "1" }
                outputs.doNotCacheIf("a tilefit recording writes goldens") { recordTileFit.get() == "1" }
                doFirst {
                    // The configuration cache keeps the environment the test JVM got when the entry was stored.
                    if (recordTileFit.get() == "1") (this as Test).environment("FRESENCE_RECORD_TILEFIT", "1")
                    val filter = (this as Test).filter
                    skippedSlowTests.get().forEach { filter.excludeTestsMatching(it) }
                    val mode = nightlyMode.get()
                    val nightly = nightlyTests.get()
                    if (mode == "skip" && nightly.isNotEmpty()) {
                        nightly.forEach { filter.excludeTestsMatching(it) }
                        filter.isFailOnNoMatchingTests = false
                    }
                    if (mode == "only") {
                        filter.isFailOnNoMatchingTests = false
                        (nightly.ifEmpty { listOf("no.such.NightlyClass") }).forEach { filter.includeTestsMatching(it) }
                    }
                }
                if (path in testShardTasks) {
                    inputs.property("testShard", testShard.orElse(""))
                    inputs.files(testShard.map { listOf(shardWeights, shardMethods) }.orElse(emptyList()))
                        .withPropertyName("testShardWeights").optional().withPathSensitivity(PathSensitivity.NONE)
                    doFirst {
                        val shard = testShard.orNull ?: return@doFirst
                        require(
                            Regex("""[1-9]\d*/[1-9]\d*(:[1-9]\d*(,[1-9]\d*)*)?""").matches(shard) &&
                                shard.substringBefore('/').toInt() <= shard.substringAfter('/').substringBefore(':').toInt(),
                        ) {
                            "testShard=$shard is not i/n or i/n:<share>,... with 1 <= i <= n"
                        }
                        val classes = testClassNames(this as Test)
                        val mine = shardScriptLines(listOf("assign", shardWeights.asFile.path, shard), classes)
                        logger.lifecycle("test_shard $path $shard: ${mine.size} of ${classes.size} classes")
                        filter.isFailOnNoMatchingTests = false
                        mine.forEach {
                            if (it.startsWith("!")) {
                                filter.excludeTestsMatching(it.substring(1))
                            } else {
                                filter.includeTestsMatching(it)
                                filter.includeTestsMatching("$it$*")
                            }
                        }
                        if (mine.none { !it.startsWith("!") }) filter.includeTestsMatching("no.such.ShardClass")
                    }
                }
                doFirst {
                    runCatching { scanFailedClassesFirst(this as Test) }
                        .onFailure { logger.warn("test_first_skipped ${this.path}: ${it.message}") }
                }
                jvmArgs(shortLivedJvmArgs + smallFootprintJvmArgs)
                environment("MALLOC_ARENA_MAX", "2")
                if (path == ":core:test") {
                    impactLog.orNull?.let { dir ->
                        forkEvery = 1
                        jvmArgs("-Xlog:class+load=info:file=$dir/load-%p.log")
                    }
                }
                timeout.set(testTaskTimeout)
                inputs.files(testWatchdogJar).withPropertyName("testWatchdog").withNormalizer(org.gradle.api.tasks.ClasspathNormalizer::class.java)
                usesService(testScratch)
                jvmArgumentProviders.add(CommandLineArgumentProvider { testScratch.get().jvmArgs() })
                jvmArgumentProviders.add(CommandLineArgumentProvider { testWatchdogJar.files.map { "-javaagent:${it.absolutePath}" } })
                systemProperty("user.timezone", sameZoneOnEveryMachine)
                systemProperty("fresence.test.timeout.seconds", testCaseTimeoutSeconds.get())
                chaosSeeds.orNull?.let { systemProperty("fresence.chaos.seeds", it) }
            }
            testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
