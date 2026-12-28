package app.fresence.archtest

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PerformanceRulesTest {
    @Test
    fun aFrameRepeatsNoWork() = assertRules(
        "two arrays with the same content are never equal, so each run draws and decodes again: pass okio.ByteString or a list" to arrays.over(),
        "a new ColorScheme is never equal to the last one, so everything below MaterialTheme runs again: put the copy into remember" to schemes.over(),
        "an animated value read in composition runs the function on every frame: read it in a lambda of layout, graphicsLayer or draw" to animated.over(),
        "a read or a decode on the main thread drops frames: the platform does both on its own thread, call PhotoSources.decode" to decodes.over(),
    )

    @Test
    fun aPinIsDeletedWithItsUse() =
        assertEquals(emptyList(), listOf(arrays, schemes, animated, decodes).flatMap { it.under() }, "the use is gone, lower or delete its pin")

    @Test
    fun findsAnArrayParameterOfAComposableOnly() {
        val source = """
            @Composable
            private fun Photo(name: String, bytes: ByteArray?) {
                Text(name)
            }

            @Composable
            fun Name(name: String, onPick: (Int) -> Unit) {
                val sizes = IntArray(2)
            }

            fun decode(bytes: ByteArray) = bytes.size
        """.trimIndent()
        assertEquals(listOf(SourceScan.Use(2, "Photo.ByteArray")), SourceScan.composableArrayParameters(source))
    }

    @Test
    fun findsASchemeCopyOutsideRememberOnly() {
        val source = """
            @Composable
            fun Plain(colors: ColorScheme) {
                val kept = remember(colors) { colors.copy(primary = colors.surface) }
                MaterialTheme(colorScheme = colors.copy(onSurface = colors.primary)) { Text("", color = colors.primary.copy(alpha = 0.5f)) }
            }

            fun mixed(colors: ColorScheme) = colors.copy(primary = colors.surface)
        """.trimIndent()
        assertEquals(listOf(SourceScan.Use(4, "Plain.copy")), SourceScan.schemeCopiesOutsideRemember(source))
    }

    @Test
    fun findsADecodeOutsideABackgroundBlockOnly() {
        val source = """
            import org.jetbrains.compose.resources.decodeToImageBitmap

            suspend fun photo(source: Source) = withContext(Dispatchers.Default) {
                source.readByteArray().decodeToImageBitmap()
            }

            fun still(bytes: ByteArray) = bytes.decodeToImageBitmap()
        """.trimIndent()
        assertEquals(listOf(SourceScan.Use(7, "still.decodeToImageBitmap")), SourceScan.decodesOutsideABackgroundBlock(source))
    }

    @Test
    fun findsAnAnimatedReadInCompositionOnly() {
        val source = """
            @Composable
            fun Row(open: Boolean) {
                val shown by animateFloatAsState(if (open) 1f else 0f)
                val gap by animateDpAsState(if (open) 8.dp else 0.dp)
                Box(Modifier.graphicsLayer { alpha = shown }.heightOf { gap })
            }

            @Composable
            fun Column(open: Boolean) {
                val gap by animateDpAsState(if (open) 8.dp else 0.dp)
                Box { Spacer(Modifier.height(gap)) }
            }

            @Composable
            fun Plate(low: Boolean) {
                val tone by shownColor(if (low) Red else Green, Motion.vinylSwap())
                Text("", color = tone)
            }
        """.trimIndent()
        assertEquals(listOf(SourceScan.Use(11, "Column.gap"), SourceScan.Use(17, "Plate.tone")), SourceScan.animatedReadsInComposition(source))
    }

    @Test
    fun theDeviceKeyIsDerivedInNativeCode() {
        val inJava = mainSourceFiles().filter { "com.google.crypto.tink.subtle.Ed25519" in it.readText() }.map { it.name }
        assertEquals(emptyList(), inJava, "Tink builds its curve table with BigInteger, 0.4 s of a cold start on a phone: call app.fresence.mls.ed25519*")
    }

    @Test
    fun everyFontIsStoredInTheApkUncompressed() {
        val build = File(moduleDir("androidApp"), "build.gradle.kts").readText()
        val fonts = moduleNames.map { File(moduleDir(it), "src/commonMain/composeResources/font") }.flatMap { it.listFiles().orEmpty().toList() }
        val packed = fonts.filterNot { "noCompress += \"${it.extension}\"" in build }.map { it.name }
        assertTrue(fonts.isNotEmpty())
        assertEquals(emptyList(), packed, "Android inflates a compressed font on the main thread for every weight and width the app asks for")
    }

    @Test
    fun theStringTablesAreStoredInTheApkUncompressed() {
        val build = File(moduleDir("androidApp"), "build.gradle.kts").readText()
        assertTrue("noCompress += \"cvr\"" in build, "every string is read at its offset: Android inflates a compressed table up to it each time")
    }

    @Test
    fun sharedShapesAreBuiltAtTheirFirstUse() {
        val declared = Regex("""^(private |internal )*val \w+[^=]*= (?!lazy).*\b(RoundedPolygon\.\w+\(|PathParser\(|MaterialShapes\.)""")
        val listed = Regex("""^    MaterialShapes\.\w+,""")
        val eager = mainSourceFiles().flatMap { file ->
            val lines = SourceScan.blank(file.readText()).lines()
            lines.indices.filter { declared.containsMatchIn(lines[it]) || listed.containsMatchIn(lines[it]) }.map { "${file.name}:${it + 1}" }
        }
        assertEquals(emptyList(), eager, "a file's top-level shapes are all built in the frame that first touches the file: wrap each in lazy or a lambda")
    }

    @Test
    fun everyStateFlowSharesOneApplyObserver() = assertRules(
        "each runtime snapshotFlow adds an observer that every frame runs, a room holds hundreds: import app.fresence.uikit.snapshot.snapshotFlow" to
            lineMatches(mainSourceFiles(), ownApplyObserver, allowed = { it.name == "SnapshotFlow.kt" }),
    )

    @Test
    fun aKeyedSwapGoesThroughKeyedContent() {
        val direct = mainSourceFiles().filterNot { it.name == "KeyedContent.kt" }.flatMap { file ->
            SourceScan.callsWithArgument(file.readText(), "AnimatedContent", "contentKey").map { "${file.name}:$it" }
        }
        assertEquals(emptyList(), direct, "with contentKey it recomposes without end on a stopped screen: call app.fresence.uikit.motion.KeyedContent")
    }

    @Test
    fun findsACallWithTheArgumentOnly() {
        val source = """
            fun swaps() {
                AnimatedContent(line, transitionSpec = { cut() }) { Text(it, contentKey = 1) }
                transition.AnimatedContent(
                    transitionSpec = { cut() },
                    contentKey = { it.source },
                ) { Text(it) }
                KeyedContent(line, contentKey = { it.source }) { Text(it) }
            }
        """.trimIndent()
        assertEquals(listOf(3), SourceScan.callsWithArgument(source, "AnimatedContent", "contentKey"))
    }

    @Test
    fun theAndroidCompileProfileCoversEveryOwnPackage() {
        val profile = File(moduleDir("androidApp"), "src/main/baselineProfiles/app.txt").readLines()
        val roots = mainSourceFiles().mapNotNull { file -> file.useLines { lines -> lines.firstOrNull { it.startsWith("package ") } } }
            .map { it.removePrefix("package ").split('.').take(2).joinToString("/") }
            .toSet() + "fresence"
        val missing = roots.filterNot { "L$it/**;" in profile && "HSPL$it/**;->**(**)**" in profile }
        assertEquals(emptyList(), missing, "code outside the compile profile is interpreted after an install and drops frames on the first open")
    }
}

private val ownApplyObserver = Regex("""androidx\.compose\.runtime\.(snapshotFlow|SnapshotFlowManager)\b|\bregisterApplyObserver\b""")

private val mainSources by lazy { moduleSources { it == "main" || it.endsWith("Main") } }

private val arrays by lazy { PinnedUses(mainSources, SourceScan::composableArrayParameters, emptyMap()) }

private val schemes by lazy { PinnedUses(mainSources, SourceScan::schemeCopiesOutsideRemember, emptyMap()) }

private val animated by lazy { PinnedUses(mainSources, SourceScan::animatedReadsInComposition, animatedReadsToday) }

private val decodes by lazy { PinnedUses(mainSources.filter { "/commonMain/" in it.path }, SourceScan::decodesOutsideABackgroundBlock, decodesToday) }

// Animated values still read in composition. A count only falls.
private val animatedReadsToday = mapOf(
    "card" to """
        BatteryWidget.kt: batteryFill.alpha=1 BatteryValue.color=1
        MediaStage.kt: PlaybackFailedPill.fade=1
        ThumbStrip.kt: Arrow.seen=1
        Tiles.kt: WidgetTile.closedInset=1 WidgetTile.onPicture=1
        ViewerChrome.kt: ViewerChrome.meterRow=1 ViewerMediaSpace.below=1
    """,
    "screens" to """
        AvatarCropScreen.kt: AvatarCropScreen.plate=1
        ClipControls.kt: FlashButton.fill=1
        ClipFab.kt: ClipFab.fill=1 ClipFab.ink=1
        ClipLevel.kt: ClipTopRow.timerColor=1
        ClipRecording.kt: ClipOverlay.litAmount=1
        FactoryStage.kt: TileBox.height=1 TileBox.width=1
        Feedback.kt: AttachChip.container=1 AttachChip.content=1 AttachChip.edge=1
        MediaMenu.kt: PhotoFab.fill=1 PhotoFab.ink=1
        OfferTicket.kt: AnswerButton.containerColor=1
        Preferences.kt: AppIconChoice.card=1 AppIconChoice.label=1
        RoomPage.kt: inviteItems.container=1 leaveItem.container=1 memberItems.container=1 Tile.fill=1
        RoomPanel.kt: MuteButton.disc=1
        SecurityScreen.kt: CardView.sealing=1
        Stage.kt: Packet.background=1 Packet.foreground=1
        StickerToolbar.kt: StickButton.container=1 StickButton.content=1
        Tones.kt: ToneCell.ring=1
    """,
)

// An avatar is at most 12 KB and is decoded once; the default of PhotoSources.decode is for the web and for tests, the demo has no main thread to spare.
private val decodesToday = mapOf(
    "demo" to "SampleAgent.kt: withPicture.decodeToImageBitmap=1",
    "screens" to """
        Avatar.kt: rememberAvatarImage.decodeToImageBitmap=1
        Platform.kt: decode.decodeToImageBitmap=1 decode.readByteArray=1
    """,
)
