package app.fresence.card.tile

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.VIEWER_FIGURE
import app.fresence.card.media.VIEWER_HEADER
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_SEEK_TIME
import app.fresence.media.ClipDecoder
import app.fresence.media.ClipVideo
import app.fresence.media.strip.ClipStripDecoder
import app.fresence.media.strip.ClipStripReader
import app.fresence.ui.app.TileTime
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.captureToImage
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.retreatProblem
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.theme.LocalDarkColorScheme
import app.fresence.uikit.traceFrames
import kotlinx.coroutines.awaitCancellation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerFilmTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val clip = FakeClipDecoder(playhead = 2.seconds, length = LENGTH, showsSeeks = true, soundIn = { true })

    @Test
    fun aDragOnTheOpenFilmSeeksAndLeavesThePost() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start)) + List(5) { shot("p$it", 8 - it, start) })
        val film = film()
        onRoot().performTouchInput {
            down(film.center)
            repeat(6) { moveBy(Offset(film.width / 24, 0f), delayMillis = 16) }
        }
        settle(100.milliseconds)
        val held = assertNotNull(clip.pauses.getValue("a.mp4").value, "the drag did not seek")
        assertTrue(held in 6.seconds..9.seconds, "the drag sought $held")
        assertEquals("1 / 6", post())
        onRoot().performTouchInput { up() }
        settle(1.seconds)
        assertEquals("1 / 6", post())
        assertNull(clip.pauses.getValue("a.mp4").value, "the clip did not play on after the seek")
    }

    @Test
    fun aDragFromAnotherPreviewScrubsTheRowAndLeavesTheClipWhereItWas() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start)) + List(5) { shot("p$it", 8 - it, start) })
        val film = film()
        val touched = film.right + 20f
        onRoot().performTouchInput {
            down(Offset(touched, film.center.y))
            moveBy(Offset(-viewConfiguration.touchSlop - 1f, 0f))
            moveBy(Offset(-2f, 0f))
        }
        settle(32.milliseconds)
        assertEquals("2 / 6", post(), "the preview the finger landed on is not the chosen one")
        settle(1.seconds)
        assertEquals("2 / 6", post(), "the film rolled up and the preview left the finger")
        assertNull(clip.pauses.getValue("a.mp4").value, "a scrub of the row sought the clip")
        onRoot().performTouchInput { up() }
        settle(1.seconds)
        assertEquals("2 / 6", post())
        onNodeWithTag(VIEWER_METER).assertDoesNotExist()
    }

    @Test
    fun aDragToTheRightGoesToLaterPostsAndTheFigureStaysUnderTheFinger() = runSkikoComposeUiTest(PhoneWindow) {
        open(List(12) { shot("p$it", 12 - it, start) }, page = 4)
        val row = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().boundsInRoot
        var finger = row.center.x - 60f
        onRoot().performTouchInput {
            down(Offset(finger, row.center.y))
            repeat(2) { moveBy(Offset(viewConfiguration.touchSlop, 0f)) }
            finger += 2 * viewConfiguration.touchSlop
        }
        settle(1.seconds)
        val from = number()
        repeat(5) {
            onRoot().performTouchInput { moveBy(Offset(2 * PREVIEW_PITCH / 5, 0f), delayMillis = 16) }
            finger += 2 * PREVIEW_PITCH / 5
            settle(16.milliseconds)
            assertEquals(finger, figure().fetchSemanticsNode().boundsInRoot.center.x, 1.5f, "the figure left the finger")
        }
        assertEquals(from + 2, number())
        settle(1.seconds)
        assertEquals(finger, figure().fetchSemanticsNode().boundsInRoot.center.x, 1.5f, "the row moved under a still finger")
        onRoot().performTouchInput { up() }
        settle(1.seconds)
        assertEquals(from + 2, number())
        assertEquals(row.center.x, figure().fetchSemanticsNode().boundsInRoot.center.x, 1.5f, "the row did not settle in the middle")
    }

    @Test
    fun aFingerHeldAtTheEdgeOfTheRowReachesTheLastPost() = runSkikoComposeUiTest(PhoneWindow) {
        open(List(20) { shot("p$it", 20 - it, start) }, page = 2)
        val row = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput {
            down(row.center)
            repeat(8) { moveBy(Offset((row.width / 2 - 4f) / 8, 0f), delayMillis = 16) }
        }
        settle(5.seconds)
        assertEquals("20 / 20", post())
        onRoot().performTouchInput { up() }
        settle(1.seconds)
        assertEquals("20 / 20", post())
    }

    @Test
    fun aTapOnTheFilmSeeksThereAndATapOnTheClipPauses() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val film = film()
        onRoot().performTouchInput { click(film.center) }
        settle(1.seconds)
        assertEquals("0:05 / 0:10", onNodeWithTag(VIEWER_METER).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        assertNull(clip.pauses.getValue("a.mp4").value, "a tap on the film paused the clip")
        onRoot().performTouchInput { click(Offset(centerX, centerY)) }
        settle(1.seconds)
        assertEquals(5.seconds, clip.pauses.getValue("a.mp4").value)
        onRoot().performTouchInput { click(Offset(centerX, centerY)) }
        settle(1.seconds)
        assertNull(clip.pauses.getValue("a.mp4").value, "the second tap did not play the clip on")
    }

    @Test
    fun theCurrentPostIsOutlinedAndCarriesNoNumber() = runSkikoComposeUiTest(PhoneWindow) {
        open(List(4) { shot("p$it", 9 - it, start) }, page = 2)
        assertEquals("3 / 4", post())
        onNodeWithText("3").assertDoesNotExist()
        assertTrue(outlinesAPreviewAt(figure().fetchSemanticsNode().boundsInRoot.center), "no outline around the current preview")
    }

    @Test
    fun aTapOnTheFigurePausesAndPlaysWithoutSeeking() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val on = figure().fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { click(on) }
        settle(1.seconds)
        assertEquals(2.seconds, clip.pauses.getValue("a.mp4").value)
        onRoot().performTouchInput { click(on) }
        settle(1.seconds)
        assertNull(clip.pauses.getValue("a.mp4").value, "the second tap did not play the clip on")
    }

    @Test
    fun thePauseTurnsIntoThePlayGlyphInFullInk() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val on = figure().fetchSemanticsNode().boundsInRoot.center
        val resting = inkOnTheFigure(PLAYHEAD_SIDE)
        onRoot().performTouchInput { click(on) }
        val inks = List(GLYPH_FRAMES) {
            settle(16.milliseconds)
            inkOnTheFigure(PLAYHEAD_SIDE)
        }
        assertTrue(inks.min() > resting * SAME_INK, "the glyph pales on its way: $inks, $resting at rest")
    }

    @Test
    fun thePlayheadIsACookieWhileTheClipPlaysAndACircleWhileItIsPaused() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val on = figure().fetchSemanticsNode().boundsInRoot.center
        val playing = coveredAtTheEdge(PLAYHEAD_SIDE)
        assertTrue(playing < EDGE_SAMPLES * 3 / 4, "the playhead of a playing clip is round: $playing of $EDGE_SAMPLES of its edge covered")
        onRoot().performTouchInput { click(on) }
        settle(1.seconds)
        assertEquals(EDGE_SAMPLES, coveredAtTheEdge(PLAYHEAD_SIDE), "a paused clip rests as a circle")
    }

    @Test
    fun aFingerHeldStillOnTheFilmLiftsNothingOverTheRowAndShowsTheTime() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val film = film()
        val resting = figure().fetchSemanticsNode().boundsInRoot.center.y
        onRoot().performTouchInput { down(film.center) }
        settle(300.milliseconds)
        onNodeWithTag(VIEWER_HEADER).assertIsDisplayed()
        settle(1.seconds)
        onNodeWithTag(VIEWER_SEEK_TIME).assertIsDisplayed()
        assertEquals(resting, figure().fetchSemanticsNode().boundsInRoot.center.y, 1f)
        assertEquals(0, primaryDrawnOverTheRow(), "something is drawn over the row under a held finger")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aSecondFingerTapWhileOneRestsOnTheFigureLeavesTheClipPaused() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val on = figure().fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { click(on) }
        settle(1.seconds)
        onRoot().performTouchInput {
            down(0, on)
            down(1, Offset(centerX, centerY))
            up(1)
        }
        settle(1.seconds)
        assertNotNull(clip.pauses.getValue("a.mp4").value, "the second finger played the clip on")
        onRoot().performTouchInput { up(0) }
        settle(1.seconds)
        assertNull(clip.pauses.getValue("a.mp4").value, "the tap on the figure did not play the clip on")
    }

    @Test
    fun aDragOfThePlayheadSeeksAndShowsNothingOverTheRow() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val resting = figure().fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput {
            down(resting)
            repeat(4) { moveBy(Offset(16f, 0f), delayMillis = 16) }
        }
        settle(1.seconds)
        assertNotNull(clip.pauses.getValue("a.mp4").value, "a drag from the figure did not seek")
        assertEquals(resting.y, figure().fetchSemanticsNode().boundsInRoot.center.y, 1f)
        assertEquals(0, primaryDrawnOverTheRow(), "something is drawn over the row under a seek")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aScrubOfTheRowRollsTheOutlineAndShowsNothingOverTheRow() = runSkikoComposeUiTest(PhoneWindow) {
        open(List(6) { shot("p$it", 9 - it, start) })
        val resting = figure().fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput {
            down(resting)
            moveBy(Offset(viewConfiguration.touchSlop + 1f, 0f))
            repeat(4) { moveBy(Offset(20f, 0f), delayMillis = 16) }
        }
        settle(1.seconds)
        assertEquals("3 / 6", post())
        onNodeWithText("3").assertDoesNotExist()
        val rolled = figure().fetchSemanticsNode().boundsInRoot.center
        assertEquals(resting.y, rolled.y, 1f)
        assertTrue(rolled.x > resting.x + 60f, "the outline stayed at ${rolled.x}")
        assertTrue(outlinesAPreviewAt(rolled), "no outline at the preview under the finger")
        assertEquals(0, primaryDrawnOverTheRow(), "something is drawn over the row under a scrub")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aSingleClipShowsItsFilmAloneWithSound() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start)))
        onNodeWithTag(VIEWER_DOTS).assertDoesNotExist()
        val film = film()
        assertEquals(196f, film.width, 1f)
        val sound = onNode(isToggleable()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(sound.bottom < film.top, "the sound $sound over the film $film")
    }

    @Test
    fun theTimeShowsAboveTheFilmOnlyWhileItIsSought() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        val film = film()
        onNodeWithTag(VIEWER_SEEK_TIME).assertIsNotDisplayed()
        onRoot().performTouchInput {
            down(film.center)
            repeat(4) { moveBy(Offset(10f, 0f), delayMillis = 16) }
        }
        settle(1.seconds)
        val time = onNodeWithTag(VIEWER_SEEK_TIME).assertIsDisplayed()
        val sought = onNodeWithTag(VIEWER_METER).fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        time.assertTextEquals(sought)
        val bubble = time.fetchSemanticsNode().boundsInRoot
        assertTrue(bubble.bottom <= film.top, "the time $bubble is over the film $film")
        assertEquals(film.center.x, bubble.center.x, 1f)
        onRoot().performTouchInput { up() }
        settle(1.seconds)
        onNodeWithTag(VIEWER_SEEK_TIME).assertIsNotDisplayed()
    }

    @Test
    fun aScreenReaderSeeksInTheFilm() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)))
        onNodeWithTag(VIEWER_METER).performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
        settle(1.seconds)
        assertEquals("0:07 / 0:10", onNodeWithTag(VIEWER_METER).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun thePlayheadDoesNotJumpWhenOneClipIsSwipedToTheNext() = swipesToTheNextPost(listOf(reel("a", 9, start), reel("b", 8, start)))

    @Test
    fun thePlayheadDoesNotDriftBetweenAPhotoAndTheClipItIsSwipedTo() =
        swipesToTheNextPost(listOf(shot("a", 9, start), reel("b", 8, start))) { assertThePlayheadStandsAtTheStartOfItsFilm() }

    @Test
    fun thePlayheadOfAnEndedClipStandsAtTheStartWhenItIsSwipedBackTo() = runSkikoComposeUiTest(PhoneWindow * PIXELS, Density(PIXELS)) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)), decoder = endsOnce())
        settle(1.seconds)
        assertEquals("2 / 2", post(), "the ended clip did not give way to the next post")
        val trace = traceASwipe(from = 0.2f, by = 0.6f)
        assertEquals("1 / 2", post(), "the swipe did not turn the post back")
        trace.assertThePlayheadHoldsItsWay()
        trace.assertThePlayheadStandsAtTheStartOfItsFilm()
    }

    @Test
    fun thePlayheadOfAClipLeftMidwayDoesNotJumpWhenItIsSwipedBackTo() = runSkikoComposeUiTest(PhoneWindow * PIXELS, Density(PIXELS)) {
        open(listOf(reel("a", 9, start), shot("b", 8, start)), decoder = startsWhere(mapOf("a.mp4" to 7.seconds)))
        traceASwipe(from = 0.8f, by = -0.6f)
        assertEquals("2 / 2", post(), "the swipe did not turn the post")
        val trace = traceASwipe(from = 0.2f, by = 0.6f)
        assertEquals("1 / 2", post(), "the swipe did not turn the post back")
        trace.assertThePlayheadHoldsItsWay()
    }

    @Test
    fun theCookieOfAClipPlayingOnTheCardStandsAtItsPlaceAsItOpens() = assertCookieWhereCardPlayed(listOf(reel("a", 9, start)))

    @Test
    fun theCookieOfASwipedToClipStandsAtItsPlaceBeforeItsPlayerReports() = assertCookieWhereCardPlayed(listOf(shot("z", 10, start), reel("a", 9, start)))

    @Test
    fun theCookieOfAClipSwipedToAgainStandsWhereTheCardPlayedOnTo() =
        assertCookieWhereCardPlayed(listOf(shot("z", 10, start), reel("a", 9, start)), playsOnTo = 9.seconds)

    @Test
    fun theCookieOfAClipTheViewerPlayedStandsWhereTheCardPlayedOnTo() =
        assertCookieWhereCardPlayed(listOf(shot("z", 10, start), reel("a", 9, start)), playsOnTo = 9.seconds, reports = 2)

    @Test
    fun aClipThatRestedOnItsEndOpensFromItsStart() = runSkikoComposeUiTest(PhoneWindow) {
        val card = CardAmbient(FilmDecoder(FakeClipDecoder(mutedShows = true, playing = { _, _, _ -> awaitCancellation() })))
        val player = card.media.store.players.share("a.mp4", "tile")
        player.shows(ImageBitmap(1, 1), LENGTH, LENGTH)
        player.ended = true
        openHosted(card) { listOf(reel("a", 9, start)) }
        settle(2.seconds)
        assertEquals(Duration.ZERO, player.at, "the viewer plays on from the end the tile rested on")
    }

    @Test
    fun theCookieOfAClipDownloadedInTheOpenViewerStandsAtItsPlace() = runSkikoComposeUiTest(PhoneWindow) {
        val card = CardAmbient(FilmDecoder(FakeClipDecoder(mutedShows = true, playing = { _, _, _ -> awaitCancellation() })))
        var file by mutableStateOf<String?>(null)
        openHosted(card) { listOf(reel("a", 9, start).copy(file = file)) }
        settle(2.seconds)
        file = "a.mp4"
        settle(2.seconds)
        checkNotNull(card.media.store.players["a.mp4"]).shows(ImageBitmap(1, 1), 7.seconds, LENGTH)
        settle(2.seconds)
        assertCookieStandsAt(7.seconds)
    }

    private fun ComposeUiTest.openHosted(card: CardAmbient, items: () -> List<SeriesItem>) {
        mainClock.autoAdvance = false
        setContent {
            val posts = items()
            val series = remember(posts) { TileSeries(posts, emptySet()) {} }
            TileTime(start, *LocalCardAmbient providesWithMedia card, LocalDarkColorScheme provides Scheme) {
                MaterialTheme { WithFullScreen(on = true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
    }

    private fun ComposeUiTest.assertCookieStandsAt(played: Duration) {
        val film = film()
        val expected = film.left + FILM_EDGE + (film.width - 2 * FILM_EDGE) * (played / LENGTH).toFloat()
        val stands = figure().fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(abs(stands - expected) < 2f, "the cookie stands at $stands, the card played up to $expected")
    }

    // The card plays the clip first; of the players only the first [reports] report.
    private fun assertCookieWhereCardPlayed(items: List<SeriesItem>, playsOnTo: Duration? = null, reports: Int = 1) = runSkikoComposeUiTest(PhoneWindow) {
        val ambient = arrayOfNulls<CardAmbient>(1)
        var plays = 0
        val decoder = FakeClipDecoder(
            mutedShows = true,
            playing = { _, _, show ->
                if (plays++ < reports) show(ImageBitmap(1, 1), 7.seconds, LENGTH)
                awaitCancellation()
            },
        )
        var viewing by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            val series = remember { TileSeries(items, emptySet()) {} }
            val card = remember { CardAmbient(FilmDecoder(decoder)).also { ambient[0] = it } }
            TileTime(start, *LocalCardAmbient providesWithMedia card, LocalDarkColorScheme provides Scheme) {
                MaterialTheme {
                    ClipVideo("a.mp4", sound = false, limit = null, onEnded = {}, modifier = Modifier.size(50.dp))
                    if (viewing) WithFullScreen(on = true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) }
                }
            }
        }
        settle(1.seconds)
        viewing = true
        settle(CARD_RESIZE_MS.milliseconds * 4)
        if (items.size > 1) onRoot().performTouchInput { swipeLeft() }
        settle(2.seconds)
        if (playsOnTo != null) {
            onRoot().performTouchInput { swipeRight() }
            settle(2.seconds)
            checkNotNull(ambient[0]?.media?.store?.players?.get("a.mp4")).shows(ImageBitmap(1, 1), playsOnTo)
            onRoot().performTouchInput { swipeLeft() }
            settle(2.seconds)
        }
        assertCookieStandsAt(playsOnTo ?: 7.seconds)
    }

    private fun swipesToTheNextPost(items: List<SeriesItem>, page: Int = 0, also: FrameTrace.() -> Unit = {}) =
        runSkikoComposeUiTest(PhoneWindow * PIXELS, Density(PIXELS)) {
            open(items, page, startsWhere(mapOf("a.mp4" to 7.seconds)))
            val trace = traceASwipe(from = 0.8f, by = -0.6f)
            assertEquals("${page + 2} / ${items.size}", post(), "the swipe did not turn the post")
            trace.assertThePlayheadHoldsItsWay()
            trace.also()
        }

    private fun ComposeUiTest.traceASwipe(from: Float, by: Float): FrameTrace =
        traceFrames(SWIPE_FRAMES + SETTLE_FRAMES, tags = listOf(VIEWER_FIGURE, VIEWER_METER), pixels = true) { frame ->
            onRoot().performTouchInput {
                if (frame == 0) down(Offset(width * from, height / 2f))
                if (frame < SWIPE_FRAMES) moveBy(Offset(width * by / SWIPE_FRAMES, 0f))
                if (frame == SWIPE_FRAMES) up()
            }
        }

    private fun FrameTrace.assertThePlayheadHoldsItsWay() {
        val shown = playheads()
        assertNotNull(shown.last(), "no playhead on the clip the swipe landed on")
        val seen = shown.indices.filter { shown[it] != null }
        val stretches = seen.withIndex().groupBy { (nth, frame) -> frame - nth }.values.map { stretch -> stretch.map { shown[it.value] } }
        stretches.forEach { path ->
            jumpProblem("the playhead", path.zipWithNext { a, b -> abs(b!! - a!!) })?.let { fail(it) }
            retreatProblem("the playhead", path)?.let { fail(it) }
        }
    }

    private fun FrameTrace.assertThePlayheadStandsAtTheStartOfItsFilm() {
        val film = bounds.getValue(VIEWER_METER)
        playheads().forEachIndexed { frame, x ->
            val from = film[frame]?.let { it.left / density + FILM_EDGE } ?: return@forEachIndexed
            if (x != null) assertEquals(from, x, 1f, "frame $frame: the playhead is off the start of its film")
        }
    }

    /** Where the playhead is drawn: between the bars of its mark it is filled at every size. */
    private fun FrameTrace.playheads(): List<Float?> = images.indices.map { frame ->
        val figure = bounds.getValue(VIEWER_FIGURE)[frame] ?: return@map null
        val middle = images[frame][figure.center.x.toInt(), figure.center.y.toInt()]
        (figure.center.x / density).takeIf { oklabDistance(middle, Primary) < SAME_COLOR }
    }

    @Test
    fun theFilmShowsTheFramesOfTheClip() = runSkikoComposeUiTest(PhoneWindow) {
        open(listOf(shot("z", 10, start), reel("film", 9, start), shot("b", 8, start), shot("c", 7, start)), page = 1)
        val film = film()
        val drawn = onRoot().captureToImage().toPixelMap()
        val y = (film.center.y - OVER_THE_PLAYHEAD).toInt()
        val seen = FrameColors.indices.map { drawn[(film.left + film.width * (it + 0.5f) / FrameColors.size).toInt(), y].withoutTheShade() }
        assertEquals(FrameColors, seen)
    }

    private fun Color.withoutTheShade() = maxOf(red, green, blue).let { Color(red / it, green / it, blue / it) }

    private fun ComposeUiTest.figure() = onNodeWithTag(VIEWER_FIGURE)

    private fun ComposeUiTest.outlinesAPreviewAt(centre: Offset): Boolean {
        val drawn = onRoot().captureToImage().toPixelMap()
        val edge = COOKIE_SIDE * 2 / 5..COOKIE_SIDE * 3 / 5
        return edge.any { oklabDistance(drawn[centre.x.toInt() + it, centre.y.toInt()], Primary) < SAME_COLOR }
    }

    private fun ComposeUiTest.primaryDrawnOverTheRow(): Int {
        val x = figure().fetchSemanticsNode().boundsInRoot.center.x.toInt()
        val top = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().boundsInRoot.top.toInt()
        val drawn = onRoot().captureToImage().toPixelMap()
        return (COOKIE_REACH_OVER..LOOKED_OVER).count { oklabDistance(drawn[x, top - it], Primary) < SAME_COLOR }
    }

    private fun ComposeUiTest.coveredAtTheEdge(side: Float): Int {
        val figure = figure().fetchSemanticsNode().boundsInRoot
        val drawn = onRoot().captureToImage().toPixelMap()
        val fill = drawn[figure.center.x.toInt(), (figure.center.y - side * FILL_SAMPLE).toInt()]
        val reach = side / 2 * EDGE_REACH
        return (0 until EDGE_SAMPLES).count {
            val angle = 2 * PI * it / EDGE_SAMPLES
            drawn[(figure.center.x + reach * cos(angle)).toInt(), (figure.center.y + reach * sin(angle)).toInt()] == fill
        }
    }

    private fun ComposeUiTest.inkOnTheFigure(side: Float): Float {
        val figure = figure().fetchSemanticsNode().boundsInRoot
        val drawn = onRoot().captureToImage().toPixelMap()
        val fill = drawn[figure.center.x.toInt(), (figure.center.y - side * FILL_SAMPLE).toInt()]
        val reach = -TEXT_REACH..TEXT_REACH
        return reach.maxOf { x -> reach.maxOf { y -> oklabDistance(drawn[figure.center.x.toInt() + x, figure.center.y.toInt() + y], fill) } }
    }

    private fun ComposeUiTest.film(): Rect = onNodeWithTag(VIEWER_METER).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.post(): String = onNodeWithTag(VIEWER_DOTS).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    private fun ComposeUiTest.number(): Int = post().substringBefore(" /").toInt()

    private fun startsWhere(played: Map<String, Duration>) = FakeClipDecoder(
        soundIn = { true },
        playing = { file, _, show ->
            show(ImageBitmap(1, 1), played[file] ?: Duration.ZERO, LENGTH)
            awaitCancellation()
        },
    )

    private fun endsOnce(): FakeClipDecoder {
        var ended = false
        return FakeClipDecoder(
            soundIn = { true },
            playing = { _, _, show ->
                if (!ended) {
                    ended = true
                    show(ImageBitmap(1, 1), LENGTH, LENGTH)
                } else {
                    show(ImageBitmap(1, 1), Duration.ZERO, LENGTH)
                    awaitCancellation()
                }
            },
        )
    }

    private fun ComposeUiTest.open(items: List<SeriesItem>, page: Int = 0, decoder: ClipDecoder = clip) {
        mainClock.autoAdvance = false
        setContent {
            val series = remember(items) { TileSeries(items, emptySet()) {} }
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(FilmDecoder(decoder)), LocalDarkColorScheme provides Scheme) {
                MaterialTheme { WithFullScreen(on = true) { HostedViewer(series, page, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
        settle(CARD_RESIZE_MS.milliseconds * 4)
        settle(2.seconds)
    }

    private fun ComposeUiTest.settle(by: Duration) {
        mainClock.advanceTimeBy(by.inWholeMilliseconds)
        waitForIdle()
    }

    private class FilmDecoder(clip: ClipDecoder) :
        ClipDecoder by clip,
        ClipStripDecoder {
        override val stripDecodesOn = EmptyCoroutineContext

        override fun openStrip(file: String) = object : ClipStripReader {
            override val length = LENGTH

            override fun frameAt(at: Duration, cell: IntSize) = solid(FrameColors[(at / LENGTH * FrameColors.size).toInt()])

            override fun close() = Unit
        }
    }

    private companion object {
        const val EDGE_SAMPLES = 72
        const val EDGE_REACH = 0.9f
        const val FILL_SAMPLE = 0.36f
        const val TEXT_REACH = 10
        const val SAME_INK = 0.8f
        const val GLYPH_FRAMES = 30
        const val PREVIEW_PITCH = 44f
        const val OVER_THE_PLAYHEAD = 15.5f
        const val PLAYHEAD_SIDE = 24f
        const val COOKIE_SIDE = 46
        const val COOKIE_REACH_OVER = 6
        const val LOOKED_OVER = 120
        const val SAME_COLOR = 0.05f
        const val SWIPE_FRAMES = 12
        const val SETTLE_FRAMES = 60
        const val PIXELS = 3f
        const val FILM_EDGE = 24f
        val Primary = Color(0xFF00FFAA)
        val Scheme = darkColorScheme(primary = Primary, onPrimary = Color.Black)
        val LENGTH = 10.seconds
        val FrameColors = listOf(Color.Red, Color.Green, Color.Blue, Color.Yellow, Color.Cyan)

        fun solid(color: Color) = ImageBitmap(8, 8).apply { Canvas(this).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color }) }
    }
}
