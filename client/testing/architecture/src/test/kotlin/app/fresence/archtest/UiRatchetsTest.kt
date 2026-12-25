package app.fresence.archtest

import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UiRatchetsTest {
    private val roots = listOf("commonMain", "jvmMain", "androidMain", "jvmAndAndroidMain", "wasmJsMain").flatMap { inUiModules("src/$it/kotlin") }

    private val sources get() = ktFiles(*roots.toTypedArray())

    @Test
    fun serviceCompositionLocalsDoNotGrow() {
        val definition = Regex("""val (Local\w+)\s*=\s*(?:static)?[cC]ompositionLocalOf""")
        val services = sources.flatMap { file -> definition.findAll(file.readText()).map { it.groupValues[1] } }.filter { it !in AMBIENT_LOCALS }
        assertTrue(
            services.size <= SERVICE_LOCALS,
            "service CompositionLocals: ${services.size}, ceiling $SERVICE_LOCALS; pass services as parameters or holder members: $services",
        )
    }

    @Test
    fun collectAsStateDoesNotGrow() {
        val count = sources.sumOf { Regex("""\.collectAsState\(""").findAll(it.readText()).count() }
        assertTrue(count <= COLLECT_AS_STATE, "collectAsState calls: $count, ceiling $COLLECT_AS_STATE; use collectAsStateWithLifecycle on Android")
    }

    @Test
    fun clickableOutsidePressableDoesNotGrow() {
        val count = occurrences(Regex("""\bclickable\("""), sources.filter { it.name != "Pressable.kt" })
        assertTrue(count <= CLICKABLE, "clickable( calls: $count, ceiling $CLICKABLE; use Pressable or Modifier.pressable from :design")
    }

    @Test
    fun colorLiteralsOutsideTheThemeDoNotGrow() {
        val count = occurrences(Regex("""\bColor\(0x"""), outsideTheme)
        assertTrue(count <= COLOR_LITERALS, "Color(0x literals: $count, ceiling $COLOR_LITERALS; take the colour from the theme or a scheme role")
    }

    @Test
    fun whiteAndBlackOutsideTheThemeDoNotGrow() {
        val count = occurrences(Regex("""\bColor\.(White|Black)\b"""), outsideTheme)
        assertTrue(count <= WHITE_OR_BLACK, "Color.White and Color.Black: $count, ceiling $WHITE_OR_BLACK; take the colour from the theme or a scheme role")
    }

    @Test
    fun rawPointerInputDoesNotGrow() {
        val count = occurrences(Regex("""\bpointerInput\("""), sources.filter { it.name != "Gesture.kt" })
        assertTrue(count <= POINTER_INPUT, "pointerInput( calls: $count, ceiling $POINTER_INPUT; go through a gesture owner in :design")
    }

    @Test
    fun detektBaselinesDoNotGrow() {
        val counts = DETEKT_BASELINES.keys.associateWith { module ->
            Regex("<ID>").findAll(File(moduleDir(module), "detekt-baseline.xml").readText()).count()
        }
        val over = counts.filter { (module, count) -> count > DETEKT_BASELINES.getValue(module) }
        assertTrue(over.isEmpty(), "detekt baseline entries over the ceiling $DETEKT_BASELINES: $counts; fix the finding instead of baselining it")
    }

    @Test
    fun detektBaselinesCoverEveryModuleWithOne() {
        val modules = moduleNames.filter { File(moduleDir(it), "detekt-baseline.xml").exists() }.toSet()
        assertEquals(DETEKT_BASELINES.keys, modules, "a module with a detekt baseline needs a ceiling in DETEKT_BASELINES")
    }

    @Test
    fun baselinedFunctionsStayAtTheirCeiling() {
        val problems = DETEKT_BASELINES.keys.flatMap { module ->
            val sources = ktFiles(File(moduleDir(module), "src")).groupBy({ it.name }, { it.readText() })
            ceilingProblems(module, File(moduleDir(module), "detekt-baseline.xml").readText(), sources, FUNCTION_CEILINGS[module].orEmpty())
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aFunctionOffItsCeilingIsAProblem() {
        val baseline = """
            <ID>LongMethod:A.kt:@Composable private fun Page</ID>
            <ID>CyclomaticComplexMethod:A.kt:Holder${'$'}fun &lt;T> List&lt;T>.pick: Map&lt;String, T>?</ID>
            <ID>LongParameterList:A.kt:Holder</ID>
            <ID>MaxLineLength:A.kt:fun other</ID>
        """.trimIndent()
        val source = """
            class Holder(val a: Int, val b: Int) {
                fun <T> List<T>.pick(key: String): Map<String, T>? = null
            }

            @Composable
            private fun Page(state: State) {
                LaunchedEffect(state) { load() }
            }
        """.trimIndent()
        fun problems(ceilings: String) = ceilingProblems("ui", baseline, mapOf("A.kt" to listOf(source)), ceilings)
        val exact = "A.kt Page 3/1/1\nA.kt Holder.List.pick 1/0/1\nA.kt Holder 1/0/2"
        assertEquals(emptyList(), problems(exact))
        val off = problems("A.kt Page 2/1/1\nA.kt Holder.List.pick 4/0/1\nA.kt Gone 9/0/0")
        assertEquals(
            listOf(
                "ui/A.kt Gone: a ceiling without a detekt baseline entry, delete its line in FUNCTION_CEILINGS",
                "ui/A.kt Holder: baselined with no ceiling, it is 1/0/2; fix the finding instead of baselining it",
                "ui/A.kt Holder.List.pick: lines 1, ceiling 4; lower its line in FUNCTION_CEILINGS to 1/0/1",
                "ui/A.kt Page: lines 3, ceiling 2; move the logic to a state owner, not into a helper composable",
            ),
            off,
        )
        val renamed = ceilingProblems("ui", baseline, mapOf("A.kt" to listOf("fun unrelated() = 1")), exact)
        assertEquals(3, renamed.count { "names no function" in it }, renamed.toString())
        val gone = "A.kt Page -\nA.kt Holder.List.pick -\nA.kt Holder -"
        assertEquals(emptyList(), ceilingProblems("ui", baseline, emptyMap(), gone))
    }

    @Test
    fun aComposableHoldsAtMostFiveEffects() {
        val found = mainSources.flatMap { file ->
            effectCounts("${moduleOf(file)}/${file.name}", file.readText()).toList()
        }
        val problems = effectProblems(found.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }, EFFECTS_TODAY)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aSixthEffectAndAStalePinAreProblems() {
        val six = "@Composable\nfun Page() {\n" + "    LaunchedEffect(Unit) { return@LaunchedEffect }\n".repeat(4) +
            "    DisposableEffect(Unit) { onDispose { } }\n    SideEffect { }\n}\n"
        val counts = effectCounts("ui/A.kt", six)
        assertEquals(mapOf("ui/A.kt Page" to 6), counts)
        assertEquals(
            listOf("ui/A.kt Page: 6 effects, ceiling 5; move the logic to a state owner, not into a helper composable"),
            effectProblems(counts, emptyMap()),
        )
        assertEquals(emptyList(), effectProblems(counts, mapOf("ui/A.kt Page" to 6)))
        assertTrue("lower its pin" in effectProblems(counts, mapOf("ui/A.kt Page" to 7)).single())
        assertTrue("delete its pin" in effectProblems(mapOf("ui/A.kt Page" to 5), mapOf("ui/A.kt Page" to 6)).single())
    }

    @Test
    fun suppressionsDoNotGrow() {
        val count = occurrences(Regex("""@(file:)?Suppress\b"""), clientMainSources)
        assertTrue(count <= SUPPRESSIONS, "@Suppress: $count, ceiling $SUPPRESSIONS; fix the finding instead of silencing it")
    }

    @Test
    fun quarantineLinesDoNotGrow() {
        val count = quarantineLines().size
        assertTrue(count <= QUARANTINE_LINES, "flaky-quarantine.txt lines: $count, ceiling $QUARANTINE_LINES; diagnose the test instead of quarantining it")
    }

    private fun quarantineLines() = File(CLIENT_ROOT, "flaky-quarantine.txt").readLines()
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }

    @Test
    fun quarantineLinesNameAnIssueAndAnExpiryDateInTheFuture() {
        val lines = quarantineLines()
        val tail = Regex("""\(#\d+, until (\d{4}-\d{2}-\d{2})\)$""")
        val today = LocalDate.now()
        val problems = lines.mapNotNull { line ->
            val until = tail.find(line)?.groupValues?.get(1)?.let(LocalDate::parse)
            when {
                until == null -> "no '(#issue, until yyyy-mm-dd)' at the end: ${line.substringBefore(" # ")}"
                until.isBefore(today) -> "expired on $until: ${line.substringBefore(" # ")}"
                else -> null
            }
        }
        assertEquals(emptyList(), problems, "diagnose the test and drop the line, or move the date with the new finding in the issue")
    }

    @Test
    fun wallClockWaitUntilDoesNotGrow() {
        val count = occurrences(Regex("""\bwaitUntil\("""), appSources.filter { it.invariantSeparatorsPath.contains("/src/") })
        assertTrue(count <= WAIT_UNTIL, "wall-clock waitUntil calls: $count, ceiling $WAIT_UNTIL; advance the test clock or await a signal")
    }

    @Test
    fun frameWaitsInSourcesDoNotGrow() {
        val count = occurrences(Regex("""\b(withFrameNanos\b|delay\()"""), sources)
        assertTrue(count <= FRAME_WAITS, "withFrameNanos and delay calls: $count, ceiling $FRAME_WAITS; drive the wait from a signal or an animation spec")
    }

    @Test
    fun filesOverTheLineLimitDoNotGrow() {
        val large = clientMainSources.filter { it.useLines { lines -> lines.count() } > LARGE_FILE_LINES }.map { it.name }
        assertTrue(large.size <= LARGE_FILES, "files over $LARGE_FILE_LINES lines: ${large.size}, ceiling $LARGE_FILES; split by part: $large")
    }

    @Test
    fun slowestTestClassDoesNotGrow() {
        val times = declaredClassSeconds()
        val slowest = times.maxBy { it.value }
        val message = "slowest test class ${slowest.key}: ${slowest.value.toInt()} s in test-weights.tsv, ceiling $SLOWEST_CLASS_SECONDS s; the target is 30 s"
        assertTrue(slowest.value <= SLOWEST_CLASS_SECONDS, message)
    }

    @Test
    fun uiTestTimeDoesNotGrow() {
        val times = declaredClassSeconds()
        val total = times.values.sum()
        val message = "test-weights.tsv: ${total.toInt()} s over ${times.size} classes, ceiling $UI_TEST_SECONDS s; the target is a third of it"
        assertTrue(total <= UI_TEST_SECONDS, message)
    }

    @Test
    fun aCeilingCounterSeesEveryCallInAFile() {
        val file = File.createTempFile("ratchet", ".kt").apply { writeText("a.clickable(x)\nb.clickable(y)\nnotclickable(z)\n") }
        try {
            assertEquals(2, occurrences(Regex("""\bclickable\("""), listOf(file)))
        } finally {
            file.delete()
        }
    }

    @Test
    fun tileMotionPrimitivesOutsideTheTileEngineDoNotGrow() {
        val card = sources.filter { "/card/src/" in it.invariantSeparatorsPath && it.name !in TILE_ENGINE }
        val counts = TILE_MOTION_PRIMITIVES.keys.associateWith { occurrences(Regex(Regex.escape(it)), card) }
        val over = counts.filter { (token, count) -> count > TILE_MOTION_PRIMITIVES.getValue(token) }
        val message = "motion primitives in :card outside $TILE_ENGINE $counts, ceilings $TILE_MOTION_PRIMITIVES; use Exchange, Strip or Layers"
        assertTrue(over.isEmpty(), message)
    }

    @Test
    fun tileEngineContentDrawsItsShownValueNotTheOfferedOne() {
        val reads = sources.filter { "/card/src/" in it.invariantSeparatorsPath }.flatMap { file -> offeredReads(file.readText()).map { "${file.name}: $it" } }
        assertTrue(reads.isEmpty(), "content of Exchange, Strip or Layers reads the offered value; draw the value it is given:\n" + reads.joinToString("\n"))
    }

    @Test
    fun anEngineContentThatReadsTheOfferedValueIsFound() {
        val text = "Exchange(media, { it.key }, Modifier.fillMaxSize()) { shown -> Text(media.title) }\nLayers(art, { it }) { look -> Art(look) }"
        assertEquals(listOf("media"), offeredReads(text))
    }

    @Test
    fun rawBackHandlersStayInTheWrappersAndThePageHost() {
        val call = Regex("""\bNavigationBackHandler\(""")
        val files = sources.filter { call.containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(
            setOf("Common.kt", "LayerBack.kt", "PageStack.kt"),
            files,
            "a raw NavigationBackHandler ignores LocalPageBack; use BackHandler or LayerBackHandler",
        )
    }

    @Test
    fun rawSpecsStayInTheirFiles() {
        val found = sources.filter { it.name != "Motion.kt" }.groupBy { it.name }.mapValues { (_, files) -> files.map { it.readText() }.let(::Specs) }
        val problems = specProblems(found, RAW_SPECS)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun anUnlistedFileAllowsNoRawSpec() {
        val problems = specProblems(mapOf("Fresh.kt" to Specs(listOf("val a = spring<Float>(stiffness = 1f)"))), emptyMap())
        assertEquals(1, problems.size)
        assertTrue("Fresh.kt" in problems.single() && "Motion.kt" in problems.single(), problems.single())
    }

    @Test
    fun aFileOverItsEntryNamesTheFileAndTheTokenFile() {
        val table = mapOf("Room.kt" to Specs(tweens = 1))
        val problems = specProblems(mapOf("Room.kt" to Specs(listOf("tween(100) tween(200)"))), table)
        assertEquals(1, problems.size)
        assertTrue("Room.kt" in problems.single() && "tween(" in problems.single() && "Motion.kt" in problems.single(), problems.single())
    }

    @Test
    fun aFileUnderItsEntryAsksToLowerIt() {
        val problems = specProblems(mapOf("Room.kt" to Specs(listOf("val x = 1"))), mapOf("Room.kt" to Specs(springs = 1)))
        assertEquals(1, problems.size)
        assertTrue("Room.kt" in problems.single() && "lower" in problems.single(), problems.single())
    }

    @Test
    fun noRawSpringRemains() {
        assertEquals(emptyList(), RAW_SPECS.filterValues { it.springs > 0 }.keys.toList(), "a raw spring( goes to a Motion token")
    }

    @Test
    fun rawTweensStayInTimeLockedFilesAndSpatialSpecsInSmallParts() {
        val problems = endStateProblems(RAW_SPECS, TIME_LOCKED, SPATIAL_PARTS)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aTweenOutsideTheTimeLockedFilesIsAProblem() {
        val problems = endStateProblems(mapOf("Fade.kt" to Specs(tweens = 1)), emptyMap(), emptyMap())
        assertEquals(1, problems.size)
        assertTrue("Fade.kt" in problems.single() && "time-locked" in problems.single(), problems.single())
    }

    @Test
    fun aSpatialEntryNeedsAPartUnder96Dp() {
        val table = mapOf("Pad.kt" to Specs(spatial = 1), "Page.kt" to Specs(spatial = 1), "Bare.kt" to Specs(spatial = 1))
        val parts = mapOf("Pad.kt" to Part("pad", 76), "Page.kt" to Part("page", 360), "Stray.kt" to Part("stray", 8))
        val problems = endStateProblems(table, emptyMap(), parts)
        assertEquals(3, problems.size, problems.toString())
        assertTrue(problems.any { "Page.kt" in it }, problems.toString())
        assertTrue(problems.any { "Bare.kt" in it }, problems.toString())
        assertTrue(problems.any { "Stray.kt" in it }, problems.toString())
    }

    @Test
    fun cardAndUiShareNoJvmClassName() {
        val card = kotlinFiles("${moduleDir("card")}/src/commonMain/kotlin", "${moduleDir("card")}/src/jvmMain/kotlin")
        val ui = kotlinFiles(*sourceSets("screens").map { "${it.path}/kotlin" }.toTypedArray())
        assertTrue(card.isNotEmpty() && ui.isNotEmpty(), "no sources found from ${File(".").absoluteFile}")
        val problems = jvmNameProblems(card, ui, SHARED_JVM_NAMES)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun aPrivateClassTakesItsJvmNameFromThePackage() {
        val problems = jvmNameProblems(
            mapOf("card/Sky.kt" to "package p\n\nprivate class Edge(val x: Int)\n"),
            mapOf("ui/TileRules.kt" to "package p\n\nclass Edge\n"),
            emptyMap(),
        )
        assertEquals(1, problems.size, problems.toString())
        assertTrue("p.Edge" in problems.single() && "card/Sky.kt" in problems.single() && "ui/TileRules.kt" in problems.single(), problems.single())
    }

    @Test
    fun twoFilesWithTopLevelFunctionsAndTheSameNameShareAFacade() {
        val problems = jvmNameProblems(
            mapOf("card/TileRules.kt" to "package p\n\ninternal fun a() = 1\n"),
            mapOf("ui/TileRules.kt" to "package p\n\n@Composable fun b() {}\n"),
            emptyMap(),
        )
        assertEquals(1, problems.size, problems.toString())
        assertTrue("p.TileRulesKt" in problems.single(), problems.single())
    }

    @Test
    fun aFileJvmNameMovesTheFacadeAndADifferentPackageIsNoCollision() {
        val card = mapOf("card/A.kt" to "@file:JvmName(\"Shared\")\npackage p\n\nval a = 1\n", "card/B.kt" to "package q\n\nclass Edge\n")
        val ui = mapOf(
            "ui/Shared.kt" to "package p\n\nval b = 1\n",
            "ui/C.kt" to "package p\n\nclass Edge\n",
            "ui/D.kt" to "package p\n\nfun interface Edge2 { fun f() }\n",
        )
        assertEquals(emptyList(), jvmNameProblems(card, ui, emptyMap()))
        val moved = jvmNameProblems(card, ui + ("ui/E.kt" to "@file:JvmName(\"Shared\")\npackage p\n\nval c = 1\n"), emptyMap())
        assertEquals(1, moved.size, moved.toString())
    }

    @Test
    fun anAllowedNameThatNoLongerCollidesIsAProblem() {
        val problems = jvmNameProblems(emptyMap(), emptyMap(), mapOf("p.Edge" to "reason"))
        assertEquals(1, problems.size)
        assertTrue("p.Edge" in problems.single() && "drop" in problems.single(), problems.single())
    }

    private fun kotlinFiles(vararg roots: String): Map<String, String> =
        roots.map(::File).filter { it.exists() }.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .associate { it.path to it.readText() }

    private fun jvmNames(path: String, text: String): List<String> {
        val prefix = PACKAGE.find(text)?.let { it.groupValues[1] + "." }.orEmpty()
        val classes = TOP_LEVEL_CLASS.findAll(text).map { prefix + it.groupValues[1] }.toList()
        val facade = if (TOP_LEVEL_CALLABLE.containsMatchIn(text)) {
            listOf(prefix + (FILE_JVM_NAME.find(text)?.groupValues?.get(1) ?: (path.substringAfterLast('/').removeSuffix(".kt") + "Kt")))
        } else {
            emptyList()
        }
        return classes + facade
    }

    private fun jvmNameProblems(card: Map<String, String>, ui: Map<String, String>, allowed: Map<String, String>): List<String> {
        fun declared(files: Map<String, String>) =
            files.flatMap { (path, text) -> jvmNames(path, text).map { it to path } }.groupBy({ it.first }, { it.second })
        val cardNames = declared(card)
        val uiNames = declared(ui)
        val shared = cardNames.keys.intersect(uiNames.keys)
        return (shared - allowed.keys).sorted().map {
            "$it: declared in ${cardNames.getValue(it)} and ${uiNames.getValue(it)}; rename one, Kotlin private keeps the JVM name"
        } +
            (allowed.keys - shared).sorted().map { "$it: in SHARED_JVM_NAMES but no longer shared, drop the entry" }
    }

    private fun offeredReads(text: String): List<String> = ENGINE_CALL.findAll(text).mapNotNull { call ->
        val offered = call.groupValues[2]
        val args = closing(text, call.range.first + call.groupValues[1].length, '(', ')') ?: return@mapNotNull null
        val open = (args + 1 until text.length).firstOrNull { !text[it].isWhitespace() }?.takeIf { text[it] == '{' } ?: return@mapNotNull null
        val end = closing(text, open, '{', '}') ?: return@mapNotNull null
        offered.takeIf { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(text.substring(open + 1, end)) }
    }.toList()

    private fun closing(text: String, open: Int, opens: Char, closes: Char): Int? {
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == opens) depth++
            if (text[i] == closes && --depth == 0) return i
        }
        return null
    }

    private data class Part(val name: String, val dp: Int)

    private fun endStateProblems(table: Map<String, Specs>, timeLocked: Map<String, String>, parts: Map<String, Part>): List<String> =
        table.filterValues { it.springs > 0 }.keys.map { "$it: raw spring( entry, use a Motion token" } +
            table.filter { it.value.tweens > 0 && it.key !in timeLocked }.keys
                .map { "$it: raw tween( entry in a file that is not time-locked, use an effects spec or a Motion token" } +
            timeLocked.keys.filter { (table[it]?.tweens ?: 0) == 0 }.map { "$it: listed as time-locked but has no tween( entry" } +
            table.filter { it.value.spatial > 0 && (parts[it.key]?.dp ?: Int.MAX_VALUE) >= SMALL_PART_DP }.keys
                .map { "$it: SpatialSpec( entry without a part under $SMALL_PART_DP dp in SPATIAL_PARTS" } +
            parts.keys.filter { (table[it]?.spatial ?: 0) == 0 }.map { "$it: part in SPATIAL_PARTS without a SpatialSpec( entry" }

    private val appSources: List<File>
        get() = (moduleNames - "build-logic").flatMap { sourceSets(it) }
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .also { check(it.isNotEmpty()) { "no module sources to scan" } }

    private val mainSources: List<File>
        get() = appSources.filter { file ->
            val sourceSet = file.invariantSeparatorsPath.substringAfter("/src/").substringBefore('/')
            sourceSet == "main" || sourceSet.endsWith("Main") || sourceSet in VARIANT_SOURCE_SETS
        }

    private val clientMainSources: List<File>
        get() = mainSources.filter { moduleOf(it) in CLIENT_MODULES }

    private data class Size(val lines: Int, val effects: Int, val parameters: Int) {
        val measures get() = listOf("lines" to lines, "effects" to effects, "parameters" to parameters)

        override fun toString() = "$lines/$effects/$parameters"
    }

    // A ceiling line is "File.kt Owner.name lines/effects/parameters"; overloads share a detekt id, so the largest one counts.
    private fun ceilingProblems(module: String, baseline: String, sources: Map<String, List<String>>, ceilings: String): List<String> {
        val declared = mutableMapOf<String, List<SourceScan.Declared>>()
        val measured = SIZE_FINDING.findAll(baseline).associate { finding ->
            val (file, escaped) = finding.destructured
            val entry = escaped.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            val owner = OWNER.find(entry)?.value.orEmpty()
            val signature = entry.removePrefix(owner)
            val name = FUN_KEYWORD.findAll(signature).lastOrNull()?.let { SourceScan.declaredName(signature.substring(it.range.last + 1)) }
                ?: signature
            val same = declared.getOrPut(file) { sources[file].orEmpty().flatMap(SourceScan::declared) }.filter { it.name == name }
            val size = same.takeIf { it.isNotEmpty() }?.let { all ->
                Size(all.maxOf { it.lines }, all.maxOf { it.effects }, all.maxOf { it.parameters })
            }
            "$file ${owner.replace('$', '.')}$name" to size
        }
        val listed = ceilings.lines().filter { it.isNotBlank() }.associate { line ->
            val (file, name, size) = line.trim().split(' ')
            "$file $name" to size.takeIf { it != "-" }?.split('/')?.map(String::toInt)?.let { (lines, effects, parameters) ->
                Size(lines, effects, parameters)
            }
        }
        return (measured.keys + listed.keys).sorted().flatMap { key ->
            val now = measured[key]
            val ceiling = listed[key]
            val at = "$module/$key"
            when {
                key !in measured -> listOf("$at: a ceiling without a detekt baseline entry, delete its line in FUNCTION_CEILINGS")
                now == null && ceiling == null && key in listed -> emptyList()
                now == null -> listOf("$at: the baseline entry names no function, delete its <ID> line and its ceiling")
                ceiling == null -> listOf("$at: baselined with no ceiling, it is $now; fix the finding instead of baselining it")
                else -> now.measures.zip(ceiling.measures).mapNotNull { (actual, limit) ->
                    val numbers = "$at: ${actual.first} ${actual.second}, ceiling ${limit.second}"
                    when {
                        actual.second > limit.second -> "$numbers; move the logic to a state owner, not into a helper composable"
                        actual.second < limit.second -> "$numbers; lower its line in FUNCTION_CEILINGS to $now"
                        else -> null
                    }
                }
            }
        }
    }

    private fun effectCounts(file: String, source: String): Map<String, Int> {
        if ("Effect" !in source) return emptyMap()
        val holders = SourceScan.declared(source).filter { it.effects > 0 }
        return holders.groupBy({ "$file ${it.name}" }, { it.effects }).mapValues { it.value.max() }
    }

    private fun effectProblems(found: Map<String, Int>, pins: Map<String, Int>): List<String> = (found.keys + pins.keys).sorted().mapNotNull { key ->
        val count = found[key] ?: 0
        val pin = pins[key]
        val ceiling = pin ?: EFFECTS_PER_COMPOSABLE
        when {
            count > ceiling -> "$key: $count effects, ceiling $ceiling; move the logic to a state owner, not into a helper composable"
            pin == null || count == pin && pin > EFFECTS_PER_COMPOSABLE -> null
            count <= EFFECTS_PER_COMPOSABLE -> "$key: $count effects, pinned at $pin; delete its pin in EFFECTS_TODAY"
            else -> "$key: $count effects, ceiling $pin; lower its pin in EFFECTS_TODAY"
        }
    }

    private fun declaredClassSeconds(): Map<String, Double> =
        TEST_WEIGHTS.readLines().filter { it.isNotBlank() }.associate { line -> line.split('\t').let { it[0] to it[1].toDouble() } }

    private val outsideTheme get() = sources.filter { "/theme/" !in it.invariantSeparatorsPath && it.name != "DynamicColors.kt" }

    private fun occurrences(pattern: Regex, files: List<File>): Int = files.sumOf { pattern.findAll(it.readText()).count() }

    private data class Specs(val springs: Int = 0, val tweens: Int = 0, val spatial: Int = 0, val bare: Int = 0) {
        constructor(texts: List<String>) : this(
            texts.sumOf { SPRING.findAll(it).count() },
            texts.sumOf { TWEEN.findAll(it).count() },
            texts.sumOf { SPATIAL.findAll(it).count() },
            texts.sumOf { BARE.findAll(it).count() },
        )

        fun asMap() = mapOf("spring(" to springs, "tween(" to tweens, "scheme SpatialSpec(" to spatial, "Motion.page()/panel() without a threshold" to bare)
    }

    private fun specProblems(found: Map<String, Specs>, table: Map<String, Specs>): List<String> = (found.keys + table.keys).sorted().flatMap { file ->
        val actual = found[file]?.asMap() ?: Specs().asMap()
        val allowed = table[file]?.asMap() ?: Specs().asMap()
        actual.mapNotNull { (token, count) ->
            val limit = allowed.getValue(token)
            when {
                count > limit -> "$file: raw $token calls $count, allowed $limit; use or add a token in design theme/Motion.kt"
                count < limit -> "$file: raw $token calls $count, table says $limit; lower the entry in UiRatchetsTest"
                else -> null
            }
        }
    }

    private companion object {
        val TEST_WEIGHTS = File(moduleDir("screens"), "test-weights.tsv")
        val CLIENT_MODULES = setOf("design", "media", "card", "screens", "androidApp", "desktopApp")
        val VARIANT_SOURCE_SETS = setOf("debug", "release", "dev", "nodev", "demo")
        val SPRING = Regex("""\bspring(<[^>]*>)?\(""")
        val TWEEN = Regex("""\btween(<[^>]*>)?\(""")
        val SPATIAL = Regex("""\b(default|fast|slow)SpatialSpec(<[^>]*>)?\(""")
        val BARE = Regex("""\bMotion\.(page|panel)(<[^>]*>)?\(\)""")
        val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
        val FILE_JVM_NAME = Regex("""^@file:JvmName\("(\w+)"\)""", RegexOption.MULTILINE)
        const val ANNOTATIONS = """(?:@[\w.]+(?:\([^)\n]*\))?\s+)*"""
        val TOP_LEVEL_CLASS = Regex(
            """^$ANNOTATIONS(?:(?:public|internal|private|protected|abstract|open|final|sealed|data|enum|annotation|value|inline|fun|expect|actual)\s+)*(?:class|object|interface)\s+(\w+)""",
            RegexOption.MULTILINE,
        )
        val TOP_LEVEL_CALLABLE = Regex(
            """^$ANNOTATIONS(?:(?:public|internal|private|inline|suspend|operator|infix|tailrec|external|actual|const|lateinit)\s+)*(?:fun(?!\s+interface)|val|var)\b""",
            RegexOption.MULTILINE,
        )
        val SHARED_JVM_NAMES = emptyMap<String, String>()
        val TILE_ENGINE = setOf("Exchange.kt", "Admit.kt")
        val ENGINE_CALL = Regex("""\b(Exchange|Strip|Layers)\((\w+)\s*,""")
        val TILE_MOTION_PRIMITIVES = mapOf(
            "AnimatedContent(" to 2,
            "Crossfade(" to 0,
            "AnimatedVisibility(" to 3,
            "snapTo(" to 10,
            "Animatable(" to 16,
            "AnimatedContentScope" to 0,
            "EnterExitState" to 0,
            "animateEnterExit(" to 0,
        )
        const val SERVICE_LOCALS = 20
        const val COLLECT_AS_STATE = 0
        const val CLICKABLE = 41
        const val COLOR_LITERALS = 50
        const val WHITE_OR_BLACK = 79
        const val POINTER_INPUT = 54
        const val SUPPRESSIONS = 420
        const val QUARANTINE_LINES = 7
        const val WAIT_UNTIL = 238
        const val FRAME_WAITS = 109
        const val LARGE_FILES = 18
        const val LARGE_FILE_LINES = 600
        const val SLOWEST_CLASS_SECONDS = 95
        const val UI_TEST_SECONDS = 2200
        val DETEKT_BASELINES = mapOf(
            "androidApp" to 8, "card" to 61, "core" to 6, "desktopApp" to 24,
            "media" to 17, "model" to 17, "screens" to 117, "design" to 11, "webDemo" to 1,
        )
        const val SMALL_PART_DP = 96
        const val EFFECTS_PER_COMPOSABLE = 5
        val SIZE_FINDING = Regex("""<ID>(?:LongMethod|CyclomaticComplexMethod|LongParameterList):([^:<]+):(.*?)</ID>""")
        val OWNER = Regex("""^(?:\w+\$)+""")
        val FUN_KEYWORD = Regex("""\bfun\s""")

        // Every composable over EFFECTS_PER_COMPOSABLE, at its count. A number only falls.
        val EFFECTS_TODAY = mapOf(
            "card/CardGrid.kt CardGrid" to 17,
            "card/OpenMediaViewer.kt rememberMediaViewing" to 11,
            "desktopApp/Main.kt ApplicationScope.AppWindow" to 10,
            "screens/EditorScreen.kt Editor" to 12,
            "screens/PageStack.kt PageHost" to 6,
            "screens/PostLayer.kt BoxScope.PostLayer" to 9,
            "screens/RoomHeader.kt RoomPanelLayer" to 6,
            "screens/Shell.kt HomeScreen" to 10,
            "screens/StickerViewer.kt BoxScope.StickerViewer" to 9,
        )

        // lines/effects/parameters of every function a detekt baseline excuses, or "-" for an entry whose
        // function is already gone. A number only falls.
        val FUNCTION_CEILINGS = mapOf(
            "androidApp" to """
                AndroidReadings.kt AndroidReadings.collect 28/0/1
                BitmapPhotoEncoder.kt decodeUpright 35/0/3
                WidgetCard.kt Avatar 45/0/3
                WidgetModel.kt AppModel.widgetMember 43/0/3
            """,
            "card" to """
                BatteryWidget.kt Modifier.batteryFill 49/1/5
                CardGrid.kt CardGrid 220/17/19
                Clip.kt ClipFace 73/5/7
                Clock.kt clockLayout 15/0/3
                ComputerTile.kt ComputerTile 68/0/4
                DayBar.kt DayBarPart 26/0/5
                FlightTile.kt flightCopy 17/0/2
                FlightTile.kt flightStub 23/0/2
                GameTiles.kt BoxWithConstraintsScope.GameLook 49/0/6
                Gauges.kt BoxWithConstraintsScope.FigureForm 46/0/5
                MediaScreenHost.kt MediaScreenHost 13/0/2
                MediaStage.kt BoxScope.MediaStage 168/3/4
                MediaViewerState.kt MediaViewerState.switchFullScreen 22/0/4
                OpenMediaViewer.kt rememberMediaViewing 129/11/6
                Picture.kt Picture 104/4/12
                Resolve.kt WidgetView.backdrop 18/0/3
                SeasonTiles.kt BoxScope.GlobeTile 58/0/1
                SkyColors.kt SkyColors.bankInk 16/0/4
                SkyHeatFrost.kt rimeFeathers 70/0/4
                SkyPainter.kt SkyPainter.DrawScope.drawFalls 33/0/2
                SkyTile.kt BoxWithConstraintsScope.SkyTile 5/0/4
                StageActions.kt androidx.compose.ui.input.pointer.PointerInputScope.stageGestures 124/0/7
                StickerView.kt DrawScope.drawWords 37/0/7
                Tiles.kt TileLabel 38/0/10
                Tiles.kt WidgetTile 178/2/13
                TimerSheet.kt BoxWithConstraintsScope.TimerSheetPage 66/0/2
                UnitCells.kt BoxWithConstraintsScope.UnitCellsForm 66/0/3
                ValueTile.kt BoxWithConstraintsScope.ValueForms 50/0/4
                ValueTile.kt Element.reading 10/0/0
                ViewerChrome.kt ViewerChrome 170/2/5
                WeatherSky.kt WeatherSky 91/2/7
                WeatherTile.kt BoxWithConstraintsScope.WindowTemp 77/0/4
                WeatherTile.kt WeatherCondition.word 18/0/0
                WeatherTile.kt WindowWeather 57/0/5
            """,
            "core" to """
                Media.kt Media.sendOperation 26/0/1
                Pending.kt pendingOf 32/0/7
                RefreshScheduler.kt groups 20/0/2
                RefreshSelection.kt select 28/0/6
                Weather.kt wmoCondition 17/0/1
            """,
            "desktopApp" to """
                AvifGrid.kt avifGridFile 123/0/2
                AvifGrid.kt meta 92/0/1
                CommandValues.kt schemaViolation 5/0/1
                DesktopCore.kt SkiaPhotoEncoder.encode 31/0/5
                DngPreview.kt Tiff.previews 24/0/0
                FfmpegClipDecoder.kt FfmpegClipDecoder.playback 55/0/7
                FfmpegClipMaker.kt transcode 48/0/5
                FfmpegPhoto.kt ffmpegAvifItem 58/0/2
                Flyout.kt Flyout 120/2/8
                FlyoutActions.kt FlyoutActions 106/2/8
                Main.kt ApplicationScope.AppWindow 135/10/14
                Main.kt main 71/0/1
                SteamAppInfo.kt scanAssets 17/0/1
            """,
            "media" to """
                Clip.wasmJs.kt WebClipVideo 86/5/13
                ClipPhase.kt ClipPhase.on 37/0/1
                ViewerPhase.kt ViewerPhase.on 30/0/1
            """,
            "model" to """
                CardFallback.kt kindFallback 21/0/1
                CardView.kt Resolver.stateOf 30/0/2
                CardView.kt refsOf 19/0/1
                PhotoFormat.kt avifFormat 25/0/1
                PlaceLinks.kt readGoogle -
                ThumbHash.kt argbToThumbHash 71/0/3
                ThumbHash.kt thumbHashToRgba 97/0/1
            """,
            "screens" to """
                About.kt AboutContent 93/0/7
                About.kt AboutHeader 60/0/10
                Avatar.kt Avatar 85/0/7
                AvatarCropScreen.kt AvatarCropScreen 115/0/8
                AvatarEdit.kt ColumnScope.AvatarActions 50/0/8
                CardEditor.kt EditorPage 133/0/8
                ClipEditor.kt PointerInputScope.trimGestures 73/0/3
                ClipEditor.kt TrimStrip 61/0/2
                ClipFab.kt ClipFab 114/4/5
                EditableTile.kt EditableTile 226/4/5
                EditorDrag.kt EditorDrag.land -
                EditorSaves.kt EditorSaves.flush 34/0/1
                EditorSaves.kt EditorSaves.leave 67/0/2
                EditorScreen.kt Editor 485/12/8
                EditorScreen.kt Grid 78/0/2
                EditorSheet.kt EditorSheet 63/1/14
                EditorSheetContent.kt LazyListScope.editorSheetContent 111/0/13
                Feedback.kt ColumnScope.FeedbackForm 251/3/6
                FeedbackSent.kt Sent 77/1/5
                FirstAccount.kt FirstAccount.make 42/0/0
                FirstHome.kt SamplesHandoff 56/1/4
                FreshPill.kt FreshPill 64/1/6
                GridEditor.kt GridEditor 243/4/5
                GridEdits.kt List.pushedAside 29/0/5
                HoldGesture.kt Modifier.holdMenu 15/0/4
                HoldMenuFrame.kt BoxScope.HoldMenuFrame 28/1/3
                JoinSheet.kt ColumnScope.JoinSheetContent 85/0/5
                OfferTicket.kt OfferTicket 102/1/10
                PageStack.kt PageStack.go 32/0/1
                PageStack.kt PageStack.tick 29/0/3
                PersonCard.kt PersonCard 281/5/15
                PostArrival.kt BoxScope.PostArrival 62/3/6
                PostLayer.kt BoxScope.PostLayer 142/9/10
                PostMenu.kt PostedBody 111/3/7
                PostMenu.kt PostsFlow 77/0/4
                PullHint.kt PullHint 98/0/5
                RoomCards.kt RoomCards 71/0/22
                RoomHeader.kt RoomPanelLayer 136/6/1
                RoomPage.kt RoomPageContent 111/1/8
                RoomsHome.kt RoomsContent 209/2/20
                RoomsHome.kt ZeroRooms 93/0/12
                ScreenshotMarkup.kt ScreenshotMarkup 149/1/6
                SendSheet.kt BoxScope.SendStep 110/2/7
                SendSheet.kt SendSheet 62/0/5
                SettingsPage.kt AccountGroup 85/0/4
                SettingsPage.kt DeviceGroup 85/0/7
                SettingsRows.kt SettingsRow 67/0/15
                Shell.kt HomeScreen 262/10/18
                Shell.kt Shell 97/5/13
                StickerEditor.kt AwaitPointerEventScope.draw 41/0/2
                StickerEditor.kt BoxScope.StickerEditorOverlay 194/4/5
                StickerPad.kt BoxScope.StickerPadStage 67/4/5
                StickerPad.kt PadSheet 43/0/4
                StickerPile.kt StickerPile.drag 17/0/3
                StickerPlace.kt BoxScope.StickerPlaceEditor 152/3/3
                StickerStack.kt StickerNote 76/0/10
                StickerViewer.kt BoxScope.StickerViewer 175/9/13
                TileDragState.kt TileDragState.pressedOut 25/0/3
                Variants.kt formSizes 21/0/2
                WidgetFactory.kt WireWidget.withKind 26/0/3
                WidgetGallery.kt LazyListScope.widgetGallery 80/0/9
                WidgetPanel.kt BackgroundField -
                WidgetPanel.kt PanelFields 132/1/5
            """,
            "design" to """
                Common.kt FresenceSheet 117/2/14
                Failure.kt describe 37/0/1
                LayerBack.kt LayerBackHandler 78/3/10
                Notice.kt DismissibleNotice 55/1/3
                PageScrubber.kt PageScrubber 81/0/7
            """,
        )
        val RAW_SPECS = mapOf(
            "Animation.kt" to Specs(tweens = 1),
            "ClipCameraEffects.kt" to Specs(tweens = 1),
            "ClipLevel.kt" to Specs(tweens = 1),
            "ClipFab.kt" to Specs(bare = 2),
            "EditableTile.kt" to Specs(bare = 1),
            "HoldGesture.kt" to Specs(tweens = 1),
            "MediaStageSpecs.kt" to Specs(bare = 1),
            "MediaTiles.kt" to Specs(tweens = 1),
            "PackPicker.kt" to Specs(bare = 1),
            "PagedByArrowKeys.kt" to Specs(bare = 1),
            "Progress.kt" to Specs(tweens = 2),
            "Reports.kt" to Specs(bare = 1),
            "SecurityScreen.kt" to Specs(tweens = 1),
            "Series.kt" to Specs(tweens = 1),
            "Stage.kt" to Specs(tweens = 1),
            "StickerFlight.kt" to Specs(bare = 2),
            "StickerPad.kt" to Specs(spatial = 2),
            "StickerStack.kt" to Specs(bare = 1),
            "Theme.kt" to Specs(spatial = 1),
        )
        val TIME_LOCKED = mapOf(
            "Animation.kt" to "reveal pulse, a 900 ms linear clock",
            "ClipCameraEffects.kt" to "camera zoom ramp, a hardware value that nothing draws",
            "ClipLevel.kt" to "recording dot pulse, an infinite loop",
            "HoldGesture.kt" to "hold ring, the long-press length",
            "MediaTiles.kt" to "spinner turn, a linear loop",
            "Progress.kt" to "progress bars follow a download or a countdown",
            "SecurityScreen.kt" to "sealing clock, the sealed values scramble a letter at a time",
            "Series.kt" to "rim draw-on, a 900 ms one-shot clock",
            "Stage.kt" to "security stage clock, linear",
        )
        val SPATIAL_PARTS = mapOf(
            "StickerPad.kt" to Part("pad pop, early-release spring back of the pull", 76),
            "Theme.kt" to Part("press sink, edge travel", 3),
        )
        val AMBIENT_LOCALS = setOf(
            "LocalNow", "LocalMinute", "LocalFrozenAt", "LocalZone", "LocalSymbolFamily", "LocalDarkColorScheme",
            "LocalTileShape", "LocalDrawnAlpha", "LocalTileMotion", "LocalTilesShown", "LocalLivePaused", "LocalArrivals", "LocalEntering",
            "LocalTilesClosing", "LocalAnimationLimit", "LocalRoomStill",
            "LocalChessUserMissing", "LocalWeatherAwaited", "LocalAccess", "LocalTileTextMeasurer", "LocalRuleSlots",
            "LocalTicketColor", "LocalWindowVisible", "LocalCardAmbient",
            "LocalLivingTiles", "LocalTileActs",
            "LocalRoutePush", "LocalPageBack", "LocalMenuShared", "LocalTileValue", "LocalTileFill",
            "LocalCloudSprites", "LocalSeason", "LocalLoopTimes", "LocalViewerDecodeSize",
        )
    }
}
