package app.fresence.archtest

import org.junit.Assume.assumeTrue
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal data class SourceUnit(val module: String, val set: String, val pkg: String, val name: String, val source: String = "")

internal object Structure {
    private val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
    private val VARIANTS = setOf("debug", "release", "dev", "nodev", "demo", "play", "github")
    private val VAGUE = Regex("""(Common|Types|Helper|Helpers|Utils|Util|Misc)(\.kt)""")
    const val ROOT_CAP = 15
    const val SUB_PACKAGE_CAP = 40

    val ROOTS = mapOf(
        "model" to listOf("app.fresence.model", "app.fresence.protocol", "app.fresence.thumbhash", "fresence"),
        "core" to listOf("app.fresence.client", "app.fresence.devreport", "app.fresence.mls"),
        "design" to listOf("app.fresence.uikit"),
        "media" to listOf("app.fresence.media"),
        "card" to listOf("app.fresence.card"),
        "screens" to listOf("app.fresence.ui"),
        "demo" to listOf("app.fresence.demo"),
        "desktopApp" to listOf("app.fresence.desktop"),
        "desktopRender" to listOf("app.fresence.desktop"),
        "androidApp" to listOf("app.fresence"),
        "webDemo" to listOf("app.fresence.web"),
    )

    // The render module exists only with the private mockup sources.
    private const val OPTIONAL = "desktopRender"

    fun scan(): List<SourceUnit> = ROOTS.keys.filter { it != OPTIONAL || it in moduleNames }.flatMap { module ->
        val units = sourceSets(module).flatMap { set ->
            set.walkTopDown().filter { it.isFile && it.extension == "kt" }.map {
                val source = it.readText()
                SourceUnit(module, set.name, PACKAGE.find(source)?.groupValues?.get(1).orEmpty(), it.name, source)
            }.toList()
        }
        check(units.isNotEmpty()) { "no Kotlin sources in module $module" }
        units
    }

    fun main(units: List<SourceUnit>) = units.filter { it.set == "main" || it.set.endsWith("Main") || it.set in VARIANTS }

    fun outsideModuleRoot(units: List<SourceUnit>, roots: Map<String, List<String>> = ROOTS): List<String> = main(units).filter { u ->
        roots[u.module].orEmpty().none { u.pkg == it || u.pkg.startsWith("$it.") }
    }.map { "${it.module}/${it.name}: package ${it.pkg}" }.distinct()

    fun splitPackages(units: List<SourceUnit>): List<String> = main(units).groupBy { it.pkg }
        .filterValues { files -> files.map { it.module }.distinct().size > 1 }
        .map { (pkg, files) -> "$pkg in ${files.map { it.module }.distinct().sorted()}" }.sorted()

    fun sampleInUi(units: List<SourceUnit>): List<String> = main(units).filter { it.module == "screens" && it.name.startsWith("Sample") }.map { it.name }

    fun vagueNames(units: List<SourceUnit>, known: Set<String>): List<String> =
        main(units).filter { VAGUE.matches(it.name) }.map { "${it.module}:${it.pkg}/${it.name}" }.filter { it !in known }

    fun crowded(units: List<SourceUnit>, rootCap: Map<String, Int>, subCap: Map<String, Int>): List<String> {
        val byPackage = main(units).groupBy { "${it.module}:${it.pkg}" }.mapValues { it.value.size }
        return byPackage.mapNotNull { (key, count) ->
            val module = key.substringBefore(':')
            val pkg = key.substringAfter(':')
            val isRoot = ROOTS[module].orEmpty().any { it == pkg }
            val limit = if (isRoot) rootCap[key] ?: ROOT_CAP else subCap[key] ?: SUB_PACKAGE_CAP
            if (count > limit) "$key: $count files, cap $limit" else null
        }.sorted()
    }
}

internal data class Mockup(val name: String, val firstCommit: LocalDate, val source: String)

internal object StaleMockups {
    const val EXPLORE_DIR = "client/ui/render/src/render/kotlin/app/fresence/desktop/explore"
    const val MAX_AGE_DAYS = 14L
    private const val ARCHIVE_DIR = "openspec/changes/archive/"
    private val TEXT_FILE = Regex("""\.(md|kts?|py|sh|toml|ya?ml|json|txt|html|kt)$""")
    private val WORD = Regex("""\w+""")
    private val TOP_LEVEL = Regex(
        """^(?:@\w+\s+)*(?:(?:internal|public|data|sealed|enum|abstract|open|const|inline|suspend)\s+)*""" +
            """(?:class|object|interface|fun|val|var|typealias)\s+(?:<[^>]+>\s*)?(?:[\w.]+\.)?(\w+)""",
        RegexOption.MULTILINE,
    )

    fun declared(mockup: Mockup): Set<String> = TOP_LEVEL.findAll(mockup.source).map { it.groupValues[1] }.toSet() + mockup.name

    fun stale(mockups: List<Mockup>, outsideTexts: List<String>, today: LocalDate): List<String> {
        val named = outsideTexts.flatMapTo(HashSet()) { text -> WORD.findAll(text).map { it.value }.toList() }
        val words = mockups.associate { it.name to WORD.findAll(it.source).map { word -> word.value }.toSet() }
        val kept = mockups.filter { it.firstCommit > today.minusDays(MAX_AGE_DAYS) || declared(it).any(named::contains) }.map { it.name }.toMutableSet()
        do {
            val used = mockups.filter { it.name !in kept }.filter { mockup ->
                kept.any { other -> declared(mockup).any { it in words.getValue(other) } }
            }.map { it.name }
            kept += used
        } while (used.isNotEmpty())
        return mockups.map { it.name }.filter { it !in kept }.sorted()
    }

    fun firstCommits(log: String): Map<String, LocalDate> {
        val born = HashMap<String, LocalDate>()
        var date = LocalDate.EPOCH
        for (line in log.lineSequence()) {
            val parts = line.split('\t')
            when {
                parts[0] == "C" -> date = LocalDate.parse(parts[1])
                parts[0] == "A" -> born[parts[1]] = date
                parts[0].startsWith("R") -> born[parts[2]] = born.remove(parts[1]) ?: date
            }
        }
        return born
    }

    fun load(repo: File): List<Mockup>? {
        val log = git(repo, "log", "--reverse", "--diff-filter=AR", "-M", "--name-status", "--format=C%x09%cs", "--", "app", "client") ?: return null
        val born = firstCommits(log)
        return File(repo, EXPLORE_DIR).listFiles().orEmpty().filter { it.extension == "kt" }.sortedBy { it.name }.map {
            Mockup(it.nameWithoutExtension, born["$EXPLORE_DIR/${it.name}"] ?: LocalDate.now(), it.readText())
        }
    }

    fun outsideTexts(repo: File): List<String> = git(repo, "ls-files").orEmpty().lines().filter {
        it.isNotEmpty() && TEXT_FILE.containsMatchIn(it) && !it.startsWith(ARCHIVE_DIR) && !it.startsWith("$EXPLORE_DIR/")
    }.mapNotNull { File(repo, it).takeIf(File::isFile)?.readText() }

    private fun git(repo: File, vararg args: String): String? = runCatching {
        val process = ProcessBuilder(listOf("git", "-C", repo.path) + args).redirectErrorStream(false).start()
        val output = process.inputStream.bufferedReader().readText()
        output.takeIf { process.waitFor() == 0 }
    }.getOrNull()
}

class StructureRulesTest {
    private val units = Structure.scan()

    @Test
    fun everyMainFileDeclaresAPackageUnderItsModuleRoot() {
        assertEquals(
            emptyList(),
            Structure.outsideModuleRoot(units).filter {
                it !in OUTSIDE_TODAY
            },
            "a main source file takes a package under the root of its module",
        )
    }

    @Test
    fun noPackageIsSplitAcrossModules() {
        assertEquals(emptyList(), Structure.splitPackages(units).filter { it !in SPLIT_TODAY }, "a package lives in one module")
    }

    @Test
    fun noSampleFileInUiMain() {
        assertEquals(emptyList(), Structure.sampleInUi(units).filter { it !in SAMPLES_TODAY }, "sample data belongs to :demo")
    }

    @Test
    fun noNewVagueFileName() {
        assertEquals(emptyList(), Structure.vagueNames(units, VAGUE_TODAY), "name a file after its content, not Common, Types, Helper or Utils")
    }

    @Test
    fun rootsAndSubPackagesStayWithinTheirCaps() {
        assertEquals(emptyList(), Structure.crowded(units, ROOT_BASELINE, SUB_BASELINE), "split the package by feature or lower the baseline")
    }

    @Test
    fun noExploreMockupOlderThanTwoWeeksStaysWithoutAReference() {
        val notes = System.getProperty("fresence.notes")?.let(::File)
        assumeTrue("no private notes checkout beside this one", notes != null)
        val repo = REPO_ROOT
        val mockups = StaleMockups.load(repo) ?: return
        assertEquals(
            emptyList(),
            StaleMockups.stale(mockups, StaleMockups.outsideTexts(repo) + StaleMockups.outsideTexts(notes!!), LocalDate.now()),
            "archive to unsynced/design/explore-archive/ per .claude/skills/design/mockups.md, or name the scene in the private notes checkout (CLAUDE.local.md) or dev/",
        )
    }

    @Test
    fun theStaleMockupRuleFindsItsFixtures() {
        val today = LocalDate.parse("2026-12-20")
        val old = LocalDate.parse("2026-11-01")
        val mockups = listOf(
            Mockup("OrphanMockups", old, "class OrphanMockups"),
            Mockup("DocumentedMockups", old, "class DocumentedMockups"),
            Mockup("FreshMockups", LocalDate.parse("2026-12-15"), "class FreshMockups { fun draw() = KitPaint() }"),
            Mockup("KitFile", old, "internal fun KitPaint() = Unit\nprivate fun hidden() = Unit"),
            Mockup("LonelyKit", old, "internal fun LonelyPaint() = Unit"),
        )
        assertEquals(listOf("LonelyKit", "OrphanMockups"), StaleMockups.stale(mockups, listOf("see DocumentedMockups in motion.md"), today))
        val log = "C\t2026-11-01\nA\told/Mock.kt\nC\t2026-12-01\nR100\told/Mock.kt\tnew/Mock.kt\nC\t2026-12-02\nA\tnew/Other.kt\n"
        assertEquals(
            mapOf("new/Mock.kt" to LocalDate.parse("2026-11-01"), "new/Other.kt" to LocalDate.parse("2026-12-02")),
            StaleMockups.firstCommits(log),
        )
    }

    @Test
    fun theRulesFindTheirFixtures() {
        val files = listOf(
            SourceUnit("screens", "commonMain", "app.fresence.card.tile", "Foreign.kt"),
            SourceUnit("screens", "commonMain", "app.fresence.ui.room", "SampleRoom.kt"),
            SourceUnit("screens", "commonMain", "app.fresence.ui.room", "Helper.kt"),
            SourceUnit("card", "commonMain", "app.fresence.ui.room", "Other.kt"),
            SourceUnit("screens", "commonTest", "app.fresence.elsewhere", "NotMain.kt"),
        )
        assertEquals(
            listOf("screens/Foreign.kt: package app.fresence.card.tile", "card/Other.kt: package app.fresence.ui.room").sorted(),
            Structure.outsideModuleRoot(files).sorted(),
        )
        assertEquals(listOf("app.fresence.ui.room in [card, screens]"), Structure.splitPackages(files))
        assertEquals(listOf("SampleRoom.kt"), Structure.sampleInUi(files))
        assertEquals(listOf("screens:app.fresence.ui.room/Helper.kt"), Structure.vagueNames(files, emptySet()))
        assertEquals(emptyList(), Structure.vagueNames(files, setOf("screens:app.fresence.ui.room/Helper.kt")))
        val crowd =
            (1..16).map { SourceUnit("screens", "commonMain", "app.fresence.ui", "F$it.kt") } +
                (1..41).map { SourceUnit("screens", "commonMain", "app.fresence.ui.big", "G$it.kt") }
        assertEquals(
            listOf("screens:app.fresence.ui.big: 41 files, cap 40", "screens:app.fresence.ui: 16 files, cap 15"),
            Structure.crowded(crowd, emptyMap(), emptyMap()),
        )
        assertTrue(Structure.crowded(crowd, mapOf("screens:app.fresence.ui" to 16), mapOf("screens:app.fresence.ui.big" to 41)).isEmpty())
    }

    private companion object {
        val OUTSIDE_TODAY = setOf("model/AeadSizes.kt: package app.fresence.client.crypto")
        val SPLIT_TODAY = setOf("app.fresence.client.crypto in [core, model]")
        val SAMPLES_TODAY = setOf(
            "SampleElements.kt", "SampleCast.kt", "SampleFiles.kt", "SampleImages.kt", "SampleMediaFile.kt", "SampleModel.kt",
            "SampleStickers.kt", "SampleWidgets.kt", "SampleFiles.jvmAndAndroid.kt", "SampleFiles.wasmJs.kt",
        )
        val VAGUE_TODAY = setOf("model:app.fresence.protocol/Types.kt", "design:app.fresence.uikit/Common.kt", "desktopApp:app.fresence.desktop/Helper.kt")
        val ROOT_BASELINE = mapOf(
            "androidApp:app.fresence" to 20,
            "desktopApp:app.fresence.desktop" to 43,
            "media:app.fresence.media" to 19,
            "model:app.fresence.model" to 38,
            "design:app.fresence.uikit" to 35,
        )
        val SUB_BASELINE = mapOf("card:app.fresence.card.tile" to 74, "screens:app.fresence.ui.editor" to 50)
    }
}
