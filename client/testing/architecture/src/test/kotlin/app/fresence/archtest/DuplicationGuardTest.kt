package app.fresence.archtest

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DuplicationGuardTest {
    private val ui = inUiModules("src/commonMain/kotlin/app/fresence").toTypedArray()
    private val kit = File(moduleDir("design"), "src/commonMain/kotlin/app/fresence/uikit").invariantSeparatorsPath
    private val widget = File(moduleDir("androidApp"), "src/main/kotlin/app/fresence/widget")
    private val coreMain = File(moduleDir("core"), "src/main")
    private val platformUi = inUiModules("src/jvmMain/kotlin/app/fresence") + inUiModules("src/androidMain/kotlin/app/fresence")
    private val apps = inUiModules("src") +
        listOf(
            File(moduleDir("model"), "src"),
            coreMain,
            File(moduleDir("desktopApp"), "src/main"),
            File(moduleDir("androidApp"), "src/main"),
        )
    private val uiTests = inUiModules("src/commonTest/kotlin/app/fresence") + inUiModules("src/jvmTest/kotlin/app/fresence")

    private fun usesOutside(pattern: Regex, allowed: String, vararg roots: File): List<String> = roots.flatMap { ktFiles(it) }
        .filter { it.invariantSeparatorsPath != File(allowed).invariantSeparatorsPath && pattern.containsMatchIn(it.readText()) }
        .map { it.path }

    private fun assertOnlyIn(pattern: String, allowed: String, vararg roots: File) {
        assertEquals(emptyList(), usesOutside(Regex(pattern), allowed, *roots), "$pattern belongs in $allowed")
    }

    @Test
    fun bottomSheetsGoThroughFresenceSheet() {
        assertTrue(File("$kit/Common.kt").readText().contains("ModalBottomSheet("))
        assertOnlyIn("""\bModalBottomSheet\(""", "$kit/Common.kt", *ui)
    }

    @Test
    fun topBarsGoThroughFresenceTopBar() {
        assertOnlyIn("""\b\w*TopAppBar\(""", "$kit/Common.kt", *ui)
    }

    @Test
    fun segmentedChoicesGoThroughSegmentedChoice() {
        assertOnlyIn("""\bSingleChoiceSegmentedButtonRow\(""", "$kit/Common.kt", *ui)
    }

    @Test
    fun stateIsNotRelayedThroughMutableStateParameters() {
        assertEquals(emptyList(), usesOutside(Regex(""": MutableState<"""), "", *ui), "pass the value down and an event up")
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun navigationIsNotDrivenFromEffects() {
        assertEquals(
            emptyList(),
            usesOutside(Regex("""LaunchedEffect\([^)]*\)\s*\{\s*(on)?[bB]ack\("""), "", *ui),
            "derive what is shown from the state instead",
        )
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun rememberedCollectionsAreSnapshotState() {
        assertEquals(
            emptyList(),
            usesOutside(Regex("""remember\s*\{\s*mutable(Map|List|Set)Of"""), "", *ui),
            "snapshotFlow and recomposition do not see a plain collection",
        )
    }

    @Test
    fun theJvmZoneIsNotMutated() {
        val mutation = Regex(Regex.escape("TimeZone." + "setDefault("))
        assertEquals(emptyList(), usesOutside(mutation, "", *apps.toTypedArray()), "read the zone through rememberSystemZone and LocalZone")
    }

    @Test
    fun durationStringsAreOnlyFormattedInTimeText() {
        assertOnlyIn("""Res\.(string|plurals)\.(span_|stopwatch_|duration_)""", "$kit/time/TimeText.kt", *ui, widget)
    }

    @Test
    fun widgetDoesNotRedeclareTileConstantsFromCards() {
        val declaration = Regex("""^(?:private |internal )?(?:const )?val (\w+)""", RegexOption.MULTILINE)
        fun declared(file: File) = declaration.findAll(file.readText()).map { it.groupValues[1] }.toList()
        val cards = ktFiles(File(moduleDir("card"), "src/commonMain/kotlin/app/fresence/card")).flatMap { declared(it) }.toSet()
        val copies = ktFiles(widget).flatMap { declared(it) }.toSet().intersect(cards)
        assertEquals(emptySet(), copies, "declared in both widget and ui/card")
    }

    // An account write names one object; a whole blob restates fields a newer write of another device already changed.
    @Test
    fun accountWritesCarryOneObjectAndNeverAWholeBlob() {
        val writer = File(coreMain, "kotlin/app/fresence/client/identity/AccountData.kt").invariantSeparatorsPath
        val write = """\bContent\(\s*account\s*=|\bAccountEntry\("""
        assertTrue(Regex(write).containsMatchIn(File(writer).readText()))
        assertOnlyIn(write, writer, coreMain)
        assertEquals(emptyList(), usesOutside(Regex("""\b(contentBlob|privateBlob)\b"""), "", coreMain))
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun editorDeclaresNoCopyOfAWireMessage() {
        val message = Regex("""^\s*(?:message|enum)\s+(\w+)""", RegexOption.MULTILINE)
        val wire = File(REPO_ROOT, "protocol/protobuf/proto/fresence/content/v1").listFiles { file -> file.extension == "proto" }.orEmpty()
            .flatMap { file -> message.findAll(file.readText()).map { it.groupValues[1] }.toList() }.toSet() - "Place"
        assertTrue(wire.containsAll(listOf("Widget", "Layout", "Form")), "the Wire message names were not found")
        val declaration =
            Regex(
                """^\s*(?:(?:private|internal|public|data|enum|sealed|value|annotation|abstract|open|inline)\s+)*(?:class|object|interface|typealias)\s+(\w+)""",
                RegexOption.MULTILINE,
            )
        val copies = ktFiles(File(moduleDir("screens"), "src/commonMain/kotlin/app/fresence/ui/editor")).flatMap { file ->
            declaration.findAll(file.readText()).map { it.groupValues[1] }.filter { it in wire }.map { "${file.path}: $it" }.toList()
        }
        assertEquals(emptyList(), copies, "the editor edits the Wire types of fresence.content.v1; a copy of one drifts from the protocol")
    }

    @Test
    fun widgetKeepsASingleBitmapCache() {
        val caches = ktFiles(widget).sumOf { Regex("""\bLruCache[<(]""").findAll(it.readText()).count() }
        assertEquals(1, caches)
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun uiTestsPinTheClock() {
        val wallClock = Regex("""Clock\.System\.now\(""")
        assertEquals(
            emptyList(),
            uiTests.flatMap {
                ktFiles(it)
            }.filter { wallClock.containsMatchIn(it.readText()) }.map { it.path },
            "a test on the wall clock turns red at some hours",
        )
    }

    @Test
    fun actionFailuresAreCaughtOnlyByAttempt() {
        assertOnlyIn("""catch \(\w+: CancellationException\)""", "$kit/Runner.kt", *ui, *platformUi.toTypedArray())
    }

    @Test
    fun agentActionsOutliveTheComposition() {
        @Suppress("ktlint:standard:max-line-length")
        val uiOnly = setOf("ui/story/Story.kt", "uikit/Runner.kt", "uikit/Failure.kt", "uikit/Notice.kt", "uikit/Common.kt", "ui/offer/Offer.kt", "uikit/Clipboard.kt", "ui/offer/OfferTicket.kt", "ui/feedback/ScreenshotMarkup.kt", "uikit/scroll/WheelScroll.kt", "ui/editor/GridEditor.kt", "ui/editor/EditableTile.kt", "ui/editor/PackPicker.kt", "ui/editor/SheetCarry.kt", "ui/input/PagedByArrowKeys.kt", "ui/editor/EditorSheet.kt", "ui/editor/EditorScreen.kt", "ui/room/CardLanes.kt", "ui/room/clip/ClipRecording.kt", "ui/room/clip/ClipFab.kt", "ui/room/RoomSwipe.kt", "ui/room/sticker/StickerStack.kt", "ui/room/sticker/StickerViewer.kt", "ui/room/sticker/StickerEditor.kt", "ui/room/sticker/StickerPad.kt", "ui/room/sticker/StickerPhoneEditor.kt", "ui/room/sticker/StickerPlace.kt", "card/grid/CardGrid.kt", "card/media/MediaStage.kt", "card/media/MediaScreenHost.kt", "card/media/MediaViewerState.kt", "card/tile/PostRingEntry.kt", "card/tile/Exchange.kt", "card/media/VinylSquare.kt")
            .flatMap { path -> ui.map { File(it, path).invariantSeparatorsPath } }
        val scoped = (ui.toList() + platformUi).flatMap { ktFiles(it) }
            .filter { it.invariantSeparatorsPath !in uiOnly && "rememberCoroutineScope(" in it.readText() }
            .map { it.path }
        assertEquals(emptyList(), scoped, "a composition scope dies on rotation and navigation; run agent calls through LocalRunner")
    }

    private val commonMain = inUiModules("src/commonMain")
    private val platformFile = File(moduleDir("screens"), "src/commonMain/kotlin/app/fresence/ui/platform/Platform.kt")
    private val testRoots = mapOf(
        "screens" to inUiModules("src/commonTest") + inUiModules("src/jvmTest"),
        "androidApp" to listOf(File(moduleDir("androidApp"), "src/test")),
        "desktopApp" to listOf(File(moduleDir("desktopApp"), "src/test")),
    )

    private fun overRatchet(rule: String, found: List<String>, allowed: Int, instead: String): String? =
        "$rule: ${found.size} found, at most $allowed allowed; $instead\n${found.joinToString("\n")}".takeIf { found.size > allowed }

    private fun ratchet(rule: String, found: List<String>, allowed: Int, instead: String) {
        assertEquals(null, overRatchet(rule, found, allowed, instead))
    }

    private fun blockAt(text: String, open: Int): String {
        var depth = 0
        for (index in open until text.length) {
            when (text[index]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return text.substring(open, index + 1)
            }
        }
        return text.substring(open)
    }

    private fun parameterList(text: String, from: Int): String {
        val open = text.indexOf('(', from)
        var depth = 0
        for (index in open until text.length) {
            when (text[index]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(open, index + 1)
            }
        }
        return text.substring(open)
    }

    @Test
    fun composablesDoNotTakeTheAgent() {
        val agentParameter = Regex("""\bagent: Agent\b(?!\?)""")
        val composableFunction = Regex("""@Composable\b(\s*@\w+(\([^)]*\))?)*\s*((private|internal|public|inline|suspend|override|operator) +)*fun\b""")
        val found = commonMain.flatMap { ktFiles(it) }.flatMap { file ->
            val text = file.readText()
            composableFunction.findAll(text)
                .filter { agentParameter.containsMatchIn(parameterList(text, it.range.last)) }
                .map { "${file.path}:${text.substring(0, it.range.first).count { c -> c == '\n' } + 1}" }
        }
        ratchet("composables with an agent: Agent parameter", found, COMPOSABLES_WITH_AGENT, "put Agent calls in a screen state holder")
    }

    @Test
    fun platformInterfaceGainsNoDefaultBodies() {
        val text = platformFile.readText()
        val body = blockAt(text, text.indexOf('{', text.indexOf("interface Platform")))
        val memberStart = Regex("""(?m)^ {4}(?=(@\w+ )*(suspend |override )*(val|var|fun)\b)""")
        val starts = memberStart.findAll(body).map { it.range.first }.toList()
        val members = starts.mapIndexed { i, start -> body.substring(start, starts.getOrElse(i + 1) { body.length }) }
        val withDefault = members.filter { member ->
            if (Regex("""^\s*(@\w+ )*(suspend |override )*fun\b""").containsMatchIn(member)) {
                val signature = parameterList(member, member.indexOf("fun "))
                Regex("""^\s*(:[^={\n]+)?[={]""").containsMatchIn(member.substringAfter(signature))
            } else {
                Regex("""\bget\(\)|\s=\s""").containsMatchIn(member.lines().first())
            }
        }
        val declarations = withDefault.map { it.trim().lines().first() }
        ratchet("default bodies in interface Platform", declarations, PLATFORM_DEFAULT_BODIES, "add a nullable capability object instead of a default no-op")
    }

    @Test
    fun testsDoNotWaitInRealTime() {
        val blocking = Regex("""\brunBlocking\b[^{\n]*\{""")
        val over = testRoots.mapNotNull { (module, roots) ->
            val found = roots.flatMap { ktFiles(it) }.flatMap { file ->
                val text = file.readText()
                val sleeps = Regex("""Thread\.sleep\(""").findAll(text).map { "${file.path}: Thread.sleep" }
                val delays = blocking.findAll(text).flatMap { block ->
                    Regex("""\bdelay\(""").findAll(blockAt(text, block.range.last)).map { "${file.path}: delay in runBlocking" }
                }
                sleeps + delays
            }
            overRatchet("real-time waits in $module tests", found, REAL_TIME_WAITS.getValue(module), "use the virtual clock: mainClock, runTest")
        }
        assertEquals(emptyList(), over)
    }

    @Test
    fun commonMainGainsNoGlobalMutableState() {
        val mutableValue = Regex("""^(private |internal )*(val|var) \w+(: [^=]+)? = (mutable\w+Of|MutableStateFlow|ArrayList|HashMap|HashSet)\b""")
        val topLevelVar = Regex("""^(private |internal |lateinit )*var \w+""")
        val objectMemberVar = Regex("""^\s*(private |internal |lateinit )*var \w+""")
        val objectHeader = Regex("""\bobject\b[^{(:]*(:[^{]*)?\{""")
        val found = commonMain.flatMap { ktFiles(it) }.flatMap { file ->
            val owners = ArrayDeque<Boolean>()
            file.readLines().mapIndexedNotNull { index, raw ->
                val line = raw.replace(Regex(""""([^"\\]|\\.)*""""), "\"\"").replace(Regex("""'([^'\\]|\\.)'"""), "''")
                val topLevel = owners.isEmpty()
                val inObject = owners.size == 1 && owners.last()
                val violation = (topLevel && (topLevelVar.containsMatchIn(line) || mutableValue.containsMatchIn(line))) ||
                    (inObject && (objectMemberVar.containsMatchIn(line) || mutableValue.containsMatchIn(line.trim())))
                val isObject = objectHeader.containsMatchIn(line)
                repeat(line.count { it == '{' }) { owners.addLast(isObject) }
                repeat(line.count { it == '}' }) { owners.removeLastOrNull() }
                "${file.path}:${index + 1}".takeIf { violation }
            }
        }
        ratchet("top-level or object-held mutable state in commonMain", found, COMMON_MAIN_GLOBAL_STATE, "hold it in a state holder or pass it as a parameter")
    }

    private companion object {
        const val COMPOSABLES_WITH_AGENT = 44
        const val PLATFORM_DEFAULT_BODIES = 0
        const val COMMON_MAIN_GLOBAL_STATE = 0
        val REAL_TIME_WAITS = mapOf("screens" to 5, "androidApp" to 0, "desktopApp" to 32)
    }
}
