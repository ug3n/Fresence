package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.media.ClipDecoder
import app.fresence.ui.rooms.FileFrameRecorder
import app.fresence.ui.rooms.FileFrameRecorder.Trace
import app.fresence.uikit.captureToImage
import app.fresence.uikit.playheadProblem
import app.fresence.uikit.playheadStallProblem
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val HANDOFF_STEP = 2
private const val MIN_COMPARED = 20
private const val D1_FRAMES = 19
private const val D1_MIN_ADVANCE = 10

@OptIn(ExperimentalTestApi::class)
class ClipPlayheadTest : ClipPlayheadRig() {
    @Test
    fun aClipOpenedFromItsTileGoesOnFromTheTilesFrame() = runPhoneUiTest {
        openCounterTile()
        val played = shownPlayhead()
        assertPlayheadKeepsOn("open from the tile", played) { if (it == 0) openViewer() }
    }

    @Test
    fun aClipClosedWithTheButtonLandsInItsTileOnTheViewersFrame() = runPhoneUiTest {
        openCounterTile()
        openViewer()
        settle()
        val played = shownPlayhead()
        assertPlayheadKeepsOn("tap close", played) { if (it == 0) onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun aClipDraggedClosedLandsInItsTileOnTheViewersFrame() = runPhoneUiTest {
        openCounterTile()
        openViewer()
        settle()
        val played = shownPlayhead()
        assertPlayheadKeepsOn("drag close", played) { if (it == 0) swipeDown() }
    }

    @Test
    fun aPlayingClipTileThatLeftTheScreenAndCameBackGoesOnInsteadOfShowingItsFirstFrame() = runPhoneUiTest {
        openCounterTile()
        val played = shownPlayhead()
        assertPlayheadKeepsOn("tile back on screen", played) {
            if (it == 0) tilesShown.value = false
            if (it == 2) tilesShown.value = true
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipPlayheadReturnTest : ClipPlayheadRig() {
    @Test
    fun aClipPageSwipedBackToGoesOnFromItsLastFrame() = runPhoneUiTest {
        openCounterTile(withPhoto = true)
        openViewer()
        settle()
        val photoFirst = shownPlayhead() == null
        if (photoFirst) {
            swipeAcross()
            settle()
        }
        val played = shownPlayhead()
        if (photoFirst) swipeBack() else swipeAcross()
        settle()
        if (shownPlayhead() != null) fail("the swipe did not leave the clip page")
        assertPlayheadKeepsOn("swipe onto the clip page", played, startsOnLanding = true) { if (it == 0) if (photoFirst) swipeAcross() else swipeBack() }
    }

    @Test
    fun aClipTileGoesOnFromItsFrameWhenItsSoundIsTurnedOnAndOff() = runPhoneUiTest {
        openCounterTile()
        val played = shownPlayhead()
        assertPlayheadKeepsOn("tile sound on and off", played) {
            if (it == 0) onNode(isToggleable()).performClick()
            if (it == SOUND_ON_FRAMES) onNode(isToggleable()).performClick()
        }
    }

    @Test
    fun aClipThatEndedInTheViewerAndLoopedInItsTileReopensPlayingOnFromTheTilesFrameInsteadOfItsFirstFrameWithTheReplayIcon() = runPhoneUiTest {
        openCounterTile(decoder = endingCounterClips())
        openViewer()
        repeat(ENDING_FRAMES * 2) { if (!glyphShown()) frame() }
        if (!glyphShown()) fail("the clip never ended in the viewer")
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        tilesShown.value = false
        settle()
        tilesShown.value = true
        repeat(ENDING_FRAMES) { if (!loopsAgain(shownPlayhead())) frame() }
        val played = shownPlayhead()
        if (!loopsAgain(played)) fail("the tile did not loop the clip again after it came back on screen, it shows $played")
        val player = cards.media.store.players[COUNTER_FILE]
        assertPlayheadKeepsOn("reopen after the end", played) { if (it == 0) openViewer() }
        if (glyphShown()) fail("reopen after the end: the viewer shows the replay or play icon over a clip its tile plays")
        if (cards.media.store.players[COUNTER_FILE] !== player) fail("reopen after the end: the viewer plays another player than the tile's")
    }

    @Test
    fun everyPlaceOfAFileDrawsTheFrameThePlayerHolds() = runComposeUiTest {
        val trace = scripted()
        val compared = trace.frames.withIndex().filter { (_, f) -> f.source != null && f.places().isNotEmpty() }
        assertTrue(compared.size >= MIN_COMPARED, "only ${compared.size} frames compared a place with the player's frame, need $MIN_COMPARED")
        val split = compared.filter { (_, f) -> f.places().any { abs(it - f.source!!) > HANDOFF_STEP } }
        val shown = split.take(5).map { (i, f) -> "$i player=${f.source} ${f.places()}" }
        assertEquals(emptyList(), split.map { it.index }, "places draw another frame than the file's player: $shown")
    }

    @Test
    fun aHandOffFrameEqualsTheFrameBeforeIt() = runComposeUiTest {
        val trace = twitched(seed = 7)
        val steps = trace.handOffs()
        val bad = steps.filter { abs(it.third - it.second) > HANDOFF_STEP }
        assertEquals(
            emptyList(),
            bad.take(5),
            "hand-offs (frame, before, after) change the picture by more than $HANDOFF_STEP frames of the counter, of ${steps.size}",
        )
        assertTrue(steps.isNotEmpty(), "the seeded script never handed a frame from one place to another")
    }

    @Test
    fun noPlaceIsEmptyOnceAPosterExists() = runComposeUiTest {
        val trace = scripted()
        val firstSeen = trace.frames.indexOfFirst { it.pill != null }
        assertTrue(firstSeen >= 0, "the pill thumb never showed the clip's poster")
        val flightBlank = trace.frames.withIndex().filter { (_, f) -> f.flying && f.big == null }.map { it.index }
        val firstUp = trace.frames.indexOfFirst { it.up }
        val thumbBlank = trace.frames.withIndex().filter { (i, f) -> i in firstSeen + 1 until firstUp && f.pill == null }.map { it.index }
        assertEquals(emptyList(), flightBlank, "the flight overlay draws no frame of the file at these frames")
        assertEquals(emptyList(), thumbBlank, "the pill thumb is empty at these frames although no viewer is up")
    }

    @Test
    fun positionNeverGoesBackWithoutARewind() = runComposeUiTest {
        val trace = scripted()
        val series = mapOf(
            "pill" to trace.frames.map { it.pill },
            "page" to trace.frames.map { if (it.flying) null else it.big },
            "flight" to trace.frames.map { if (it.flying) it.big else null },
            "any" to trace.frames.map { it.places().firstOrNull() },
        )
        val problems = series.mapNotNull { (name, shown) -> playheadProblem(name, shown) }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun aClipOpenedFromThePillAdvancesWithin300ms() = runComposeUiTest {
        val trace = scripted()
        val landed = trace.clipPageAt
        assertTrue(landed >= 0, "the clip page never showed a frame after the swipe")
        val shown = trace.frames.drop(landed).take(D1_FRAMES).mapNotNull { it.big }
        assertTrue(shown.size >= D1_FRAMES / 2, "the clip page drew no frame in 300 ms: $shown")
        assertTrue(shown.last() - shown.first() >= D1_MIN_ADVANCE, "the clip opened from the pill sits on ${shown.first()} for 300 ms: $shown")
    }

    private val recorder = FileFrameRecorder()

    private fun ComposeUiTest.scripted(): Trace = with(recorder) { scriptedTrace() }

    private fun ComposeUiTest.twitched(seed: Int): Trace = with(recorder) { twitchedTrace(seed) }
}

@OptIn(ExperimentalTestApi::class)
abstract class ClipPlayheadRig : MediaFlickerRig() {
    protected fun ComposeUiTest.glyphShown() = onAllNodesWithTag(CLIP_GLYPH_TAG).fetchSemanticsNodes().isNotEmpty()

    protected fun loopsAgain(at: Int?) = at != null && at in MIN_PLAYED until ENDING_FRAMES / 2

    protected fun ComposeUiTest.openCounterTile(withPhoto: Boolean = false, decoder: ClipDecoder = counterClips()) {
        cards = CardAmbient(decoder)
        val clip = clipOf("clip_counter", start + 1.hours, start - 1.hours / 120).toReel(COUNTER_FILE)
        openSeries((if (withPhoto) photos().take(1) else emptyList()) + clip, WidgetKind.PHOTOS, opened = false)
        settle()
    }

    protected fun ComposeUiTest.swipeBack() = onRoot().performTouchInput {
        val y = height * 0.3f
        swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), durationMillis = 200)
    }

    protected fun ComposeUiTest.shownPlayhead(): Int? = onRoot().captureToImage().toPixelMap().playhead()

    protected fun ComposeUiTest.assertPlayheadKeepsOn(
        name: String,
        played: Int?,
        startsOnLanding: Boolean = false,
        action: ComposeUiTest.(frame: Int) -> Unit,
    ) {
        val playedTo = assertNotNull(played, "$name: the clip was not on screen before the action")
        if (playedTo < MIN_PLAYED) fail("$name: the clip played only to $playedTo before the action")
        val shown = List(RECORDED_FRAMES + LANDING_FRAMES) {
            action(it)
            frame()
            shownPlayhead()
        }
        if (shown.none { it != null }) fail("$name: the clip was never on screen after the action")
        playheadProblem(name, shown, playedTo)?.let { fail(it) }
        if (!startsOnLanding) playheadStallProblem(name, shown, limit = HANDOVER_FRAMES)?.let { fail(it) }
        if (mostRuns.get() > 1) fail("$name: ${mostRuns.get()} players decoded the one file at once")
    }

    private val runs = AtomicInteger()
    private val mostRuns = AtomicInteger()

    private fun counterClips() = FakeClipDecoder(
        still = { counterFrame(0) },
        soundIn = { true },
        mutedShows = true,
        playsOn = Dispatchers.Unconfined,
        playing = { _, from, show ->
            mostRuns.accumulateAndGet(runs.incrementAndGet(), ::maxOf)
            try {
                val shownFrom = frames.value + DECODE_FRAMES
                val skipped = ((from ?: Duration.ZERO) / FRAME).toLong()
                frames.first { frame ->
                    val played = frame - shownFrom + skipped
                    if (frame >= shownFrom) show(counterFrame(played.toInt()), FRAME * played.toInt(), COUNTER_LENGTH)
                    false
                }
            } finally {
                val stopping = frames.value
                withContext(NonCancellable) { withTimeoutOrNull(STOP_WAIT) { frames.first { it > stopping } } }
                runs.decrementAndGet()
            }
        },
    )

    protected fun endingCounterClips() = object : ClipDecoder {
        override val playsOn = Dispatchers.Unconfined

        override fun firstFrame(file: String) = counterFrame(0)

        override fun hasSound(file: String) = true

        override suspend fun play(
            file: String,
            sound: Boolean,
            limit: Duration?,
            pausedAt: StateFlow<Duration?>,
            show: (ImageBitmap, Duration, Duration) -> Unit,
        ) {
            mostRuns.accumulateAndGet(runs.incrementAndGet(), ::maxOf)
            try {
                val shownFrom = frames.value + DECODE_FRAMES
                val skipped = ((pausedAt.value ?: Duration.ZERO) / FRAME).toLong()
                frames.first { frame ->
                    val played = frame - shownFrom + skipped
                    val ends = sound && played >= ENDING_FRAMES - 1
                    val at = if (sound) minOf(played, ENDING_FRAMES - 1L) else played % ENDING_FRAMES
                    if (frame >= shownFrom) show(counterFrame(at.toInt()), FRAME * at.toInt(), FRAME * ENDING_FRAMES)
                    frame >= shownFrom && ends
                }
            } finally {
                runs.decrementAndGet()
            }
        }
    }

    protected companion object {
        const val COUNTER_FILE = "clip_counter.mp4"
        const val ENDING_FRAMES = 240
        const val MIN_PLAYED = 10
        const val SOUND_ON_FRAMES = 30
        const val COUNTER_BLUE = 204
        const val COUNTER_HIGH_STEP = 16
        const val COUNTER_HIGH_FROM = 8
        const val CHANNEL_SLACK = 1
        const val HANDOVER_FRAMES = DECODE_FRAMES.toInt() + 2
        val STOP_WAIT = 100.milliseconds
        val COUNTER_LENGTH = 60.seconds

        fun counterFrame(n: Int): ImageBitmap = solid(
            Color(
                red = n % 256,
                green = n / 256 * COUNTER_HIGH_STEP + COUNTER_HIGH_FROM,
                blue = COUNTER_BLUE,
            ),
        )

        fun PixelMap.playhead(): Int? {
            val seen = HashMap<Int, Int>()
            for (x in 0 until width) {
                for (y in 0 until height) {
                    val c = this[x, y]
                    val blue = (c.blue * 255).roundToInt()
                    if (abs(blue - COUNTER_BLUE) > CHANNEL_SLACK) continue
                    val green = (c.green * 255).roundToInt() - COUNTER_HIGH_FROM
                    val high = (green + COUNTER_HIGH_STEP / 2).floorDiv(COUNTER_HIGH_STEP)
                    if (high < 0 || abs(green - high * COUNTER_HIGH_STEP) > CHANNEL_SLACK) continue
                    val n = high * 256 + (c.red * 255).roundToInt()
                    seen[n] = (seen[n] ?: 0) + 1
                }
            }
            return seen.filterValues { it > MIN_SEEN_PIXELS }.keys.minOrNull()
        }
    }
}
