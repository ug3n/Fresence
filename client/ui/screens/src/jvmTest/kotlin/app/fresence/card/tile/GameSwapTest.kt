package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.art
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.editor.moved
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.GameTile as GameWidget

private const val UNVEIL_FRAMES = 80
private const val CHANGED = 0.15f
private const val SAME = 0.1f
private const val STILL_INK = 0.005f
private const val GAP_FRAMES = 6
private const val FRINGE_SLACK = 0.03f
private val Green = Color(0xFF43A047)
private val Red = Color(0xFFE53935)
private val Blue = Color(0xFF1E88E5)
private const val MID_SWITCH = 8
private const val LIT = 0.7f
private const val LATE_SWITCH = 30

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class GameSwapTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())
    private lateinit var greenArt: String
    private lateinit var redArt: String
    private lateinit var blueArt: String
    private var heldArt: String? = null
    private val gate = CompletableDeferred<Unit>()

    @BeforeTest
    fun setUp() {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
        val dir = File(root, "unsynced/game-swap-test").apply { mkdirs() }
        greenArt = solid(File(dir, "green.png"), Green)
        redArt = solid(File(dir, "red.png"), Red)
        blueArt = solid(File(dir, "blue.png"), Blue)
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .components {
                    add(
                        Interceptor { chain ->
                            if (chain.request.data == heldArt) gate.await()
                            chain.proceed()
                        },
                    )
                }
                .build()
        }
    }

    @AfterTest
    fun tearDown() = SingletonImageLoader.reset()

    private fun solid(file: File, color: Color): String {
        Surface.makeRasterN32Premul(64, 64).use { surface ->
            surface.canvas.clear(color.toArgbInt())
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        return file.path
    }

    private fun Color.toArgbInt() = (0xFF shl 24) or ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()

    private fun game(name: String, art: String?) = Game(
        name = name,
        id = name.lowercase(),
        started_at = (now - 65.minutes).toWire(),
        art = art?.let { GameArt(cover = it, header_ = it, hero = it) },
    )

    private fun ComposeUiTest.readdress(to: String?, releaseAt: Int = -1): FrameTrace {
        val shown = mutableStateOf(cover(game("Hades", greenArt)))
        show(shown)
        waitForIdle()
        mainClock.autoAdvance = false
        return traceFrames(UNVEIL_FRAMES, pixels = true) {
            if (it == 0) shown.value = cover(game("Hades", to))
            if (it == releaseAt) gate.complete(Unit)
        }
    }

    private fun FrameTrace.assertKeptGreen(what: String) {
        val far = far()
        val shots = images.map { it[far.x, far.y] }
        assertTrue(shots.all { it.distance(Green) < SAME }, "$what: the picture of the game changed: $shots")
    }

    @Test
    fun anotherAddressOfTheSameGameFadesOverTheShownPicture() = runComposeUiTest {
        heldArt = redArt
        val trace = readdress(redArt, releaseAt = LATE_SWITCH)
        val far = trace.far()
        val shots = trace.images.map { it[far.x, far.y] }
        assertTrue(shots.all { it.red + it.green > LIT }, "the picture of the game went blank: $shots")
        assertTrue(shots.take(LATE_SWITCH).all { it.distance(Green) < SAME }, "the shown picture left before the new one had drawn: $shots")
        assertTrue(shots.last().distance(Red) < SAME, "the new picture never came: $shots")
        trace.assertNoPopInTile("another address")
    }

    @Test
    fun aGameThatLosesItsAddressKeepsThePicture() = runComposeUiTest { readdress(null).assertKeptGreen("lost address") }

    @Test
    fun aGameWhoseNewAddressFailsKeepsThePicture() = runComposeUiTest { readdress("/nowhere/art.png").assertKeptGreen("failed address") }

    private fun view(game: Game?, form: Form, cols: Int, rows: Int): WidgetView {
        val widget = Widget(place = Place(cols = cols, rows = rows), forms = listOf(form), game = GameWidget(ref = ElementRef(element = "game")))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(widget)),
        )
        val elements = game?.let {
            mapOf(ElementId("game") to Element(id = "game", observed_at = now.toWire(), valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0), game = it))
        }.orEmpty()
        return resolveCard(card, setOf(laptop), mapOf(laptop to elements), now).detail.single()
    }

    private fun cover(game: Game?) = view(game, Form.FORM_COVER, 2, 2)

    private fun ComposeUiTest.show(shown: MutableState<WidgetView>, width: Dp = 160.dp, height: Dp = 160.dp) = setContent {
        TileTime(now) {
            MaterialTheme(typography = fresenceTypography()) {
                Box(Modifier.size(width, height).background(Color(0xFFF2F2F2))) { BoxWithConstraints(Modifier.fillMaxSize()) { GameTile(shown.value) } }
            }
        }
    }

    private fun ComposeUiTest.swap(from: Game?, to: Game?): FrameTrace {
        val shown = mutableStateOf(cover(from))
        show(shown)
        waitForIdle()
        mainClock.autoAdvance = false
        return traceFrames(UNVEIL_FRAMES, pixels = true) { if (it == 0) shown.value = cover(to) }
    }

    private class Probe(val x: Int, val y: Int)

    private fun FrameTrace.near() = Probe((size.first * 0.88f).toInt(), (size.second * 0.48f).toInt())

    private fun FrameTrace.far() = Probe((size.first * 0.08f).toInt(), (size.second * 0.08f).toInt())

    private fun Color.distance(other: Color) = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))

    private fun FrameTrace.changedAt(probe: Probe) = images.indexOfFirst { it[probe.x, probe.y].distance(images.first()[probe.x, probe.y]) > CHANGED }

    private fun PixelMap.isFlat(): Boolean {
        val first = this[0, 0]
        return (0 until width step 4).all { x -> (0 until height step 4).all { y -> this[x, y].distance(first) < 0.02f } }
    }

    private fun FrameTrace.assertGrowsFromTheCorner(what: String) {
        val nearAt = changedAt(near())
        val farAt = changedAt(far())
        assertTrue(nearAt >= 0 && farAt >= 0, "$what: the probes never changed, near $nearAt far $farAt")
        assertTrue(farAt - nearAt >= GAP_FRAMES, "$what: the far corner changed at frame $farAt, the bottom-right one at $nearAt, not growing from there")
    }

    private fun FrameTrace.assertNoBlankFrame(what: String) {
        val flat = images.indices.filter { images[it].isFlat() }
        assertTrue(flat.isEmpty(), "$what: the tile was a flat blank colour in frames $flat")
    }

    private fun FrameTrace.assertNoPopInTile(what: String) = assertNoPop(what, Rect(0f, 0f, size.first.toFloat(), size.second.toFloat()))

    @Test
    fun aGameStartingCutsToTheArtInOneFrameInsteadOfUnveilingFromTheCorner() = runComposeUiTest {
        val trace = swap(null, game("Hades", greenArt))
        trace.assertGrowsFromTheCorner("start")
        trace.assertNoPopInTile("start")
        trace.assertNoBlankFrame("start")
        assertTrue(trace.images.last()[trace.far().x, trace.far().y].distance(Green) < SAME, "the art never covered the tile")
    }

    @Test
    fun aGameStartingKeepsTheIdleFaceBeneathTheCircleInsteadOfBlankingIt() = runComposeUiTest {
        val trace = swap(null, game("Hades", greenArt))
        val idle = trace.images.first()[trace.far().x, trace.far().y]
        val early = trace.images.take(GAP_FRAMES).map { it[trace.far().x, trace.far().y] }
        assertTrue(early.all { it.distance(idle) < SAME }, "the far corner left the idle face in the first $GAP_FRAMES frames, colours $early")
    }

    @Test
    fun aGameEndingCutsToTheIdleFaceInOneFrameInsteadOfShrinkingTheCircleBack() = runComposeUiTest {
        val trace = swap(game("Hades", greenArt), null)
        val nearAt = trace.changedAt(trace.near())
        val farAt = trace.changedAt(trace.far())
        assertTrue(nearAt >= 0 && farAt >= 0, "end: the probes never changed, near $nearAt far $farAt")
        assertTrue(nearAt - farAt >= GAP_FRAMES, "end: the bottom-right corner left the art at frame $nearAt, the far one at $farAt, not shrinking into it")
        trace.assertNoPopInTile("end")
        trace.assertNoBlankFrame("end")
        onNodeWithText("Not in a game").assertExists()
        onNodeWithText("1h 5m").assertDoesNotExist()
    }

    @Test
    fun aGameChangingToAnotherUnveilsTheNewArtOverTheOldOneInsteadOfCrossfadingIt() = runComposeUiTest {
        val trace = swap(game("Hades", greenArt), game("Mossmail", redArt))
        trace.assertGrowsFromTheCorner("game to game")
        trace.assertNoPopInTile("game to game")
        trace.assertNoBlankFrame("game to game")
        val far = trace.far()
        val blended = trace.images.indices.filter { frame -> trace.images[frame][far.x, far.y].let { it.distance(Green) > SAME && it.distance(Red) > SAME } }
        assertTrue(blended.isEmpty(), "the far corner showed a blend of the two arts in frames $blended")
        assertTrue(trace.images.last()[far.x, far.y].distance(Red) < SAME, "the new art never covered the tile")
    }

    @Test
    fun theMiddleGameOfThreeKeepsUnveilingInsteadOfPoppingToFull() = runComposeUiTest {
        val shown = mutableStateOf(cover(game("Hades", greenArt)))
        show(shown)
        waitForIdle()
        mainClock.autoAdvance = false
        val trace = traceFrames(UNVEIL_FRAMES, pixels = true) {
            if (it == 0) shown.value = cover(game("Mossmail", redArt))
            if (it == MID_SWITCH) shown.value = cover(game("Celeste", blueArt))
        }
        val far = trace.far()
        val after = trace.images.drop(MID_SWITCH + 1).take(2).map { it[far.x, far.y] }
        assertTrue(after.all { it.distance(Green) < SAME }, "the half-open middle game jumped to full right after the switch, far corner colours $after")
        assertTrue(trace.images.last()[far.x, far.y].distance(Blue) < SAME, "the last game never covered the tile")
    }

    @Test
    fun aGameChangedAgainMidUnveilNeverShowsTheGameBeforeTheLast() = runComposeUiTest {
        fun wide(game: Game) = listOf(view(game, Form.FORM_COVER, 4, 4))
        val shown = mutableStateOf(wide(game("Hades", greenArt)))
        setContent {
            TileTime(now) { MaterialTheme(typography = fresenceTypography()) { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) } }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val trace = traceFrames(UNVEIL_FRAMES, pixels = true) {
            if (it == 0) shown.value = wide(game("Mossmail", redArt))
            if (it == LATE_SWITCH) shown.value = wide(game("Celeste", blueArt))
        }
        val probe = Probe((trace.size.first * 0.6f).toInt(), (trace.size.second * 0.6f).toInt())
        val arts = trace.images.map { it[probe.x, probe.y].art() }.joinToString("")
        val middleAt = arts.indexOf('B')
        assertTrue(middleAt in 1..LATE_SWITCH, "the middle game never reached the probe before the switch: $arts")
        assertTrue('A' !in arts.drop(middleAt), "the game before the middle one came back after it showed: $arts")
        assertTrue(arts.last() == 'C', "the last game never covered the tile: $arts")
    }

    private fun Color.art() = when {
        green > red && green > blue -> 'A'
        red > green && red > blue -> 'B'
        else -> 'C'
    }

    @Test
    fun aGameChangingToAnotherInAGridCellStillUnveilsTheNewArtFromTheCorner() = runComposeUiTest {
        fun wide(game: Game) = listOf(view(game, Form.FORM_COVER, 4, 4))
        val shown = mutableStateOf(wide(game("Hades", greenArt)))
        setContent {
            TileTime(now) { MaterialTheme(typography = fresenceTypography()) { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) } }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val trace = traceFrames(UNVEIL_FRAMES, pixels = true) { if (it == 0) shown.value = wide(game("Mossmail", redArt)) }
        trace.assertGrowsFromTheCorner("game to game in a grid cell")
    }

    @Test
    fun theRoundedCornerOfAGameCoverNeverShowsALineLighterThanTheArtAndTheBackground() = runComposeUiTest {
        val ground = Color(0xFF101010)
        val shown = listOf(view(game("Hades", greenArt), Form.FORM_COVER, 2, 2))
        setContent {
            TileTime(now) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.testTag("ground").background(ground).padding(16.dp)) { CardGrid(shown, GridKind.DETAIL, null, null, Modifier.width(160.dp)) }
                }
            }
        }
        waitForIdle()
        val pixels = onNodeWithTag("ground").captureToImage().toPixelMap()
        val lit = (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> x to y } }.filter { (x, y) -> pixels[x, y].distance(ground) > SAME }
        val left = lit.minOf { it.first }
        val bottom = lit.maxOf { it.second }
        val corner = 10
        fun ceilingAt(y: Int) = maxOf(pixels[left + corner + 2, y].luminance(), ground.luminance()) + FRINGE_SLACK
        val window = (left until left + corner).flatMap { x -> (bottom - corner..bottom).map { y -> x to y } }
        val over = window.filter { (x, y) -> pixels[x, y].luminance() > ceilingAt(y) }
        val seen = over.map { it to pixels[it.first, it.second] }
        assertTrue(over.isEmpty(), "the bottom-left corner has a line lighter than the art and the background at $seen")
    }

    @Test
    fun aGameChangingToAnotherNeverShowsTheIdleFaceBetween() = runComposeUiTest {
        val shown = mutableStateOf(cover(game("Hades", greenArt)))
        show(shown)
        waitForIdle()
        mainClock.autoAdvance = false
        traceFrames(UNVEIL_FRAMES) {
            if (it == 0) shown.value = cover(game("Mossmail", redArt))
            if (it > 0) onNodeWithText("Not in a game").assertDoesNotExist()
        }
    }

    @Test
    fun openingARoomAgainWithAGameShowsTheArtWithoutAnUnveil() = runComposeUiTest {
        val shown = mutableStateOf(cover(game("Hades", greenArt)))
        val open = mutableStateOf(true)
        setContent {
            TileTime(now) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.size(160.dp).background(Color(0xFFF2F2F2))) {
                        if (open.value) BoxWithConstraints(Modifier.fillMaxSize()) { GameTile(shown.value) }
                    }
                }
            }
        }
        waitForIdle()
        open.value = false
        waitForIdle()
        mainClock.autoAdvance = false
        open.value = true
        mainClock.advanceTimeByFrame()
        val trace = traceFrames(UNVEIL_FRAMES, pixels = true)
        val far = trace.far()
        assertTrue(trace.images.first()[far.x, far.y].distance(Green) < SAME, "the art was not on the tile when the room opened")
        val moved = trace.inkOf(Rect(0f, 0f, trace.size.first.toFloat(), trace.size.second.toFloat())).max()
        assertTrue(moved < STILL_INK, "the tile moved by $moved after the room opened")
    }

    @Test
    fun openingARoomWithoutAGameShowsTheIdleFaceWithoutAMove() = runComposeUiTest {
        val shown = mutableStateOf(cover(null))
        mainClock.autoAdvance = false
        show(shown)
        mainClock.advanceTimeBy(100)
        val trace = traceFrames(UNVEIL_FRAMES, pixels = true)
        val moved = trace.inkOf(Rect(0f, 0f, trace.size.first.toFloat(), trace.size.second.toFloat())).max()
        assertTrue(moved < STILL_INK, "the idle tile moved by $moved after the room opened")
    }

    private fun ComposeUiTest.numerals(form: Form, cols: Int, rows: Int, width: Dp, height: Dp): Rect {
        val shown = mutableStateOf(view(game("Hades", greenArt), form, cols, rows))
        show(shown, width, height)
        waitForIdle()
        return onNode(SemanticsMatcher.expectValue(TileSlot, "time"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    }

    private fun assertInTheScrim(box: Rect, width: Dp, height: Dp, density: Float, what: String) {
        assertTrue(box.top >= height.value * density / 2, "$what: the digits start at ${box.top}px, above the middle of the ${height.value * density}px tile")
        assertTrue(box.right <= width.value * density && box.bottom <= height.value * density, "$what: the digits $box run out of the tile")
    }

    @Test
    fun theDigitsOnAOneByOneCoverStayBelowTheMiddleOfTheTile() = runComposeUiTest {
        val box = numerals(Form.FORM_COVER, 1, 1, 70.dp, 70.dp)
        assertInTheScrim(box, 70.dp, 70.dp, density.density, "1x1")
    }

    @Test
    fun theDigitsOnATwoByOneBannerStayBelowTheMiddleAndOffTheLeftHalf() = runComposeUiTest {
        val box = numerals(Form.FORM_BANNER, 2, 1, 150.dp, 70.dp)
        assertInTheScrim(box, 150.dp, 70.dp, density.density, "2x1")
        assertTrue(box.left >= 150.dp.value * density.density * 0.4f, "2x1: the digits start at ${box.left}px, over the left half where the logo sits")
    }
}
