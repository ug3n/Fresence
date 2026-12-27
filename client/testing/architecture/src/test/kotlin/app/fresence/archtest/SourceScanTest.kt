package app.fresence.archtest

import kotlin.test.Test
import kotlin.test.assertEquals

class SourceScanTest {
    private val sealed = SourceScan.sealedFamily(
        listOf(
            """
            sealed interface Phase
            object Idle : Phase
            data class Busy(val n: Int) : Phase
            sealed class Other(val x: Int) : Phase()
            class Leaf : Other(1)
            class Plain
            """.trimIndent(),
        ),
    )

    @Test
    fun theSealedFamilyHoldsTheSubtypesAtEveryDepth() {
        assertEquals(setOf("Phase", "Idle", "Busy", "Other", "Leaf"), sealed)
    }

    @Test
    fun anElseBranchOverASealedSubtypeIsFound() {
        val source = "fun f(p: Phase) = when (p) {\n    is Idle -> 1\n    else -> 2\n}\n"
        assertEquals(listOf(1), SourceScan.elseOverSealed(source, sealed))
    }

    @Test
    fun anExhaustiveWhenAndAnElseOverANonSealedTypeAreNotFound() {
        val exhaustive = "when (p) {\n    Idle -> 1\n    is Busy -> {\n        when (q) { 1 -> 2\n else -> 3 }\n    }\n}\n"
        assertEquals(emptyList(), SourceScan.elseOverSealed(exhaustive, sealed))
        assertEquals(emptyList(), SourceScan.elseOverSealed("when (n) {\n    1, 2 -> Plain()\n    else -> Plain()\n}\n", sealed))
    }

    @Test
    fun anElseInANestedWhenIsFoundAtItsOwnLine() {
        val source = "when (a) {\n    Idle -> when (b) {\n        is Busy -> 1\n        else -> 2\n    }\n    else -> 3\n}\n"
        assertEquals(listOf(1, 2), SourceScan.elseOverSealed(source, sealed))
    }

    @Test
    fun aSealedNameInAStringOrAComment() {
        assertEquals(emptyList(), SourceScan.elseOverSealed("when (s) {\n    \"Idle\" -> 1 // is Busy\n    else -> 2\n}\n", sealed))
    }

    @Test
    fun aWriteBesideTheContentOfAComposableIsFound() {
        val function = """
            @Composable fun A() {
                var open by remember { mutableStateOf(false) }
                open = true
                Column {
                    open = false
                }
            }
        """.trimIndent()
        assertEquals(listOf(3, 5), SourceScan.stateWritesInComposition(function))
    }

    @Test
    fun aWriteInAnEffectOrAnEventLambdaIsNotFound() {
        val function = """
            @Composable fun A(flag: MutableState<Int>) {
                var open by remember { mutableStateOf(false) }
                val box = remember { mutableStateOf(1) }
                LaunchedEffect(Unit) {
                    open = true
                }
                SideEffect { box.value = 2 }
                Button(onClick = {
                    open = false
                    flag.value = 3
                }) {
                    Text("x")
                }
                Modifier.clickable {
                    open = !open
                }
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { open = true }
                return onOpen?.let { target ->
                    {
                        open = false
                    }
                }
            }
        """.trimIndent()
        assertEquals(emptyList(), SourceScan.stateWritesInComposition(function))
    }

    @Test
    fun aValueWriteOfAStateOrAParameterInCompositionIsFound() {
        val function = """
            @Composable fun A(flag: MutableState<Int>) {
                val box = remember { mutableStateOf(1) }
                if (flag.value > 0) {
                    box.value = 2
                    flag.value += 1
                }
            }
        """.trimIndent()
        assertEquals(listOf(4, 5), SourceScan.stateWritesInComposition(function))
    }

    @Test
    fun aNamedArgumentWithTheNameOfAStateIsNotAWrite() {
        val function = """
            @Composable fun A() {
                var text by remember { mutableStateOf("") }
                Dialog(
                    text = { Text(text) },
                    title = null,
                )
            }
        """.trimIndent()
        assertEquals(emptyList(), SourceScan.stateWritesInComposition(function))
    }

    @Test
    fun aConstructionOfAPooledTypeIsFoundAtItsLine() {
        val source = listOf(
            "val a = 1",
            "val p = ClipPlayer(file)",
            "val g = FFmpegFrameGrabber(file)",
            "val i = SkiaImage.makeFromEncoded(bytes)",
            "val e = ExoPlayer.Builder(context)",
        ).joinToString("\n")
        assertEquals(listOf(2, 3, 4, 5), SourceScan.pooledConstructions(source))
    }

    @Test
    fun aPoolCallAWordInAStringAndAComparableNameAreNotFoundAsConstructions() {
        val source = listOf(
            "val p = Leases.player(file)",
            "val s = \"ClipPlayer(x)\"",
            "// ClipPlayer(x)",
            "val t = LoopClipPlayer(x)",
            "class ClipPlayer internal constructor(val file: String)",
        ).joinToString("\n")
        assertEquals(emptyList(), SourceScan.pooledConstructions(source))
    }

    @Test
    fun aSleepAndABareDelayInATestAreFoundAsCalls() {
        val source = listOf(
            "import kotlinx.coroutines.delay",
            "fun a() = Thread.sleep(5)",
            "fun b() = runBlocking { delay (5) }",
            "// Thread.sleep(5) delay(5)",
            "val s = \"delay(5) Thread.sleep\"",
            "override fun delay(ms: Long) = mockDelay(ms)",
        ).joinToString("\n")
        assertEquals(listOf(SourceScan.Use(2, "Thread.sleep"), SourceScan.Use(3, "delay")), SourceScan.testWaits(source))
    }

    @Test
    fun aDelayBelowRunTestIsVirtualTimeUnlessTheFileDrivesTheHarness() {
        val source = listOf(
            "import kotlinx.coroutines.test.runTest",
            "fun a() = runBlocking { delay(1) }",
            "fun b() = runTest {",
            "    delay(2)",
            "    Thread.sleep(3)",
            "}",
        ).joinToString("\n")
        assertEquals(listOf(2, 5), SourceScan.testWaits(source).map { it.line })
        assertEquals(listOf(2, 4, 5), SourceScan.testWaits("$source\nval h = Harness()").map { it.line })
    }

    @Test
    fun aReadOfARealClockInATestIsFound() {
        val source = listOf(
            "import app.fresence.client.SystemClock",
            "val a = Clock.System.now()",
            "val b = \"at \${System.nanoTime()}\"",
            "val c = measureTime { run() }",
            "val d = testTimeSource.measureTime { run() }",
            "val e: TimeSource.Monotonic.ValueTimeMark? = null",
            "val f = CoreEnv(SystemClock)",
            "// Instant.now() \"System.currentTimeMillis\"",
        ).joinToString("\n")
        assertEquals(
            listOf(2 to "Clock.System", 3 to "System.nanoTime", 4 to "measureTime", 7 to "SystemClock"),
            SourceScan.testClockReads(source).map { it.line to it.name },
        )
    }

    @Test
    fun aNewWaitAndANewClockReadTurnTheTestRulesRed() {
        val sources = listOf(ModuleSource("ui", "../../ui/screens/src/jvmTest/A.kt", "Thread.sleep(1)\nval at = Instant.now()\n"))
        assertEquals(
            listOf("../../ui/screens/src/jvmTest/A.kt:1: Thread.sleep(1) [ui/A.kt Thread.sleep: 1 found, 0 pinned]"),
            PinnedUses(sources, SourceScan::testWaits, emptyMap()).over(),
        )
        assertEquals(
            listOf("../../ui/screens/src/jvmTest/A.kt:2: val at = Instant.now() [ui/A.kt Instant.now: 1 found, 0 pinned]"),
            PinnedUses(sources, SourceScan::testClockReads, emptyMap()).over(),
        )
    }

    @Test
    fun aUseOverItsPinAndAPinOverItsUsesAreListed() {
        val sources = listOf(ModuleSource("ui", "A.kt", "Thread.sleep(1)\nThread.sleep(2)\n"))
        fun pinnedAt(count: Int) = PinnedUses(sources, SourceScan::testWaits, mapOf("ui" to "A.kt: Thread.sleep=$count"))
        assertEquals(emptyList(), pinnedAt(2).over() + pinnedAt(2).under())
        assertEquals(2, pinnedAt(1).over().size)
        assertEquals(listOf("ui/A.kt Thread.sleep: 3 pinned, 2 found"), pinnedAt(3).under())
    }

    @Test
    fun aFunctionIsMeasuredInCodeLinesEffectsAndParameters() {
        val source = """
            class Holder(val a: Int, val b: Map<String, Int>) {
                // a comment is no code line

                @Composable
                private fun <T : Any> ColumnScope.Page(items: Map<String, List<T>>, onDone: (Int, Int) -> Unit = { _, _ -> },) {
                    /* nor is this one */
                    LaunchedEffect(Unit) { return@LaunchedEffect }
                    DisposableEffect(items) {
                        onDispose { }
                    }
                    SideEffect { log("LaunchedEffect(") } // SideEffect {
                }

                fun short(): String =
                    "a"
                        .trim()

                fun last() = when (a) {
                    else -> b
                }
            }
        """.trimIndent()
        assertEquals(
            listOf("ColumnScope.Page 7 3 2", "short 3 0 0", "last 3 0 0", "Holder 1 0 2"),
            SourceScan.declared(source).map { "${it.name} ${it.lines} ${it.effects} ${it.parameters}" },
        )
    }

    private fun sheetHasField(vararg files: String): List<Boolean> =
        SourceScan.sheets(files.withIndex().associate { "F${it.index}.kt" to it.value }).map { it.hasField }

    @Test
    fun aFieldInTheSheetIsItsField() {
        val source = """
            fun Page() {
                FresenceSheet(onDismiss, withKeyboard = true) { OutlinedTextField(value) }
                FresenceSheet(onDismiss) { Text("TextField(") }
                TextField(value)
            }
        """.trimIndent()
        assertEquals(
            listOf(SourceScan.Sheet("A.kt", 2, "Page", true, true), SourceScan.Sheet("A.kt", 3, "Page", false, false)),
            SourceScan.sheets(mapOf("A.kt" to source)),
        )
    }

    @Test
    fun aFieldIsFollowedThroughCallsOfOtherFiles() {
        val sheet = "fun Page() = FresenceSheet(onDismiss) { One() }"
        val field = "@Composable\nfun ColumnScope.Name() = BasicTextField(value)"
        val two = "@Composable\nfun Two(x: () -> Unit) {\n    items.map(::Name)\n}"
        assertEquals(listOf(true), sheetHasField(sheet, "@Composable fun One() = Name()", field))
        assertEquals(listOf(true), sheetHasField(sheet, "@Composable fun One() {\n    Two {}\n}", two, field))
        assertEquals(listOf(false), sheetHasField(sheet, "@Composable fun One() = Unit", field))
    }

    @Test
    fun onlyWhatCanComposeAndIsVisibleIsFollowed() {
        val sheet = "fun Page() = FresenceSheet(onDismiss) { rows() }"
        val field = "@Composable fun Name() = TextField(value)"
        assertEquals(listOf(true), sheetHasField(sheet, "fun LazyListScope.rows() {\n    item { Name() }\n}", field))
        assertEquals(listOf(false), sheetHasField(sheet, "fun rows() {\n    Name()\n}", field))
        assertEquals(listOf(false), sheetHasField("$sheet\n@Composable private fun rows() = Unit", "@Composable fun rows() = TextField(value)"))
        assertEquals(listOf(false), sheetHasField(sheet, "@Composable private fun rows() = TextField(value)"))
    }

    @Test
    fun aRecursivePairEndsAndAnyFunctionOfTheNameCounts() {
        val sheet = "fun Page() = FresenceSheet(onDismiss) { Ping() }"
        val pair = "@Composable fun Ping() {\n    Pong()\n}\n@Composable fun Pong() {\n    Ping()\n}"
        assertEquals(listOf(false), sheetHasField(sheet, pair))
        assertEquals(listOf(true), sheetHasField(sheet, pair, "@Composable fun Pong() = TextField(value)"))
    }

    @Test
    fun aFieldOfANestedDialogOrSheetBelongsToThatWindow() {
        val source = """
            fun Page() {
                FresenceSheet(onDismiss) {
                    Rename()
                    FresenceDialog(onDismiss, text = { OutlinedTextField(value) }) {}
                    FresenceSheet(onDismiss) { TextField(value) }
                }
            }
            @Composable fun Rename() {
                AlertDialog(onDismiss, content = { TextField(value) })
            }
        """.trimIndent()
        assertEquals(listOf(false, true), sheetHasField(source))
    }

    @Test
    fun aSlotOfASheetWrapperTakesTheFieldFromItsCallers() {
        val wrapper = """
            fun Menu(onDone: () -> Unit, content: @Composable () -> Unit) {
                FresenceSheet(onDone) { content() }
            }
        """.trimIndent()
        val outer = "fun Titled(body: @Composable () -> Unit) {\n    Menu(done) { body() }\n}"
        assertEquals(listOf(false), sheetHasField(wrapper, "fun A() {\n    Menu(done) { Text(name) }\n}"))
        assertEquals(listOf(true), sheetHasField(wrapper, "fun A() {\n    Menu(done) { TextField(value) }\n}"))
        assertEquals(listOf(true), sheetHasField(wrapper, outer, "fun A() {\n    Titled { TextField(value) }\n}"))
    }

    @Test
    fun anExpressionBodyAndAPlainVariableAreNotFound() {
        assertEquals(emptyList(), SourceScan.stateWritesInComposition("@Composable fun A() = Box {}"))
        assertEquals(emptyList(), SourceScan.stateWritesInComposition("@Composable fun A() {\n    var n = 1\n    n = 2\n}\n"))
    }
}
