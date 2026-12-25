package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import app.fresence.card.motion.LocalTileMotion
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PAUSE_FRAMES = 70
private const val SWAP_FRAMES = 70
private const val DECK_INK = 0.0005f
private const val STRIP_ROWS = 8
private const val TITLE_INK = 0.01f
private const val FRAME_MS = 16L
private const val MID_SLIDE_FRAMES = 12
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

@OptIn(ExperimentalTestApi::class)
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
                MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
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

    private fun ComposeUiTest.covers(): Map<String, Float> = onAllNodes(
        SemanticsMatcher("cover tag") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("slot_cover:") == true },
        useUnmergedTree = true,
    ).fetchSemanticsNodes(atLeastOneRootRequired = false).associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot.left / density.density }

    @Test
    fun aTrackChangingMidSlideContinuesFromWhatIsDrawnInsteadOfJumpingToTheEdge() = runComposeUiTest {
        val shown = mutableStateOf(views("First song"))
        setContent {
            TileTime(now) {
                CompositionLocalProvider(LocalTileMotion provides true) {
                    MaterialTheme { CardGrid(shown.value, GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = views("Second song")
        repeat(MID_SLIDE_FRAMES) { mainClock.advanceTimeBy(FRAME_MS) }
        val before = covers()
        shown.value = views("Third song")
        mainClock.advanceTimeBy(FRAME_MS)
        val after = covers()
        val jumps = before.mapNotNull { (tag, x) -> after[tag]?.let { tag to abs(it - x) } }.filter { it.second > MAX_FRAME_STEP_DP }
        assertTrue(jumps.isEmpty(), "covers jumped in one frame mid-slide: $jumps, before $before, after $after")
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
