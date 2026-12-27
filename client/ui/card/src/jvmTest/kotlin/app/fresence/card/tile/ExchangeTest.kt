package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.motion.LocalTilesShown
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import coil3.Canvas
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.Uri
import coil3.fetch.Fetcher
import coil3.memory.MemoryCache
import kotlinx.coroutines.awaitCancellation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val HELD_MS = 500L
private const val LEAVING_TEXT_GONE_MS = 250L
private const val FLIP_BACK_MS = 96L
private const val SHADE_SLACK = 0.01f
private const val PAST_DEADLINE_MS = 700L
private const val OUTER_ARRIVED = 0.3f
private const val SETTLE_MS = 600L
private const val SWATCH_DP = 20
private const val GLIDING_WIDTH = 90
private const val MAX_GLIDE_STEP = 30
private const val HALF_ARRIVED = 0.8f
private const val MIN_SHOWN = 0.5f
private const val MAX_FADE_STEP = 0.25f
private const val MID_FADE_IN_MS = 200L
private const val SHOWN = 0.95f
private const val CACHE_BYTES = 1L shl 20
private const val READY_ART = "test:ready"
private const val HUNG_ART = "test:hung"

@OptIn(ExperimentalTestApi::class)
class ExchangeTest {
    private data class Line(val key: String, val text: String)

    private fun ComposeUiTest.leavingShowsItsLatestText(holder: @Composable (Line) -> Unit) {
        var line by mutableStateOf(Line("a", "first"))
        setContent { holder(line) }
        waitForIdle()
        line = Line("a", "second")
        waitForIdle()
        mainClock.autoAdvance = false
        line = Line("b", "next")
        mainClock.advanceTimeBy(FRAME_MS * 2)
        onNodeWithText("second").assertExists()
        onNodeWithText("first").assertDoesNotExist()
    }

    @Test
    fun anExchangeLeavingAKeyShowsTheLastTextUnderItInsteadOfTheFirst() = runComposeUiTest {
        leavingShowsItsLatestText { line -> Exchange(line, { it.key }, Modifier.size(100.dp)) { Text(it.text) } }
    }

    @Test
    fun aStripCellSlidingOutShowsTheLastTextUnderItsKeyInsteadOfTheFirst() = runComposeUiTest {
        leavingShowsItsLatestText { line -> Strip(line, { it.key }, Modifier.size(100.dp)) { Text(it.text) } }
    }

    @Test
    fun aFadingLayerShowsTheLastTextUnderItsKeyInsteadOfTheFirst() = runComposeUiTest {
        leavingShowsItsLatestText { line -> Layers(line, { it.key }, Modifier.size(100.dp)) { Text(it.text) } }
    }

    @Test
    fun aHolderWaitingOnNewSlotsKeepsWhatItHoldsInsteadOfRebuildingIt() = runComposeUiTest {
        var slots by mutableStateOf(RuleSlots(null, setOf("artist"), null))
        val held = mutableListOf<Any>()
        setContent {
            CompositionLocalProvider(LocalRuleSlots provides slots) {
                Exchange(Unit, { it }, Modifier.size(100.dp)) { held += remember { Any() } }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        slots = RuleSlots(null, setOf("title"), null)
        mainClock.advanceTimeBy(FRAME_MS * 2)
        assertEquals(1, held.distinct().size, "the held content was rebuilt while its holder kept drawing it")
    }

    @Test
    fun aNewSlotPickAloneKeepsTheContentLitInsteadOfFadingItThrough() = runComposeUiTest {
        var slots by mutableStateOf(RuleSlots(null, setOf("artist"), null))
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(SWATCH_DP.dp).background(Color.Black)) {
                CompositionLocalProvider(LocalRuleSlots provides slots) {
                    Exchange(Unit, { it }, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Color.White)) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        slots = RuleSlots(null, setOf("title"), null)
        val shades = frames(SETTLE_MS)
        assertTrue(shades.all { it == 1f }, "the content dimmed to ${shades.min()} on a slot pick with the same value")
    }

    private fun ComposeUiTest.aFlipBackInsideTheHoldNeverMoves(holder: @Composable (Line, @Composable (Line) -> Unit) -> Unit) {
        var line by mutableStateOf(Line("a", "a"))
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(SWATCH_DP.dp).background(Color.Black)) {
                holder(line) { shown -> Box(Modifier.fillMaxSize().background(if (shown.key == "a") Color.White else Color.Gray)) }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "b")
        val flipped = frames(FLIP_BACK_MS)
        line = Line("a", "a")
        val back = frames(SETTLE_MS)
        val shades = flipped + back
        assertTrue(shades.all { it == 1f }, "A-B-A inside the hold moved the tile: lowest shade ${shades.min()} at frame ${shades.indexOf(shades.min())}")
    }

    @Test
    fun anExchangeFlippedBackInsideTheHoldNeverDims() = runComposeUiTest {
        aFlipBackInsideTheHoldNeverMoves { line, content -> Exchange(line, { it.key }, Modifier.fillMaxSize(), content = content) }
    }

    @Test
    fun aStripFlippedBackInsideTheHoldNeverSlides() = runComposeUiTest {
        aFlipBackInsideTheHoldNeverMoves { line, content -> Strip(line, { it.key }, Modifier.fillMaxSize(), content) }
    }

    @Test
    fun layersFlippedBackInsideTheHoldNeverFadeIn() = runComposeUiTest {
        aFlipBackInsideTheHoldNeverMoves { line, content -> Layers(line, { it.key }, Modifier.fillMaxSize()) { content(it) } }
    }

    @Test
    fun aLayerTextIsGoneBeforeTheCoveringFaceIsHalfShownInsteadOfOverlappingTheNewOne() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "12"))
        val alphas = mutableStateMapOf<String, Float>()
        mainClock.autoAdvance = false
        setContent {
            Layers(line, { it.key }, Modifier.size(100.dp)) { shown ->
                Box(Modifier.size(10.dp).graphicsLayer { alphas[shown.key] = presence() })
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "12")
        mainClock.advanceTimeBy(LEAVING_TEXT_GONE_MS)
        val old = alphas["a"] ?: 0f
        assertTrue(old == 0f, "the leaving text is still drawn at $old while the covering face is under half shown")
    }

    @Test
    fun aLeavingLayerKeepsTheTileValueSoItsBackgroundDoesNotFlashAway() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "12"))
        val values = mutableStateMapOf<String, Float>()
        mainClock.autoAdvance = false
        setContent {
            Layers(line, { it.key }, Modifier.size(100.dp)) { shown ->
                val value = LocalTileValue.current
                Box(Modifier.size(10.dp).graphicsLayer { values[shown.key] = value() })
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "12")
        mainClock.advanceTimeBy(LEAVING_TEXT_GONE_MS)
        assertEquals(1f, values["a"], "the leaving face lost the tile value its background is drawn with")
    }

    @Test
    fun aChangeHeldPastTheHoldStillFadesThrough() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "a"))
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(SWATCH_DP.dp).background(Color.Black)) {
                Exchange(line, { it.key }, Modifier.fillMaxSize()) { shown ->
                    Box(
                        Modifier.fillMaxSize().background(
                            if (shown.key ==
                                "a"
                            ) {
                                Color.White
                            } else {
                                Color.Gray
                            },
                        ),
                    )
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "b")
        val shades = frames(SETTLE_MS)
        assertTrue(shades.min() < MIN_SHOWN, "a held change never faded the old face out: lowest shade ${shades.min()}")
        assertEquals(Color.Gray.red, shades.last(), SHADE_SLACK, "a held change did not end on the new face")
    }

    @Test
    fun aBoxThatChangesItsSizeAgainMidGlideDoesNotJump() = runComposeUiTest {
        val sides = mapOf("a" to 40, "b" to 160)
        var line by mutableStateOf(Line("a", "a"))
        var turned by mutableStateOf(false)
        var width = 0
        mainClock.autoAdvance = false
        setContent {
            Box {
                Exchange(line, { it.key }, Modifier.onSizeChanged { width = it.width }) { shown ->
                    Box(Modifier.size((if (turned) SWATCH_DP else sides.getValue(shown.key)).dp))
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "b")
        val widths = mutableListOf(width)
        fun step() {
            mainClock.advanceTimeBy(FRAME_MS)
            widths += width
        }
        while (width < GLIDING_WIDTH) step()
        turned = true
        repeat((SETTLE_MS / FRAME_MS).toInt()) { step() }
        val jump = widths.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(jump < MAX_GLIDE_STEP, "the box jumped by $jump px: $widths")
        assertEquals(SWATCH_DP, widths.last(), "the box did not end on the last size")
    }

    private fun ComposeUiTest.frames(ms: Long): List<Float> = (1..ms / FRAME_MS).map {
        mainClock.advanceTimeBy(FRAME_MS)
        val px = onRoot().captureToImage().toPixelMap()
        (0 until px.width).sumOf { x -> (0 until px.height).sumOf { y -> px[x, y].red.toDouble() } }.toFloat() / (px.width * px.height)
    }

    private fun ComposeUiTest.leavingKeepsWhatItHolds(holder: @Composable (Line, @Composable (Line) -> Unit) -> Unit) {
        var line by mutableStateOf(Line("a", "first"))
        val held = mutableListOf<Pair<String, Any>>()
        setContent { holder(line) { held += it.key to remember { Any() } } }
        waitForIdle()
        mainClock.autoAdvance = false
        line = Line("b", "next")
        mainClock.advanceTimeBy(FRAME_MS * 2)
        assertEquals(1, held.filter { it.first == "a" }.distinct().size, "the leaving content was rebuilt as it stopped being current")
    }

    @Test
    fun aStripCellSlidingOutKeepsWhatItHoldsInsteadOfRebuildingIt() = runComposeUiTest {
        leavingKeepsWhatItHolds { line, content -> Strip(line, { it.key }, Modifier.size(100.dp), content) }
    }

    @Test
    fun aFadingLayerKeepsWhatItHoldsInsteadOfRebuildingIt() = runComposeUiTest {
        leavingKeepsWhatItHolds { line, content -> Layers(line, { it.key }, Modifier.size(100.dp)) { content(it) } }
    }

    @Test
    fun anOfferWaitsForItsArtThenShowsAtOnce() = runComposeUiTest {
        val ready = mutableStateMapOf(1 to true)
        var offer by mutableIntStateOf(1)
        var shown = 0
        setContent { shown = rememberAdmitted(offer, { it }) { ready[it] == true } }
        waitForIdle()
        mainClock.autoAdvance = false
        offer = 2
        mainClock.advanceTimeBy(HELD_MS)
        assertEquals(1, shown, "an offer whose art is not ready replaces the shown value")
        ready[2] = true
        mainClock.advanceTimeBy(FRAME_MS * 2)
        assertEquals(2, shown, "an offer whose art became ready is still held")
    }

    @Test
    fun anOfferWhoseArtNeverComesShowsAtTheDeadline() = runComposeUiTest {
        var offer by mutableIntStateOf(1)
        var shown = 0
        setContent { shown = rememberAdmitted(offer, { it }) { it == 1 } }
        waitForIdle()
        mainClock.autoAdvance = false
        offer = 2
        mainClock.advanceTimeBy(HELD_MS)
        assertEquals(1, shown, "the offer showed before its art had $ADMIT_MS ms")
        mainClock.advanceTimeBy(PAST_DEADLINE_MS - HELD_MS)
        assertEquals(2, shown, "the offer is held past the $ADMIT_MS ms deadline")
    }

    @Test
    fun rapidOffersShareTheFirstDeadlineInsteadOfExtendingIt() = runComposeUiTest {
        var offer by mutableIntStateOf(1)
        var shown = 0
        setContent { shown = rememberAdmitted(offer, { it }) { it == 1 } }
        waitForIdle()
        mainClock.autoAdvance = false
        offer = 2
        mainClock.advanceTimeBy(HELD_MS)
        offer = 3
        mainClock.advanceTimeBy(PAST_DEADLINE_MS - HELD_MS)
        assertEquals(3, shown, "a newer offer restarted the $ADMIT_MS ms wait")
    }

    @Test
    fun aNestedArrivalWaitsForTheSlowestMoverAround() = runComposeUiTest {
        val around = Arrivals(null)
        val inside = Arrivals(around)
        setContent {
            around.Mover { OUTER_ARRIVED }
            inside.Mover { 1f }
        }
        waitForIdle()
        assertEquals(OUTER_ARRIVED, inside.progress(), "a text inside reads its own arrival and ignores the art arriving around it")
    }

    @Test
    fun aTextHalfRevealedByItsArrivalFadesOutFromWhereItIsWhenTheNextArrivalStarts() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "a"))
        var arrived by mutableFloatStateOf(1f)
        val around = Arrivals(null)
        mainClock.autoAdvance = false
        setContent {
            around.Mover { arrived }
            Box(Modifier.size(SWATCH_DP.dp).background(Color.Black)) {
                CompositionLocalProvider(LocalArrivals provides around) {
                    Exchange(line, { it.key }, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Color.White)) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "b")
        arrived = 0f
        mainClock.advanceTimeBy(SETTLE_MS)
        arrived = HALF_ARRIVED
        mainClock.advanceTimeBy(FRAME_MS * 2)
        val shown = shade()
        line = Line("c", "c")
        arrived = 0f
        mainClock.advanceTimeBy(FRAME_MS)
        val next = shade()
        assertTrue(shown > MIN_SHOWN, "the entering text was not revealed by its arrival: $shown")
        assertTrue(next >= shown - MAX_FADE_STEP, "the text dropped from $shown to $next in one frame instead of fading out")
    }

    @Test
    fun anExchangeMovedOutOfItsArrivalMidFadeStillFadesIn() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "a"))
        var arriving by mutableStateOf(true)
        val around = Arrivals(null)
        mainClock.autoAdvance = false
        setContent {
            around.Mover { 1f }
            Box(Modifier.size(SWATCH_DP.dp).background(Color.Black)) {
                CompositionLocalProvider(LocalArrivals provides around.takeIf { arriving }) {
                    Exchange(line, { it.key }, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Color.White)) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        line = Line("b", "b")
        mainClock.advanceTimeBy(MID_FADE_IN_MS)
        arriving = false
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(shade() > SHOWN, "the exchange froze at ${shade()} when its arrival went away mid fade")
    }

    private fun ComposeUiTest.rebuildsOnceAfterAHiddenSwap(holder: @Composable (Line, @Composable (Line) -> Unit) -> Unit) {
        var line by mutableStateOf(Line("a", "a"))
        val shown = mutableStateOf(false)
        val held = mutableListOf<Pair<String, Any>>()
        setContent {
            CompositionLocalProvider(LocalTilesShown provides shown) { holder(line) { held += it.key to remember { Any() } } }
        }
        waitForIdle()
        line = Line("b", "b")
        waitForIdle()
        shown.value = true
        line = Line("b", "b2")
        waitForIdle()
        assertEquals(1, held.filter { it.first == "b" }.distinct().size, "the face swapped while hidden was built again once the card showed")
    }

    @Test
    fun aLayerSwappedWhileHiddenIsNotBuiltAgainWhenTheCardShows() = runComposeUiTest {
        rebuildsOnceAfterAHiddenSwap { line, content -> Layers(line, { it.key }, Modifier.size(100.dp)) { content(it) } }
    }

    @Test
    fun aStripCellSwappedWhileHiddenIsNotBuiltAgainWhenTheCardShows() = runComposeUiTest {
        rebuildsOnceAfterAHiddenSwap { line, content -> Strip(line, { it.key }, Modifier.size(100.dp), content) }
    }

    @Test
    fun aLayerComingBackWhileItFadesOutKeepsWhatItHolds() = runComposeUiTest {
        var line by mutableStateOf(Line("a", "a"))
        val held = mutableListOf<Pair<String, Any>>()
        setContent { Layers(line, { it.key }, Modifier.size(100.dp)) { held += it.key to remember { Any() } } }
        waitForIdle()
        mainClock.autoAdvance = false
        line = Line("b", "b")
        mainClock.advanceTimeBy(MID_FADE_IN_MS)
        line = Line("a", "a")
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(1, held.filter { it.first == "a" }.distinct().size, "the layer coming back was built again instead of returning")
    }

    @Test
    fun anOfferReleasedAtTheDeadlineWaitsForItsArtAgainWhenItComesBack() = runComposeUiTest {
        var offer by mutableIntStateOf(1)
        var shown = 0
        setContent { shown = rememberAdmitted(offer, { it }) { it == 1 } }
        waitForIdle()
        mainClock.autoAdvance = false
        offer = 2
        mainClock.advanceTimeBy(PAST_DEADLINE_MS)
        offer = 1
        mainClock.advanceTimeBy(FRAME_MS * 2)
        offer = 2
        mainClock.advanceTimeBy(HELD_MS)
        assertEquals(1, shown, "an offer released once skipped the wait for its art the next time")
    }

    @Test
    fun artGivenUpOnAndDroppedIsWaitedForAgainWhenItComesBack() = runComposeUiTest {
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(CACHE_BYTES).build() }
            .components { add(Fetcher.Factory<Uri> { _, _, _ -> Fetcher { awaitCancellation() } }) }
            .build()
        loader.memoryCache!![MemoryCache.Key(READY_ART)] = MemoryCache.Value(BlankArt)
        val store = ArtStore(loader, PlatformContext.INSTANCE)
        var offer by mutableStateOf(READY_ART)
        var shown = ""
        setContent { shown = store.admit(offer, { it }, 1) { listOf(it) } }
        waitForIdle()
        mainClock.autoAdvance = false
        offer = HUNG_ART
        mainClock.advanceTimeBy(PAST_DEADLINE_MS)
        offer = READY_ART
        mainClock.advanceTimeBy(FRAME_MS * 2)
        offer = HUNG_ART
        mainClock.advanceTimeBy(HELD_MS)
        assertEquals(READY_ART, shown, "art given up on once was shown missing at once the next time instead of waited for")
    }

    private object BlankArt : Image {
        override val size = 1L
        override val width = 1
        override val height = 1
        override val shareable = true

        override fun draw(canvas: Canvas) = Unit
    }

    private fun ComposeUiTest.shade(): Float {
        val px = onRoot().captureToImage().toPixelMap()
        return px[px.width / 2, px.height / 2].red
    }
}
