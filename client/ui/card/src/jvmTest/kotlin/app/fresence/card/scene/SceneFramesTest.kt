package app.fresence.card.scene

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.CanvasTile
import app.fresence.card.tile.DrawnScene
import app.fresence.card.tile.WidgetTile
import app.fresence.media.LocalMediaHost
import app.fresence.media.MediaHost
import app.fresence.media.StillDrawing
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.ResolvedElement
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.framesRequested
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.traceFrames
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTouches
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import fresence.content.v1.CanvasFill
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.ElementRef
import fresence.content.v1.Glyph
import fresence.content.v1.GlyphSet
import fresence.content.v1.Num
import fresence.content.v1.Outline
import fresence.content.v1.Place
import fresence.content.v1.SceneBack
import fresence.content.v1.SceneCanvas
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneGroup
import fresence.content.v1.SceneNode
import fresence.content.v1.SceneShape
import fresence.content.v1.SceneText
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.IRect
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.scene.Num as PlayedNum
import app.fresence.card.scene.SceneNode as PlayedNode
import fresence.content.v1.Scene as WireScene
import fresence.content.v1.SceneTile as WireSceneTile
import fresence.content.v1.TileSize as ArtSize

private const val APPEAR_MS = 2_000L
private const val CANVAS_BYTES = 20 * 20 * 4
private const val RUSSIAN = "Ноутбук Жени"
private const val SIZE = 100f
private const val WINDOW_MS = 5_000L
private const val PAST_LIMIT_MS = 20_000L
private const val WALL = 1_000_000L
private const val CALM = """{"nodes":[{"k":"shape","id":"a","x":36,"y":36,"fill":"primary"}]}"""
private const val LIVING = """{"nodes":[{"k":"shape","id":"a","x":{"loop":[20,120],"s":2},"y":36,"fill":"primary"}]}"""
private const val TIMER = """{"nodes":[{"k":"text","id":"t","x":8,"y":40,"text":"{until:9000000:ms}","fill":"onSurface"}]}"""

private object AnimationsOff : MotionDurationScale {
    override val scaleFactor = 0f
}

private const val TURN_TAG = "turning"
private const val SETTLE_MS = 1_500L
private const val SEED = 7
private const val REPLAY_CLOCK_MS = 600_000L
private val Cup = Offset(116f, 36f)
private val Beside = Offset(40f, 60f)

private fun line(id: String, text: String, x: Float, tap: Tap? = null) =
    SceneNode(id = id, x = Num(value_ = x), y = Num(value_ = 40f), fill = "onSurface", text = SceneText(text = text), tap = tap)

private fun turning(count: Int) = checkNotNull(
    sceneOf(
        WireScene(
            nodes = listOf(line("t", "Front $count", 8f), line("cup", "Cup", 104f, Tap(act = "cup"))),
            back = SceneBack(plate = "primaryContainer", nodes = listOf(line("t", "Back $count", 60f))),
        ),
    ),
)

@OptIn(ExperimentalTestApi::class)
private class Turning(private val test: ComposeUiTest) {
    var count by mutableIntStateOf(1)
    var away by mutableStateOf(false)
    var acts = 0
    lateinit var scroll: ScrollState

    fun show(motion: Boolean = true) = with(test) {
        mainClock.autoAdvance = false
        setContent {
            scroll = rememberScrollState()
            CompositionLocalProvider(LocalTileMotion provides motion) {
                MaterialTheme {
                    Column(Modifier.size(200.dp, 250.dp).verticalScroll(scroll)) {
                        Spacer(Modifier.height(90.dp))
                        SceneTile(
                            remember(count) { turning(count) },
                            Modifier.testTag(TURN_TAG).offset(x = if (away) 5_000.dp else 0.dp).size(152.dp, 72.dp),
                            wallMs = { WALL + mainClock.currentTime },
                            words = { face -> face.spokenTexts(WALL).joinToString(" ") },
                            onTap = { acts++ },
                        )
                        Spacer(Modifier.height(160.dp))
                    }
                }
            }
        }
        mainClock.advanceTimeBy(APPEAR_MS)
    }

    fun tap(at: Offset = Beside) {
        test.onNodeWithTag(TURN_TAG).performTouchInput { click(at) }
        test.mainClock.advanceTimeBy(64)
    }

    fun turned(): Boolean = test.onAllNodesWithContentDescription("Back $count").fetchSemanticsNodes().isNotEmpty()
}

private const val RED = 0xFFFF0000.toInt()
private const val GREEN = 0xFF00FF00.toInt()
private const val BLUE = 0xFF0000FF.toInt()

private fun bitmap(color: Int, middle: Int = color) = Bitmap().apply {
    allocN32Pixels(30, 10)
    erase(color)
    erase(middle, IRect.makeXYWH(10, 0, 10, 10))
}

private class Recorded : Interceptor {
    val requests = CopyOnWriteArrayList<String>()
    val later = CompletableDeferred<Unit>()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val file = chain.request.data.toString()
        requests += file
        if (file == "later") later.await()
        val image = if (file == "later") bitmap(BLUE) else bitmap(RED, middle = GREEN)
        return SuccessResult(image.asImage(), chain.request, DataSource.MEMORY)
    }
}

@OptIn(DelicateCoilApi::class)
private fun recordedLoads() = Recorded().also { loads ->
    SingletonImageLoader.setUnsafe { context ->
        ImageLoader.Builder(context).interceptorCoroutineContext(Dispatchers.Unconfined).components { add(loads) }.build()
    }
}

private fun picture(file: String?, saturation: Float = 1f) = Scene(
    width = 72f,
    height = 72f,
    plate = "#000000",
    nodes = listOf(
        PlayedNode(
            id = "art",
            kind = NodeKind.PICTURE,
            nums = mapOf(
                "x" to PlayedNum.Rest(36f),
                "y" to PlayedNum.Rest(36f),
                "w" to PlayedNum.Rest(72f),
                "saturation" to PlayedNum.Rest(saturation),
            ),
            words = emptyMap(),
            lists = emptyMap(),
            children = emptyList(),
            clip = null,
            file = file,
        ),
    ),
)

private const val COVERED = """{"plate":"#ffffff","nodes":[{"k":"shape","id":"night","x":76,"y":36,"w":200,"h":200,"fill":"#101014"}]}"""
private const val FILLED =
    """{"w":312,"h":72,"plate":"#ffffff",""" +
        """"nodes":[{"k":"shape","id":"night","x":156,"y":36,"w":312,"h":72,"shape":"round:1:0","fill":"#101014"}]}"""
private val Ground = Color(0xFF211E26)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.lightest(tag: String): Color {
    val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
    var lightest = Color.Black
    for (x in 0 until pixels.width) {
        for (y in 0 until pixels.height) if (pixels[x, y].red > lightest.red) lightest = pixels[x, y]
    }
    return lightest
}

private fun Color.toArgbInt() = (0xFF shl 24) or ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class SceneFramesTest {
    @AfterTest
    fun tearDown() {
        canvasHosts.remove(Unit)
        SingletonImageLoader.reset()
    }

    private fun ComposeUiTest.seen(x: Float = 0.5f): Color {
        val pixels = onNodeWithTag("tile").captureToImage().toPixelMap()
        return pixels[(pixels.width * x).toInt(), pixels.height / 2]
    }

    private fun ComposeUiTest.show(json: String, motion: Boolean = true, tile: Modifier = Modifier) {
        val scene = parseScene(json)
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAnimationLimit provides 15.seconds, LocalTileMotion provides motion) {
                MaterialTheme { SceneTile(scene, tile.size(152.dp, 72.dp), wallMs = { WALL + mainClock.currentTime }) }
            }
        }
        mainClock.advanceTimeBy(APPEAR_MS)
    }

    @Test
    fun aDarkTileShowsNoLightHairlineFromItsPlateAlongTheRoundedEdge() = runComposeUiTest {
        val scene = parseScene(COVERED)
        setContent {
            MaterialTheme {
                Column(Modifier.testTag("card").background(Ground)) {
                    val tile = Modifier.padding(8.dp).size(152.dp, 72.dp).clip(RoundedCornerShape(24.dp))
                    SceneTile(scene, tile)
                    SceneStill(scene, tile)
                }
            }
        }
        val lightest = lightest("card")
        assertTrue(lightest.red <= Ground.red + 1.5f / 255, "the plate shows through at the edge: $lightest")
    }

    @Test
    fun aCellOfSlightlyAnotherShapeThanItsSceneShowsNoPlateAlongTheStraightEdges() = runComposeUiTest {
        val scene = parseScene(FILLED)
        setContent { MaterialTheme { SceneStill(scene, Modifier.testTag("tile").size(344.dp, 80.dp)) } }
        val lightest = lightest("tile")
        assertTrue(lightest.red <= Ground.red, "the plate shows along an edge: $lightest")
    }

    @Test
    fun aCalmSceneRequestsNoFrame() = runComposeUiTest {
        show(CALM)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aLivingSceneStopsRequestingFramesPastTheAnimationLimit() = runComposeUiTest {
        show(LIVING)
        assertTrue(framesRequested(WINDOW_MS) > 0, "the scene does not move")
        mainClock.advanceTimeBy(PAST_LIMIT_MS)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun freshDataDoesNotStartTheAnimationLimitAgain() = runComposeUiTest {
        var x by mutableIntStateOf(20)
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAnimationLimit provides 15.seconds) {
                MaterialTheme { SceneTile(remember(x) { parseScene(LIVING.replace("[20,", "[$x,")) }, Modifier.size(152.dp, 72.dp)) }
            }
        }
        repeat(3) {
            mainClock.advanceTimeBy(PAST_LIMIT_MS / 2)
            x += 1
        }
        mainClock.advanceTimeBy(APPEAR_MS)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aRefusedCanvasShowsTheTilesNameInItsPlace() = runComposeUiTest {
        setContent { MaterialTheme { CanvasTile(CanvasPicture.Refused("over the bounds"), "Moon phase", Modifier.size(152.dp, 72.dp)) } }
        onNodeWithText("Moon phase").assertExists()
    }

    @Test
    fun aLivingSceneOffScreenRequestsNoFrame() = runComposeUiTest {
        show(LIVING, tile = Modifier.offset(y = 5_000.dp))
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aLivingSceneOnAStillCardRequestsNoFrame() = runComposeUiTest {
        show(LIVING, motion = false)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aLivingSceneWithAnimationsOffRequestsNoFrame() = runComposeUiTest(effectContext = AnimationsOff) {
        show(LIVING)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aTimerAsksForAboutOneFrameASecond() = runComposeUiTest {
        show(TIMER)
        val frames = framesRequested(WINDOW_MS)
        assertTrue(frames in 4..11, "$frames frames in 5 s")
    }

    @Test
    fun ofThreeLivingTilesOnACardOneMoves() = runComposeUiTest {
        val scene = parseScene(LIVING)
        val card = LivingTiles()
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLivingTiles provides card) {
                MaterialTheme {
                    Column { repeat(3) { SceneTile(scene, Modifier.testTag("$it").size(152.dp, 72.dp)) } }
                }
            }
        }
        mainClock.advanceTimeBy(APPEAR_MS)
        fun pixels(tile: Int): List<Int> {
            val map = onNodeWithTag("$tile").captureToImage().toPixelMap()
            return List(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
        }
        val before = List(3, ::pixels)
        mainClock.advanceTimeBy(700)

        assertEquals(1, List(3) { pixels(it) != before[it] }.count { it })
    }

    @Test
    fun aTapTurnsToTheBackTheNextReturnsAndANodeWithAnActKeepsIt() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        tile.tap(Cup)
        assertEquals(1, tile.acts)
        assertTrue(!tile.turned())

        tile.tap()
        assertTrue(tile.turned())
        onNodeWithContentDescription("Back 1").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        onNodeWithContentDescription("Cup").assertDoesNotExist()

        tile.tap(Cup)
        assertTrue(!tile.turned())
        assertEquals(1, tile.acts)
    }

    @Test
    fun theBackStaysSixSecondsAfterTheLastTouchWithoutAFrameAndNewDataDoesNotTurnIt() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        tile.tap()
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0, framesRequested(4_000))
        tile.count = 2
        mainClock.advanceTimeBy(300)
        assertTrue(tile.turned(), "new data turned the tile")

        onNodeWithTag(TURN_TAG).performTouchInput { down(Beside) }
        mainClock.advanceTimeBy(8_000)
        assertTrue(tile.turned(), "the tile turned under a finger")
        onNodeWithTag(TURN_TAG).performTouchInput {
            moveTo(Offset(-60f, -60f))
            up()
        }
        mainClock.advanceTimeBy(5_800)
        assertTrue(tile.turned(), "the back left early")
        mainClock.advanceTimeBy(400)
        assertTrue(!tile.turned(), "the back did not leave")
        assertEquals(0, tile.acts)
    }

    @Test
    fun aTileThatLeftTheScreenComesBackWithItsFront() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        tile.tap()
        tile.away = true
        mainClock.advanceTimeBy(500)
        tile.away = false
        mainClock.advanceTimeBy(500)
        assertTrue(!tile.turned())
    }

    @Test
    fun aScrollThatStartsOnATargetNeitherRunsNorTurns() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        for (from in listOf(Cup, Beside)) {
            onNodeWithTag(TURN_TAG).performTouchInput { swipe(from, from - Offset(0f, 50f), 200) }
            mainClock.advanceTimeBy(SETTLE_MS)
        }
        assertTrue(tile.scroll.value > 0, "the list did not scroll")
        assertEquals(0, tile.acts)
        assertTrue(!tile.turned())
    }

    @Test
    fun aTapDuringAMorphCountsOnce() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        tile.count = 2
        mainClock.advanceTimeBy(48)
        tile.tap(Cup)
        assertEquals(1, tile.acts)
        tile.tap()
        tile.tap()
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(!tile.turned())
        assertEquals(1, tile.acts)
    }

    @Test
    fun withMotionOffTheTurnIsACut() = runComposeUiTest(effectContext = AnimationsOff) {
        val tile = Turning(this).apply { show() }
        tile.tap()
        assertTrue(tile.turned())
        assertEquals(0, framesRequested(2_000))
    }

    @Test
    fun aTurnThereAndBackShowsNoBlankFrameAndNoJump() = runComposeUiTest {
        Turning(this).show()
        val trace = traceFrames(120, tags = listOf(TURN_TAG), pixels = true) { frame ->
            if (frame == 2 || frame == 60) onNodeWithTag(TURN_TAG).performTouchInput { click(Beside) }
        }
        val region = trace.regionOf(TURN_TAG)
        trace.assertNoPop("turn there", region, 2..59)
        trace.assertNoPop("turn back", region, 60..120)
        for (frame in 0..120) assertTrue(trace.patchOf(region, frame).distinct().size > 1, "frame $frame is blank")
    }

    @Test
    fun twitchyTapsHoldsAndScrollsEndOnTheSideTheLastOneAskedFor() = runComposeUiTest {
        val tile = Turning(this).apply { show() }
        val random = Random(twitchySeed(SEED))
        var turned = false
        var acts = 0
        var idle = 0L
        fun pass(ms: Long) {
            mainClock.advanceTimeBy(ms)
            idle += ms
            if (idle >= 6_000) turned = false
        }
        repeat(twitchyTouches(60)) { step ->
            val at = if (random.nextBoolean()) Cup else Beside
            val node = onNodeWithTag(TURN_TAG)
            when (random.nextInt(6)) {
                0, 1, 2 -> {
                    node.performTouchInput { click(at) }
                    if (at == Cup && !turned) acts++ else turned = !turned
                    idle = 0
                }

                3 -> {
                    node.performTouchInput { down(at) }
                    mainClock.advanceTimeBy(random.nextLong(600, 7_000))
                    node.performTouchInput {
                        moveTo(Offset(-60f, -60f))
                        up()
                    }
                    idle = 0
                }

                4 -> {
                    val to = at - Offset(0f, if (tile.scroll.value > 30) -50f else 50f)
                    node.performTouchInput { swipe(at, to, 100) }
                    idle = 0
                    pass(100)
                }

                else -> tile.count++
            }
            pass(if (random.nextInt(8) == 0) 7_000 else random.nextLong(32, 300))
            if (idle in 5_000..7_000) pass(2_000)
            assertEquals(turned, tile.turned(), "side after step $step")
            assertEquals(acts, tile.acts, "acts after step $step")
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0, framesRequested(2_000))
    }

    @Test
    fun russianTextOfASceneIsNotLeftToAFontOfTheHost() = runComposeUiTest {
        var drawn = 0f
        var shipped = 0f
        setContent {
            val measure = rememberSceneMeasure()
            val measurer = rememberTextMeasurer()
            val style = TextStyle(
                fontFamily = fresenceTypography().bodyMedium.fontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = SIZE.sp,
            )
            val line = measurer.measure(RUSSIAN, style, softWrap = false, maxLines = 1, density = Density(1f))
            drawn = measure(RUSSIAN, "body")
            shipped = (line.getLineRight(0) - line.getLineLeft(0)) / SIZE
        }
        waitForIdle()

        assertEquals(shipped, drawn, 0.001f)
    }

    @Test
    fun aFriendsSceneHoldsNoPictureAndRequestsNothing() = runComposeUiTest {
        val loads = recordedLoads()
        val unknownBody = "9a060968747470733a2f2f78".decodeHex()
        val wire = sceneOf(WireScene(nodes = listOf(SceneNode(id = "art", unknownFields = unknownBody))))!!
        val custom = parseScene("""{"nodes":[{"k":"picture","id":"art","file":"/etc/passwd","w":72}]}""")
        setContent {
            SceneTile(wire, Modifier.size(72.dp))
            SceneTile(custom, Modifier.size(72.dp))
        }
        waitForIdle()

        assertEquals(emptyList(), wire.nodes)
        assertEquals(emptyList(), custom.nodes)
        assertEquals(emptyList<String>(), loads.requests.toList())
    }

    @Test
    fun theCoverIsCroppedAndTheOldOneStaysUntilTheNewOneHasLoaded() = runComposeUiTest {
        val loads = recordedLoads()
        var scene by mutableStateOf(picture("first"))
        setContent { SceneTile(scene, Modifier.size(72.dp).testTag("tile")) }
        waitForIdle()
        assertEquals(GREEN, seen().toArgbInt())
        assertEquals(GREEN, seen(0.15f).toArgbInt(), "the sides of a wide picture are cut off")

        scene = picture("later")
        waitForIdle()
        assertTrue("later" in loads.requests)
        assertEquals(GREEN, seen().toArgbInt())

        loads.later.complete(Unit)
        waitForIdle()
        assertEquals(BLUE, seen().toArgbInt())

        scene = picture("later", saturation = 0f)
        waitForIdle()
        assertTrue(seen().let { abs(it.red - it.blue) < 0.02f }, "${seen()}")
    }

    @Test
    fun aNewFileUnderTheSameNodeCrossFades() {
        val player = ScenePlayer(SceneTexts(TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr), emptyMap()))
        val painters = mapOf("first" to ColorPainter(Color.Red), "second" to ColorPainter(Color.Blue))
        fun show(file: String) {
            player.show(picture(file), lightColorScheme(), 0L)
            player.hang(painters, animate = true)
        }
        fun drawn(): Color {
            val image = ImageBitmap(72, 72)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(72f, 72f)) { player.draw(this) }
            return image.toPixelMap()[36, 36]
        }

        show("first")
        assertEquals(Color.Red, drawn())
        show("second")
        assertEquals(Color.Red, drawn())
        repeat(8) { player.step(1f / 60f, true, 0L) }
        val between = drawn()
        assertTrue(between.red > 0.1f && between.blue > 0.1f, "$between")
        repeat(120) { player.step(1f / 60f, true, 0L) }
        assertEquals(Color.Blue, drawn())
        assertTrue(!player.settling)
    }

    @Test
    fun twelveIsNotReadAsOneAndTwoButARunningTimeKeepsItsWidth() = runComposeUiTest {
        var shipped: SceneTexts? = null
        setContent { shipped = rememberSceneTexts() }
        waitForIdle()
        val own = checkNotNull(shipped)

        fun drawn(text: String, wallMs: Long = 0L): Float {
            val player = ScenePlayer(own).apply { show(title(text, lines = 0), lightColorScheme(), 0L, animate = false) }
            val live = checkNotNull(player.roots.single().text)
            var width = 0f
            own.place(live, player.roots.single(), 1f, 1f, SceneTime(wallMs = wallMs)) { layout, _, scale, _ ->
                width = (layout.getLineRight(0) - layout.getLineLeft(0)) * scale
            }
            return width
        }

        assertTrue(drawn("12") < drawn("00") - 0.5f, "12 is ${drawn("12")}, two equal slots are ${drawn("00")}")
        val running = "{since:0:ms}"
        val widths = (1..8).map { drawn(running, it * (11 * 60 + 11) * 1000L) }
        assertTrue(widths.max() - widths.min() < 0.05f, "a running time changes its width: $widths")
        assertTrue(drawn("11:11") < drawn(running, (11 * 60 + 11) * 1000L) - 0.5f, "a text that stands still shares no layout with a running one")
    }

    private val canvasOutlines = listOf(Outline(verbs = "MLLLZ", steps = listOf(0, 0, 100, 0, 0, 100, -100, 0)))
    private val canvasColors = lightColorScheme()

    private fun at(value: Float) = Num(value_ = value)

    private fun canvas(color: String, commands: Int): SceneCanvas {
        val fill = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = color)))
        return SceneCanvas(w = 20f, h = 20f, ops = List(commands) { fill })
    }

    private fun ComposeUiTest.showCanvas(color: () -> String, commands: Int) = setContent {
        val drawing = SceneNode(x = at(40f), y = at(30f), canvas = canvas(color(), commands))
        val above = SceneNode(x = at(33f), y = at(23f), fill = "#0000ff", shape = SceneShape(shape = "rect", w = at(4f), h = at(4f)))
        Drawing(WireScene(width = 152f, height = 72f, nodes = listOf(drawing, above)))
    }

    @Composable
    private fun Drawing(wire: WireScene) {
        MaterialTheme(canvasColors) {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalNow provides remember { mutableStateOf(Instant.fromEpochSeconds(0)) }) {
                Box(Modifier.size(152.dp, 72.dp).testTag("tile")) { DrawnScene(Widget(label = "Sunset"), assertNotNull(sceneOf(wire, canvasOutlines))) }
            }
        }
    }

    private fun ComposeUiTest.awaitReplay(pictures: CanvasPictures, color: String, commands: Int) {
        val key = CanvasKey(canvas(color, commands), canvasOutlines, canvasColors, 1f, "test")
        mainClock.advanceTimeUntil(timeoutMillis = REPLAY_CLOCK_MS) {
            val kept = pictures.kept(key) != null
            // The replay posts its picture back before it leaves its one thread.
            runBlocking(CanvasDispatchers.replay) {}
            kept
        }
    }

    private fun ComposeUiTest.pixel(x: Int, y: Int): Color = onNodeWithTag("tile").captureToImage().toPixelMap()[x, y]

    @Test
    fun aCanvasIsDrawnAboutItsCentreUnderTheNodesAfterIt() = runComposeUiTest {
        val pictures = CanvasPictures(SkiaCanvasReplayer, disk = null)
        canvasHosts[Unit] = CanvasHost(pictures, "test")
        var color by mutableStateOf("#ff0000")
        // Enough commands for the bytes to pass the bound of a whole scene.
        showCanvas({ color }, commands = 1000)
        awaitReplay(pictures, "#ff0000", commands = 1000)
        assertEquals(Color.Red, pixel(38, 28))
        assertNotEquals(Color.Red, pixel(45, 35))
        assertNotEquals(Color.Red, pixel(27, 25))
        assertEquals(Color.Blue, pixel(33, 23))

        color = "#00ff00"
        awaitReplay(pictures, "#00ff00", commands = 1000)
        assertEquals(Color.Green, pixel(38, 28))
        canvasHosts.remove(Unit)
    }

    private fun ComposeUiTest.showCardCanvas(room: RoomId, owner: AccountId?, slot: CanvasSlot) {
        val node = SceneNode(x = at(40f), y = at(30f), canvas = canvas("#ff0000", 1))
        val whole = WireScene(width = 152f, height = 72f, nodes = listOf(node))
        val art = TileArt(sizes = listOf(ArtSize(cols = 2, rows = 1, scene = whole)), outlines = canvasOutlines)
        val drawing = SceneDrawing(
            tile = "cup",
            scene = whole.copy(nodes = emptyList()),
            observed_at = java.time.Instant.EPOCH,
            cols = 2,
            rows = 1,
        )
        val element = checkNotNull(sceneElement("cup", listOf(drawing)))
        val at = Instant.fromEpochSeconds(0)
        val shown = WidgetState.Shown(mapOf(element.id to ResolvedElement(DeviceId("d".encodeUtf8()), element, at, stale = false)), at, false)
        val widget = Widget(label = "Cup", place = Place(cols = 2, rows = 1), scene = WireSceneTile(ref = ElementRef(element = element.id)))
        setContent {
            MaterialTheme(canvasColors) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f),
                    LocalNow provides mutableStateOf(at),
                    LocalLivingTiles provides remember { LivingTiles(room, owner) { mapOf(slot to art) } },
                ) {
                    WidgetTile(WidgetView(widget, shown, null), null, null, dimmed = false, Modifier.size(152.dp, 72.dp).testTag("tile"))
                }
            }
        }
    }

    private fun cardShowsItsCanvas(room: RoomId, owner: AccountId?, slot: CanvasSlot) = runComposeUiTest {
        val pictures = CanvasPictures(SkiaCanvasReplayer, disk = null)
        canvasHosts[Unit] = CanvasHost(pictures, "test")
        showCardCanvas(room, owner, slot)
        awaitReplay(pictures, "#ff0000", commands = 1)
        assertEquals(Color.Red, pixel(38, 28))
        canvasHosts.remove(Unit)
    }

    @Test
    fun anOwnCanvasTileShowsItsPictureOnTheCard() = cardShowsItsCanvas(RoomId("home".encodeUtf8()), owner = null, CanvasSlot("cup", TileSize(2, 1)))

    @Test
    fun aFriendAheadCanvasTileShowsItsPictureOnTheCard() {
        val room = RoomId("home".encodeUtf8())
        val maya = AccountId("maya".encodeUtf8())
        cardShowsItsCanvas(room, maya, CanvasSlot("cup", TileSize(2, 1), room, maya))
    }

    @Test
    fun aCanvasPastTheBoundsGivesThePlaceholderWithTheName() = runComposeUiTest {
        showCanvas({ "#ff0000" }, commands = 1501)
        onNodeWithText("Sunset").assertExists()
    }

    @Test
    fun canvasesTooDearOnlyTogetherAreNotReplayedAndGiveThePlaceholder() = runComposeUiTest {
        var replays = 0
        val replayer = CanvasReplayer { drawing, colors -> SkiaCanvasReplayer.replay(drawing, colors).also { replays++ } }
        canvasHosts[Unit] = CanvasHost(CanvasPictures(replayer, disk = null), "test")
        fun node(color: String) = SceneNode(x = at(40f), y = at(30f), canvas = canvas(color, commands = 600))
        val grouped = SceneNode(group = SceneGroup(listOf(node("#00ff00"))))
        val back = SceneBack(nodes = listOf(node("#0000ff")))
        setContent { Drawing(WireScene(width = 152f, height = 72f, nodes = listOf(node("#ff0000"), grouped), back = back)) }
        onNodeWithText("Sunset").assertExists()
        mainClock.advanceTimeBy(APPEAR_MS)
        waitForIdle()
        runBlocking(CanvasDispatchers.replay) {}
        assertEquals(0, replays)
        canvasHosts.remove(Unit)
    }

    private val replayedPictures = CopyOnWriteArrayList<WeakReference<ImageBitmap>>()

    private fun canvasesKept(limit: Int? = null): CanvasPictures {
        val counting = CanvasReplayer { drawing, colors -> SkiaCanvasReplayer.replay(drawing, colors).also { replayedPictures += WeakReference(it) } }
        val pictures = if (limit == null) CanvasPictures(counting, disk = null) else CanvasPictures(counting, disk = null, limit = limit)
        canvasHosts[Unit] = CanvasHost(pictures, "test")
        return pictures
    }

    private fun canvasScene(color: String): Scene {
        val node = PlayedNode("c", NodeKind.PICTURE, emptyMap(), emptyMap(), emptyMap(), emptyList(), clip = null, canvas = canvas(color, commands = 1))
        return Scene(20f, 20f, "surface", listOf(node), outlines = canvasOutlines)
    }

    @Composable
    private fun CanvasBox(color: String, tag: String, side: Int = 20, colors: ColorScheme = canvasColors, redraw: () -> Int = { 0 }) {
        val scene = remember(color) { canvasScene(color) }
        val painter = rememberSceneCanvases(scene, colors).getValue("c")
        Box(
            Modifier.size(side.dp).testTag(tag).graphicsLayer().background(Color.White).drawBehind {
                redraw()
                // As the player does, a new drawing or theme is drawn anew: neither is a state of the painter.
                scene.hashCode()
                colors.hashCode()
                with(painter) { draw(size) }
            },
        )
    }

    private fun ComposeUiTest.showCanvases(content: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f), content = content)
    }

    private fun ComposeUiTest.corner(tag: String = "c"): Color = onNodeWithTag(tag).captureToImage().toPixelMap()[5, 5]

    private fun ComposeUiTest.replayedUntil(done: () -> Boolean) {
        mainClock.advanceTimeUntil(timeoutMillis = REPLAY_CLOCK_MS) {
            runBlocking(CanvasDispatchers.replay) {}
            done()
        }
    }

    // On the replay thread, so between two replays: a picture still being drawn is not one anyone keeps.
    private fun aliveBytes(): Int = runBlocking(CanvasDispatchers.replay) {
        System.gc()
        replayedPictures.mapNotNull { it.get() }.sumOf { it.width * it.height * 4 }
    }

    private fun assertAliveWithin(limit: Int, moment: String) {
        val alive = aliveBytes()
        assertTrue(alive <= limit, "$alive bytes of pictures are alive $moment")
    }

    @Test
    fun aPictureOnItsWayToABusyUiThreadIsHeldWithinTheBoundAndNotReplayedAgain() = runComposeUiTest {
        val limit = 2 * CANVAS_BYTES
        val pictures = canvasesKept(limit)
        val host = checkNotNull(canvasHosts[Unit])
        val scenes = List(6) { canvasScene("#${it}00000") }
        val painters = scenes.map { scene ->
            CanvasPainter(host).also { it.show(scene, checkNotNull(scene.nodes.single().canvas), canvasColors, back = false) }
        }
        fun drawn(painter: CanvasPainter): Color {
            val target = ImageBitmap(20, 20)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), Size(20f, 20f)) { with(painter) { draw(size) } }
            return target.toPixelMap()[5, 5]
        }
        painters.forEach { drawn(it) }
        // A UI thread of its own for each, not run again once the replay is done.
        val uis = List(painters.size) { StandardTestDispatcher(TestCoroutineScheduler()) }
        val loads = painters.mapIndexed { index, painter ->
            val load = CoroutineScope(uis[index]).launch { painter.load() }
            replayedUntil { (replayedPictures.size > index).also { replayed -> if (!replayed) uis[index].scheduler.runCurrent() } }
            load
        }
        assertAliveWithin(limit, "while the painters wait for their UI threads")
        assertTrue(pictures.bytes <= limit)

        replayedUntil {
            uis.forEach { it.scheduler.runCurrent() }
            painters.withIndex().all { (index, painter) -> drawn(painter) == Color(index * 0x10, 0, 0) }
        }
        assertEquals(painters.size, replayedPictures.size)
        loads.forEach { it.cancel() }
    }

    private fun ComposeUiTest.showStill(still: StillDrawing, content: @Composable () -> Unit) {
        val media = MediaHost(still = still)
        showCanvases { CompositionLocalProvider(LocalMediaHost provides media, content = content) }
    }

    @Test
    fun aStillPictureWaitsForTheReplayOfItsCanvas() = runComposeUiTest {
        val release = CountDownLatch(1)
        val held = CanvasReplayer { drawing, colors ->
            release.await()
            SkiaCanvasReplayer.replay(drawing, colors)
        }
        canvasHosts[Unit] = CanvasHost(CanvasPictures(held, disk = null), "test")
        val still = StillDrawing()
        try {
            showStill(still) { CanvasBox("#ff0000", "c") }
            assertEquals(Color.White, corner())
            assertEquals(1, still.pending)
        } finally {
            release.countDown()
        }
        replayedUntil { still.pending == 0 }
        assertEquals(Color.Red, corner())
    }

    @Test
    fun aStillPictureDoesNotWaitForACanvasThatIsRefusedOrNeverDrawn() = runComposeUiTest {
        var replays = 0
        val refusing = CanvasReplayer { _, _ -> error("too dear").also { replays++ } }
        canvasHosts[Unit] = CanvasHost(CanvasPictures(refusing, disk = null), "test")
        val still = StillDrawing()
        showStill(still) {
            CanvasBox("#ff0000", "c")
            rememberSceneCanvases(canvasScene("#00ff00"), canvasColors)
        }
        corner()
        replayedUntil { still.pending == 0 }
        assertEquals(Color.White, corner())
        assertEquals(0, still.pending)
        assertEquals(0, still.failed)
    }

    private fun glyphScene(text: String): Scene {
        val ink = CanvasOp(fill = CanvasFill(outline = 0, paint = CanvasPaint(color = "#ff0000")))
        val set = GlyphSet(name = "hand", height = 20f, glyphs = listOf(Glyph(char = "1", advance = 20f, ops = listOf(ink))))
        val node = PlayedNode(
            id = "count",
            kind = NodeKind.TEXT,
            nums = mapOf("x" to PlayedNum.Rest(0f), "y" to PlayedNum.Rest(0f), "size" to PlayedNum.Rest(20f)),
            words = mapOf("text" to text, "fill" to "#000000", "base" to "top", "glyphs" to "hand"),
            lists = emptyMap(),
            children = emptyList(),
            clip = null,
        )
        val square = Outline(verbs = "MLLLZ", steps = listOf(0, -200, 200, 0, 0, 200, -200, 0))
        return Scene(20f, 20f, "#ffffff", listOf(node), outlines = listOf(square), glyphs = listOf(set))
    }

    @Composable
    private fun GlyphBox(text: String, tag: String) {
        SceneStill(remember(text) { glyphScene(text) }, Modifier.size(20.dp).testTag(tag))
    }

    @Test
    fun aStillPictureWaitsForTheReplayOfItsGlyphs() = runComposeUiTest {
        val release = CountDownLatch(1)
        val held = CanvasReplayer { drawing, colors ->
            release.await()
            SkiaCanvasReplayer.replay(drawing, colors)
        }
        canvasHosts[Unit] = CanvasHost(CanvasPictures(held, disk = null), "test")
        val still = StillDrawing()
        try {
            showStill(still) { GlyphBox("1", "c") }
            corner()
            assertEquals(1, still.pending)
        } finally {
            release.countDown()
        }
        replayedUntil { still.pending == 0 }
        assertEquals(Color.Red, corner())
    }

    @Test
    fun aStillPictureDoesNotWaitForGlyphsThatAreRefusedOrNeverDrawn() = runComposeUiTest {
        canvasHosts[Unit] = CanvasHost(CanvasPictures({ _, _ -> error("too dear") }, disk = null), "test")
        val still = StillDrawing()
        showStill(still) {
            GlyphBox("1", "c")
            GlyphBox("a", "face")
        }
        corner()
        replayedUntil { still.pending == 0 }
        corner("face")
        assertEquals(0, still.pending)
        assertEquals(0, still.failed)
    }

    @Test
    fun theFirstCanvasPictureAppearsWithoutAFade() = runComposeUiTest {
        canvasesKept()
        mainClock.autoAdvance = false
        showCanvases { CanvasBox("#ff0000", "c") }
        replayedUntil { corner() != Color.White }
        assertEquals(Color.Red, corner())
    }

    @Test
    fun aNewCanvasListCrossFadesFromTheOldPicture() = runComposeUiTest {
        canvasesKept()
        var color by mutableStateOf("#ff0000")
        showCanvases { CanvasBox(color, "c") }
        replayedUntil { corner() == Color.Red }
        mainClock.autoAdvance = false
        color = "#00ff00"
        replayedUntil { corner() != Color.Red }
        mainClock.advanceTimeBy(150)
        val middle = corner()
        assertTrue(middle.red in 0.15f..0.9f, "$middle")
        assertTrue(middle.green in 0.1f..0.85f, "$middle")
        assertTrue(middle.blue < 0.05f, "the background shows through: $middle")
        assertEquals(1f, middle.red + middle.green, absoluteTolerance = 0.03f)
        mainClock.advanceTimeBy(600)
        assertEquals(Color.Green, corner())
    }

    @Test
    fun aNewThemeCrossFadesTheCanvas() = runComposeUiTest {
        canvasesKept()
        var colors by mutableStateOf(canvasColors.copy(primary = Color.Red))
        showCanvases { CanvasBox("primary", "c", colors = colors) }
        replayedUntil { corner() == Color.Red }
        mainClock.autoAdvance = false
        colors = canvasColors.copy(primary = Color.Green)
        replayedUntil { corner() != Color.Red }
        mainClock.advanceTimeBy(150)
        val middle = corner()
        assertTrue(middle.red > 0.1f && middle.green > 0.1f, "$middle")
        mainClock.advanceTimeBy(600)
        assertEquals(Color.Green, corner())
    }

    @Test
    fun aNewSizeOfACanvasDoesNotFade() = runComposeUiTest {
        val pictures = canvasesKept()
        var side by mutableIntStateOf(20)
        var draws = 0
        showCanvases {
            CanvasBox("#ff0000", "c", side = side) {
                draws++
                0
            }
        }
        replayedUntil { corner() == Color.Red }
        mainClock.autoAdvance = false
        side = 30
        val larger = CanvasKey(canvas("#ff0000", commands = 1), canvasOutlines, canvasColors, 1.5f, "test")
        replayedUntil { pictures.kept(larger) != null }
        mainClock.advanceTimeBy(100)
        val before = draws
        mainClock.advanceTimeBy(600)
        assertEquals(before, draws)
        assertEquals(Color.Red, corner())
    }

    @Test
    fun canvasesOfSeveralTilesStayWithinTheBoundAndEachShowsItsPicture() = runComposeUiTest {
        val limit = 4 * CANVAS_BYTES
        val pictures = canvasesKept(limit)
        var tiles by mutableIntStateOf(3)
        var shade by mutableIntStateOf(1)
        var redraw by mutableIntStateOf(0)
        showCanvases {
            Column { repeat(tiles) { index -> key(index) { CanvasBox("#${shade}0${index}000", "c$index") { redraw } } } }
        }
        fun ComposeUiTest.assertEachShown(moment: String, replays: Int) {
            fun shown() = List(tiles) { corner("c$it") }
            val expected = List(tiles) { Color(shade * 0x10, it * 0x10, 0) }
            replayedUntil {
                assertTrue(pictures.bytes <= limit, "${pictures.bytes} bytes are kept $moment")
                replayedPictures.size >= replays && shown() == expected
            }
            mainClock.advanceTimeBy(APPEAR_MS)
            waitForIdle()
            redraw++
            waitForIdle()
            assertEquals(expected, shown(), moment)
            mainClock.advanceTimeBy(APPEAR_MS)
            waitForIdle()
            runBlocking(CanvasDispatchers.replay) {}
            assertEquals(replays, replayedPictures.size, moment)
            assertTrue(pictures.bytes <= limit, "${pictures.bytes} bytes are kept $moment")
            assertAliveWithin(limit, moment)
        }
        assertEachShown("with the first tiles", replays = 3)
        tiles = 10
        assertEachShown("with more tiles", replays = 3 + 10)
        shade = 2
        assertEachShown("after new lists", replays = 3 + 10 + 10)
    }

    @Test
    fun pastTheBoundACanvasThatComesOrLeavesDoesNotReplayTheOthers() = runComposeUiTest {
        canvasesKept(4 * CANVAS_BYTES)
        var tiles by mutableIntStateOf(10)
        showCanvases {
            Column { repeat(tiles) { index -> key(index) { CanvasBox("#10${index.toString(16)}000", "c$index") } } }
        }
        fun ComposeUiTest.assertReplayed(replays: Int) {
            replayedUntil { replayedPictures.size >= replays && List(tiles) { corner("c$it") } == List(tiles) { Color(0x10, it * 0x10, 0) } }
            mainClock.advanceTimeBy(APPEAR_MS)
            waitForIdle()
            runBlocking(CanvasDispatchers.replay) {}
            assertEquals(replays, replayedPictures.size, "with $tiles tiles")
        }
        assertReplayed(10)
        tiles = 11
        assertReplayed(11)
        tiles = 10
        assertReplayed(11)
    }

    @Test
    fun aCanvasThatLeavesGoesOutWithItsPictureAndThenLetsGoOfIt() = runComposeUiTest {
        val limit = 2 * CANVAS_BYTES
        val pictures = canvasesKept(limit)
        val stays = SceneNode(x = at(100f), y = at(30f), fill = "#0000ff", shape = SceneShape(shape = "rect", w = at(4f), h = at(4f)))
        val leaves = SceneNode(x = at(40f), y = at(30f), canvas = canvas("#ff0000", commands = 1))
        var nodes by mutableStateOf(listOf(stays, leaves))
        setContent { Drawing(WireScene(width = 152f, height = 72f, nodes = nodes)) }
        fun redness() = pixel(38, 28).let { it.red - it.green }
        replayedUntil { redness() == 1f }
        mainClock.advanceTimeBy(APPEAR_MS)
        mainClock.autoAdvance = false
        nodes = listOf(stays)
        mainClock.advanceTimeBy(100)
        val leaving = redness()
        assertTrue(leaving in 0.15f..0.95f, "$leaving on its way out")
        mainClock.advanceTimeBy(APPEAR_MS)
        val left = redness()
        assertTrue(left < 0.1f, "$left once it has left")
        pictures.bringWhole(listOf("#00ff00", "#0000ff"))
        assertAliveWithin(limit, "after the canvas has left")
    }

    private fun CanvasPictures.bringWhole(colors: List<String>): List<CanvasKey> {
        val keys = colors.map { CanvasKey(canvas(it, commands = 1), canvasOutlines, canvasColors, 1f, "test") }
        runBlocking { keys.forEach { picture(it) } }
        return keys
    }

    @Test
    fun aShownCanvasPictureIsNotPushedOutByOthers() = runComposeUiTest {
        val pictures = canvasesKept(2 * CANVAS_BYTES)
        var redraw by mutableIntStateOf(0)
        showCanvases { CanvasBox("#ff0000", "c") { redraw } }
        replayedUntil { corner() == Color.Red }
        pictures.bringWhole(listOf("#00ff00", "#0000ff"))
        redraw++
        mainClock.advanceTimeBy(APPEAR_MS)
        waitForIdle()
        assertEquals(Color.Red, corner())
        assertEquals(3, replayedPictures.size)
        assertTrue(pictures.bytes <= 2 * CANVAS_BYTES)
    }

    @Test
    fun aTileThatLeftLetsGoOfItsPicture() = runComposeUiTest {
        val pictures = canvasesKept(2 * CANVAS_BYTES)
        var shown by mutableStateOf(true)
        showCanvases { if (shown) CanvasBox("#ff0000", "c") }
        replayedUntil { corner() == Color.Red }
        shown = false
        waitForIdle()
        val others = pictures.bringWhole(listOf("#00ff00", "#0000ff"))
        assertTrue(others.all { pictures.kept(it) != null })
    }

    @Test
    fun aCanvasDrawnPastTheBoundIsReplayedSmallerAndOnce() = runComposeUiTest {
        canvasesKept(2 * CANVAS_BYTES)
        showCanvases { CanvasBox("#ff0000", "c", side = 40) }
        replayedUntil { replayedPictures.size >= 1 }
        mainClock.advanceTimeBy(APPEAR_MS)
        runBlocking(CanvasDispatchers.replay) {}
        waitForIdle()
        assertEquals(1, replayedPictures.size)
        assertEquals(Color.Red, corner())
        assertTrue(aliveBytes() <= 2 * CANVAS_BYTES)
    }
}
