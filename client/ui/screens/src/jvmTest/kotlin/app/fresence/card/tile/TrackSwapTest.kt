package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.Background
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import fresence.content.v1.Widget
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val SpinLimit = 1.seconds
private const val PAUSE_FRAMES = 70
private const val SWAP_FRAMES = 70
private const val LEAVE_FRAMES = 150
private const val DECK_INK = 0.0005f
private const val STRIP_ROWS = 8
private const val TITLE_INK = 0.01f
private const val FRAME_MS = 16L
private const val MID_SLIDE_FRAMES = 20
private const val MAX_FRAME_STEP_DP = 24f
private const val SEEK_FRAMES = 70
private const val SEEK_LANDED_FRAME = 26
private const val SEEK_LEFT_SHARE = 0.05f
private const val BAR_MOVED_INK = 0.001f
private const val PROBE_HEIGHT = 0.42f
private const val CENTRE_SLACK_PX = 2f
private const val SURFACE_RED = 0.341f
private const val SURFACE_GREEN = 0.041f
private const val SURFACE_BLUE = 0.101f
private const val SURFACE_TOLERANCE = 0.03f
private const val COVER_PX = 64
private const val COVER_RED = 0xFFE53935.toInt()
private const val COVER_BLUE = 0xFF1E88E5.toInt()
private const val COVER_GREEN = 0xFF43A047.toInt()
private const val COVER_CHANGED = 0.2f
private const val COVER_EDGE = 0.12f
private const val SLID = 0.5f
private const val IN_PLACE = 0.1f
private const val BACKDROP_INK = 0.05f
private const val FIRST_INK = 0.004f
private const val SMOOTH_STEP = 0.25f
private const val TOGETHER_FRAMES = 2
private const val MID_LEAVE_FRAME = 62
private const val MID_FADE_FRAME = 13
private const val BACKDROP_X = 0.97f
private const val SHARE_SLACK = 0.02f
private val HALF_FADED = 0.2f..0.8f

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class TrackSwapTest {
    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val player = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 4, rows = 1))

    private fun views(title: String) =
        listOf(player).views(elements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = title, artist = "Artist")) })

    @Test
    fun aNewTrackFadesTheOldTitleOutBeforeTheNewOneInsteadOfCuttingInOneFrame() = runComposeUiTest {
        val shown = mutableStateOf(views("First song"))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = views("Second song")
        mainClock.advanceTimeBy(FRAME_MS * 3)
        onNodeWithText("First song").assertExists()
        onNodeWithText("Second song").assertDoesNotExist()
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Second song").assertExists()
        waitForIdle()
        onNodeWithText("First song").assertDoesNotExist()
    }

    private fun stopped(title: String) = listOf(player).views(
        elements {
            media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, recent = listOf(RecentTrack(title = title, artist = "Artist", ended_at = now.toWire()))))
        },
    )

    @Test
    fun stoppingThePlayerKeepsTheTitleAndCrossfadesOnlyTheArtistLine() = runComposeUiTest {
        val shown = mutableStateOf(views("First song"))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = stopped("First song")
        mainClock.advanceTimeBy(100)
        onAllNodesWithText("First song").assertCountEquals(1)
        onAllNodesWithText("Artist").assertCountEquals(1)
        mainClock.autoAdvance = true
        waitForIdle()
        onAllNodesWithText("First song").assertCountEquals(1)
        onAllNodesWithText("Artist").assertCountEquals(0)
    }

    private fun vinyl(place: Place, title: String, playing: Boolean = true) = listOf(tile(WidgetKind.MEDIA, place, form = Form.FORM_VINYL)).views(
        elements {
            media(
                Media(
                    kind = MediaKind.MEDIA_KIND_MUSIC,
                    playing = playing,
                    title = title,
                    artist = "Artist",
                    length = 200.seconds.toWire(),
                    position = 20.seconds.toWire(),
                    position_at = now.toWire(),
                ),
            )
        },
    )

    private fun ComposeUiTest.slot(id: String) = onNode(SemanticsMatcher.expectValue(TileSlot, id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun pausingAVinylRecordLeavesTheArmAndTitlesInPlace() = runComposeUiTest {
        val square = Place(col = 0, row = 0, cols = 2, rows = 2)
        val shown = mutableStateOf(vinyl(square, "First song"))
        setContent {
            TileTime(now) {
                CompositionLocalProvider(LocalAnimationLimit provides SpinLimit) {
                    MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val untilTheRecordStands = SpinLimit + (2 * Motion.DiscCoastMs).milliseconds
        mainClock.advanceTimeBy(untilTheRecordStands.inWholeMilliseconds)
        val disc = slot("disc")
        val trace = traceFrames(PAUSE_FRAMES, pixels = true) { if (it == 0) shown.value = vinyl(square, "First song", playing = false) }
        onAllNodesWithText("First song").assertCountEquals(1)
        val change = trace.inkOf(disc).max()
        assertTrue(change < DECK_INK, "a pause changes the deck by $change")
    }

    @Test
    fun aSquareVinylRecordIsLargerThanItsTileAndCutByTheBottomEdge() = runComposeUiTest {
        val square = Place(col = 0, row = 0, cols = 2, rows = 2)
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(vinyl(square, "First song"), GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val disc = onNode(SemanticsMatcher.expectValue(TileSlot, "disc"), useUnmergedTree = true).fetchSemanticsNode()
        val shown = disc.boundsInRoot
        assertTrue(disc.size.width > shown.width, "the record is ${disc.size.width} px wide, its visible part ${shown.width} px")
        assertTrue(disc.positionInRoot.y + disc.size.height > shown.bottom, "the record ends inside the tile")
    }

    @Test
    fun aStripVinylRecordIsCutByTheRightEdgeBesideItsTitle() = runComposeUiTest {
        val strip = Place(col = 0, row = 0, cols = 2, rows = 1)
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(vinyl(strip, "First song"), GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val disc = onNode(SemanticsMatcher.expectValue(TileSlot, "disc"), useUnmergedTree = true).fetchSemanticsNode()
        val shown = disc.boundsInRoot
        val title = onNodeWithText("First song").fetchSemanticsNode().boundsInRoot
        assertTrue(disc.size.height > shown.height, "the record is ${disc.size.height} px tall, its visible part ${shown.height} px")
        assertTrue(disc.positionInRoot.x + disc.size.width > shown.right, "the record ends inside the tile")
        assertTrue(title.right <= shown.left, "the title ends at ${title.right}, over the record from ${shown.left}")
    }

    @Test
    fun aOneLineTitleInAThreeWideVinylTileDoesNotSitAboveTheCentre() = runComposeUiTest {
        val row = Place(col = 0, row = 0, cols = 3, rows = 1)
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(vinyl(row, "First song"), GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val disc = slot("disc")
        val title = onNodeWithText("First song", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val artist = onNodeWithText("Artist", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val text = (title.top + artist.bottom) / 2
        assertTrue(abs(text - disc.center.y) <= CENTRE_SLACK_PX, "the titles are centred at $text, the tile at ${disc.center.y}")
    }

    @Test
    fun aSingleCellVinylTileDrawsNoArmBesideTheRecord() = runComposeUiTest {
        val glyph = Place(col = 0, row = 0, cols = 1, rows = 1)
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(vinyl(glyph, "First song"), GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val tile = onNode(SemanticsMatcher.expectValue(TileSlot, "disc"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val shot = onRoot().captureToImage().toPixelMap()
        val bare = shot[(tile.left + tile.width * 0.98f).toInt(), (tile.top + tile.height * 0.5f).toInt()]
        val strip = listOf(0.96f, 0.97f, 0.98f).flatMap { x ->
            (0..STRIP_ROWS).map { shot[(tile.left + tile.width * x).toInt(), (tile.top + tile.height * (0.2f + it * 0.15f / STRIP_ROWS)).toInt()] }
        }
        assertTrue(strip.all { it == bare }, "something is drawn right of the record in a 1x1 vinyl tile: ${strip.filter { it != bare }}")
    }

    @Test
    fun aSingleCellVinylRecordKeepsItsPlaceWhenAnotherTrackStarts() = runComposeUiTest {
        val glyph = Place(col = 0, row = 0, cols = 1, rows = 1)
        val shown = mutableStateOf(vinyl(glyph, "First song"))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val before = onNode(SemanticsMatcher.expectValue(TileSlot, "disc"), useUnmergedTree = true).fetchSemanticsNode().positionInRoot
        shown.value = vinyl(glyph, "Second song")
        mainClock.advanceTimeBy(SWAP_FRAMES * FRAME_MS)
        waitForIdle()
        val after = onNode(SemanticsMatcher.expectValue(TileSlot, "disc"), useUnmergedTree = true).fetchSemanticsNode().positionInRoot
        assertEquals(before, after, "the record moved when another track started")
    }

    @Test
    fun playingAgainKeepsTheTitleAndFadesOnlyTheArtistLine() = runComposeUiTest {
        val shown = mutableStateOf(stopped("First song"))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        onAllNodesWithText("Artist").assertCountEquals(0)
        val title = slot("title")
        val trace = traceFrames(SWAP_FRAMES, pixels = true) { if (it == 0) shown.value = views("First song") }
        val change = trace.inkOf(title).max()
        assertTrue(change < TITLE_INK, "playing again changes the title by $change")
        onAllNodesWithText("First song").assertCountEquals(1)
        onAllNodesWithText("Artist").assertCountEquals(1)
    }

    private fun paused(at: Int) = listOf(player).views(
        elements {
            media(
                Media(
                    kind = MediaKind.MEDIA_KIND_MUSIC,
                    playing = false,
                    title = "First song",
                    artist = "Artist",
                    length = 200.seconds.toWire(),
                    position = at.seconds.toWire(),
                    position_at = now.toWire(),
                ),
            )
        },
    )

    @Test
    fun aSeekLandsTheBarInAShortMoveInsteadOfCreepingForAlmostASecond() = runComposeUiTest {
        val shown = mutableStateOf(paused(60))
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        val bar = slot("progress")
        val trace = traceFrames(SEEK_FRAMES, pixels = true) { if (it == 0) shown.value = paused(100) }
        val moved = trace.inkOf(bar).last()
        val left = trace.inkOf(bar, SEEK_LANDED_FRAME..trace.images.lastIndex).last()
        assertTrue(moved > BAR_MOVED_INK, "the seek did not move the bar: $moved")
        assertTrue(left < moved * SEEK_LEFT_SHARE, "${SEEK_LANDED_FRAME * FRAME_MS} ms after the seek the bar still had $left of $moved to go")
    }

    private fun solidCover(name: String, color: Int): String {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
        val file = File(File(root, "unsynced/track-swap-test").apply { mkdirs() }, "$name.png")
        Surface.makeRasterN32Premul(COVER_PX, COVER_PX).use { surface ->
            surface.canvas.clear(color)
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        return file.path
    }

    private val red get() = solidCover("red", COVER_RED)
    private val blue get() = solidCover("blue", COVER_BLUE)
    private val green get() = solidCover("green", COVER_GREEN)

    private val backed = player.copy(background = Background(element = ElementRef(element = MEDIA_ELEMENT)))

    private fun covered(title: String, art: String, tile: Widget = backed, artist: String = "Artist", seconds: Int? = null) = listOf(tile).views(
        elements {
            media(
                Media(kind = MediaKind.MEDIA_KIND_MUSIC, title = title, artist = artist, art_url = art, length = seconds?.seconds?.toWire()),
            )
        },
    )

    private fun onRecord(title: String, art: String, cols: Int, rows: Int) =
        covered(title, art, tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = cols, rows = rows), form = Form.FORM_VINYL))

    private fun swapCovers(vararg shows: Pair<Int, List<WidgetView>>, frames: Int = SWAP_FRAMES, check: ComposeUiTest.(FrameTrace) -> Unit) = runComposeUiTest {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
        try {
            val shown = mutableStateOf(shows.first().second)
            setContent {
                TileTime(now) {
                    CompositionLocalProvider(LocalTileMotion provides true) {
                        MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                    }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            check(
                traceFrames(frames, pixels = true) { frame ->
                    shows.drop(1).firstOrNull { it.first == frame }?.let { shown.value = it.second }
                },
            )
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun Color.distance(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue)

    private fun FrameTrace.changeAt(x: Int, y: Int): List<Float> {
        val from = images.first()[x, y]
        val whole = from.distance(images.last()[x, y])
        assertTrue(whole > COVER_CHANGED, "the cover never changed at $x, $y")
        return images.map { it[x, y].distance(from) / whole }
    }

    private fun FrameTrace.slideOf(art: Rect): Float {
        val y = art.center.y.toInt()
        val left = changeAt((art.left + art.width * COVER_EDGE).toInt(), y)
        val right = changeAt((art.right - art.width * COVER_EDGE).toInt(), y)
        return left.zip(right) { l, r -> abs(l - r) }.max()
    }

    private fun FrameTrace.edge() = Rect(size.first * 0.9f, 0f, size.first.toFloat(), size.second.toFloat())

    private fun FrameTrace.firstChange(region: Rect) = inkOf(region).indexOfFirst { it > FIRST_INK }

    @Test
    fun aTrackChangingMidSlideContinuesFromWhatIsDrawnInsteadOfJumpingToTheEdge() = swapCovers(
        0 to covered("First song", red),
        0 to covered("Second song", blue),
        MID_SLIDE_FRAMES to covered("Third song", green),
    ) { trace ->
        val art = slot("art")
        val y = art.center.y.toInt()
        val start = trace.images.first()[art.center.x.toInt(), y]
        val seams = trace.images.map { image -> (art.left.toInt() + 2 until art.right.toInt() - 2).count { image[it, y].distance(start) < COVER_CHANGED } }
        val step = seams.zipWithNext { a, b -> abs(a - b) }.max() / density.density
        assertTrue(seams[MID_SLIDE_FRAMES] in 1 until seams.first(), "the change did not come mid-slide: $seams")
        assertTrue(step < MAX_FRAME_STEP_DP, "the first cover jumped $step dp in one frame: $seams")
    }

    @Test
    fun anotherSongSlidesItsCoverIn() = swapCovers(0 to covered("Song", red), 0 to covered("Other song", blue)) { trace ->
        assertTrue(trace.slideOf(slot("art")) > SLID, "the cover of another song did not slide")
    }

    @Test
    fun aSongWhoseCoverComesFromAnotherAddressCrossfadesInPlaceInsteadOfSlidingItInAgain() =
        swapCovers(0 to covered("Song", red), 0 to covered("Song", blue)) { trace ->
            val slide = trace.slideOf(slot("art"))
            assertTrue(slide < IN_PLACE, "the cover of the same song slid, its sides are $slide apart")
            trace.assertNoPop("cover", slot("art"))
        }

    @Test
    fun aCoverThatComesLateCrossfadesInPlaceInsteadOfSlidingIn() = swapCovers(0 to covered("Song", ""), 0 to covered("Song", red)) { trace ->
        val slide = trace.slideOf(slot("art"))
        assertTrue(slide < IN_PLACE, "the late cover slid, its sides are $slide apart")
        trace.assertNoPop("cover", slot("art"))
    }

    @Test
    fun aSongThatLosesItsCoverKeepsTheKnownOneAndTheBackdrop() = swapCovers(0 to covered("Song", red), 0 to covered("Song", "")) { trace ->
        val change = trace.inkOf(Rect(0f, 0f, trace.size.first.toFloat(), trace.size.second.toFloat())).max()
        assertTrue(change < FIRST_INK, "a lost cover changed the tile by $change")
    }

    @Test
    fun aRecordWhoseSongLosesItsCoverKeepsTheLabelAndTheArmDown() = swapCovers(
        0 to onRecord("Song", red, 4, 1),
        0 to onRecord("Song", "", 4, 1),
    ) { trace ->
        val change = trace.inkOf(slot("disc")).max()
        assertTrue(change < DECK_INK, "a lost cover changed the deck by $change")
    }

    @Test
    fun aRecordWhoseSongGetsAnotherCoverCrossfadesTheLabelWithoutATurn() =
        swapCovers(0 to onRecord("Song", red, 2, 2), 0 to onRecord("Song", blue, 2, 2)) { trace ->
            assertTrue(trace.inkOf(slot("disc")).last() > FIRST_INK, "the label kept the old cover")
            trace.assertNoPop("label", slot("disc"))
            val title = trace.inkOf(slot("title")).max()
            assertTrue(title < DECK_INK, "the title of the same song faded by $title")
        }

    @Test
    fun theBackdropOfANewSongDoesNotRunAheadOfItsCover() = swapCovers(0 to covered("Song", red), 0 to covered("Other song", blue)) { trace ->
        val backdrop = trace.firstChange(trace.edge())
        val cover = trace.firstChange(slot("art"))
        assertTrue(cover > 0 && backdrop > 0, "the song did not change: cover $cover, backdrop $backdrop")
        assertTrue(abs(backdrop - cover) <= TOGETHER_FRAMES, "the backdrop changed at frame $backdrop, the cover at $cover")
    }

    @Test
    fun aBackdropWhoseCoverIsGoneFadesOutInsteadOfVanishingInOneFrame() = swapCovers(
        0 to covered("Song", red),
        0 to covered("Other song", ""),
        frames = LEAVE_FRAMES,
    ) { trace ->
        assertTrue(trace.inkOf(trace.edge()).max() > BACKDROP_INK, "the backdrop never changed")
        trace.assertNoPop("backdrop", trace.edge())
    }

    @Test
    fun aBackdropFadesOutWhenTheNextCoverFailsToLoad() = swapCovers(
        0 to covered("Song", red),
        0 to covered("Other song", "/nowhere/cover.png"),
        frames = LEAVE_FRAMES,
    ) { trace ->
        assertTrue(trace.inkOf(trace.edge()).max() > BACKDROP_INK, "the backdrop never changed")
        trace.assertNoPop("backdrop", trace.edge())
    }

    @Test
    fun aBackdropThatComesBackWhileItLeavesReturnsWithoutAPop() = swapCovers(
        0 to covered("Song", red),
        0 to covered("Other song", ""),
        MID_LEAVE_FRAME to covered("Song", red),
        frames = LEAVE_FRAMES,
    ) { trace ->
        val ink = trace.inkOf(trace.edge())
        assertTrue(ink.max() > FIRST_INK, "the backdrop never started to leave")
        assertTrue(ink.last() < FIRST_INK, "the backdrop did not come back: ${ink.last()}")
        assertTrue(ink.zipWithNext { a, b -> abs(a - b) }.max() < SMOOTH_STEP, "the backdrop popped: $ink")
    }

    private fun FrameTrace.assertCoverGone() {
        val art = Color(COVER_RED)
        val x = (size.first * BACKDROP_X).toInt()
        val y = size.second / 2
        val change = images.last()[x, y].distance(images.first()[x, y])
        assertTrue(change > COVER_CHANGED, "the backdrop still shows the first song")
        val left = (0 until size.first).count { images.last()[it, y].distance(art) < COVER_CHANGED }
        assertEquals(0, left, "$left px of the row still show the first song's cover")
    }

    @Test
    fun anotherArtistsSongOfTheSameTitleWithoutACoverDoesNotShowTheFirstOnes() = swapCovers(
        0 to covered("Intro", red),
        0 to covered("Intro", "", artist = "Somebody else"),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertCoverGone() }

    @Test
    fun aCoverKeptWhileTheArtistIsMissingIsNotPassedOnToAnotherArtist() = swapCovers(
        0 to covered("Intro", red),
        0 to covered("Intro", "", artist = ""),
        MID_SLIDE_FRAMES to covered("Intro", "", artist = "Somebody else"),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertCoverGone() }

    @Test
    fun aCoverWhoseSongLostItsArtistIsNotPassedOnToAnotherArtist() = swapCovers(
        0 to covered("Intro", red),
        0 to covered("Intro", red, artist = ""),
        MID_SLIDE_FRAMES to covered("Intro", "", artist = "Somebody else"),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertCoverGone() }

    @Test
    fun aSongOfTheSameTitleAndAnotherLengthDoesNotShowTheFirstOnesCover() = swapCovers(
        0 to covered("Intro", red, seconds = 90),
        0 to covered("Intro", "", seconds = 200),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertCoverGone() }

    @Test
    fun aSongThatLosesItsCoverAndItsGuestArtistKeepsTheCover() = swapCovers(
        0 to covered("Song", red, artist = "Artist feat. Guest", seconds = 200),
        0 to covered("Song", "", artist = "artist", seconds = 201),
    ) { trace ->
        val change = trace.inkOf(slot("art")).max()
        assertTrue(change < FIRST_INK, "the cover of the same song changed by $change")
    }

    @Test
    fun aSongThatStopsWithoutItsCoverKeepsTheKnownOne() = swapCovers(
        0 to covered("Song", red),
        0 to listOf(backed).views(
            elements {
                val ended = RecentTrack(title = "Song", artist = "Artist", ended_at = now.toWire())
                media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, recent = listOf(ended)))
            },
        ),
    ) { trace ->
        val at = slot("art").center
        val change = trace.images.maxOf { it[at.x.toInt(), at.y.toInt()].distance(trace.images.first()[at.x.toInt(), at.y.toInt()]) }
        assertTrue(change < FIRST_INK, "the cover of the stopped song changed by $change")
    }

    private val pureRed get() = solidCover("pure-red", 0xFFFF0000.toInt())
    private val pureBlue get() = solidCover("pure-blue", 0xFF0000FF.toInt())
    private val pureGreen get() = solidCover("pure-green", 0xFF00FF00.toInt())

    private fun FrameTrace.assertFirstBackdropNeverRises(leavesToPlate: Boolean) {
        val shots = images.map { it[(size.first * BACKDROP_X).toInt(), size.second / 2] }
        val plate = shots.last()
        val full = shots.first().red
        val bare = shots.map { if (leavesToPlate) it.green / plate.green else 0f }
        val first = shots.zip(bare) { shot, share -> (shot.red - share * plate.red) / full }
        val second = shots.zip(bare) { shot, share -> (shot.blue - share * plate.blue) / full }
        assertTrue(second[MID_FADE_FRAME] in HALF_FADED, "the second backdrop was not half faded: $second")
        assertTrue(first.last() < SHARE_SLACK && second.last() < SHARE_SLACK, "a backdrop stayed: $first, $second")
        val rise = first.zipWithNext { a, b -> b - a }.max()
        assertTrue(rise < SHARE_SLACK, "the first backdrop came back by $rise: $first")
        val drop = maxOf(first.zipWithNext { a, b -> a - b }.max(), second.zipWithNext { a, b -> a - b }.max())
        assertTrue(drop < SMOOTH_STEP, "a visible backdrop lost $drop in one frame: $first, $second")
    }

    private val note = tile(WidgetKind.MEASURE, Place(col = 0, row = 0, cols = 4, rows = 1), source = "now").copy(background = backed.background)

    private fun noteOver(art: String, title: String = "Song") = listOf(note).views(
        elements {
            text("now", "Hi")
            media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, title = title, art_url = art))
        },
    )

    @Test
    fun aBackdropReplacedWhileItFadesInDoesNotBringTheFirstOneBack() = swapCovers(
        0 to noteOver(pureRed),
        0 to noteOver(pureBlue),
        MID_FADE_FRAME to noteOver(pureGreen),
    ) { trace -> trace.assertFirstBackdropNeverRises(leavesToPlate = false) }

    @Test
    fun aBackdropThatGoesAwayWhileItFadesInDoesNotBringTheFirstOneBack() = swapCovers(
        0 to noteOver(pureRed),
        0 to noteOver(pureBlue),
        MID_FADE_FRAME to listOf(note).views(elements { text("now", "Hi") }),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertFirstBackdropNeverRises(leavesToPlate = true) }

    @Test
    fun aBackdropWhoseNextCoverFailsWhileItFadesInDoesNotBringTheFirstOneBack() = swapCovers(
        0 to noteOver(pureRed),
        0 to noteOver(pureBlue),
        MID_FADE_FRAME to noteOver("/nowhere/cover.png", title = "Other song"),
        frames = LEAVE_FRAMES,
    ) { trace -> trace.assertFirstBackdropNeverRises(leavesToPlate = true) }

    @Test
    fun aBackdropThatComesBackUnderTheNextOneFadesTheNextOneOutInsteadOfCuttingIt() = swapCovers(
        0 to noteOver(pureRed),
        0 to noteOver(pureBlue),
        MID_FADE_FRAME to noteOver(pureRed),
    ) { trace ->
        val shots = trace.images.map { it[(trace.size.first * BACKDROP_X).toInt(), trace.size.second / 2] }
        val second = shots.map { it.blue / shots.first().red }
        assertTrue(second[MID_FADE_FRAME] in HALF_FADED, "the second backdrop was not half faded: $second")
        assertTrue(second.last() < SHARE_SLACK, "the second backdrop stayed: $second")
        assertTrue(second.zipWithNext { a, b -> a - b }.max() < SMOOTH_STEP, "the second backdrop was cut: $second")
    }

    @Test
    fun aVideoWithoutAThumbnailShowsItsTitleOnThePlatformSurfaceWithNoPlayButton() = runComposeUiTest {
        val poster = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 4, rows = 2))
        val shown = listOf(poster).views(
            elements { media(Media(kind = MediaKind.MEDIA_KIND_VIDEO, playing = true, title = "A talk", artist = "A channel", player = "youtube")) },
        )
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        onNodeWithText("A talk").assertExists()
        val frame = slot("frame")
        val shot = onRoot().captureToImage().toPixelMap()
        val probe = shot[frame.center.x.toInt(), (frame.top + frame.height * PROBE_HEIGHT).toInt()]
        val expected = listOf(SURFACE_RED, SURFACE_GREEN, SURFACE_BLUE)
        val actual = listOf(probe.red, probe.green, probe.blue)
        assertTrue(
            expected.zip(actual).all { (e, a) ->
                abs(e - a) < SURFACE_TOLERANCE
            },
            "the middle of the frame is $actual, not the platform surface $expected",
        )
    }

    @Test
    fun aPosterTileKeepsItsTitlesAtTheBottomOfTheArt() = runComposeUiTest {
        val poster = tile(WidgetKind.MEDIA, Place(col = 0, row = 0, cols = 2, rows = 2))
        val shown = listOf(poster).views(elements { media(Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "First song", artist = "Artist")) })
        setContent {
            TileTime(now) {
                MaterialTheme { CardGrid(shown, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        val art = slot("art")
        val title = onNodeWithText("First song").fetchSemanticsNode().boundsInRoot
        assertTrue(title.top > art.center.y, "the title sits at ${title.top} in art ${art.top}-${art.bottom}, not in the lower half of the poster")
    }
}
