package app.fresence.card.tile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.toRect
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.HostedViewer
import app.fresence.media.FakeClipEngine
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.ColorMatch
import app.fresence.uikit.boundsOf
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import fresence.content.v1.Widget
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class MediaObjectContractTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private lateinit var engine: FakeClipEngine

    @Test
    fun aPausedClipClosedIntoItsTileShowsTheViewersFrameInsteadOfAnEarlierOne() = runPhoneUiTest {
        show(FakeClipEngine(length = 20.seconds), listOf(reel("a", 1, start)))
        val tile = tileBounds()
        openTile()
        play(2.seconds)
        press(Key.Spacebar)
        press(Key.DirectionRight)
        val left = assertNotNull(engine.position(A), "the viewer shows no frame")
        val underTheWholeFlight = clipPicture().intersect(tile).center
        onNodeWithContentDescription(CLOSE).performClick()
        val shown = List(LANDED_FRAMES) {
            play(FRAME)
            engine.positionIn(pixel(underTheWholeFlight))
        }
        assertTrue(shown.all { it != null && it >= left - SLACK }, "the tile shows ${shown.distinct()} after the viewer left it on $left")
        val landed = shown.first()!!
        assertTrue(abs((landed - left).inWholeMilliseconds) <= SLACK.inWholeMilliseconds, "the tile lands on $landed, the viewer left it on $left")
    }

    @Test
    fun aPlayingClipPagedAwayAndBackGoesOnFromWhereItPlayedToInsteadOfItsSeekOrItsStart() = runPhoneUiTest {
        show(FakeClipEngine(length = 20.seconds), listOf(reel("a", 2, start), reel("b", 1, start)))
        openTile()
        playToEightSecondsAfterASeek()
        val left = assertNotNull(engine.position(A), "no frame of $A: starts ${engine.starts}, running ${engine.running(A)}")
        press(Key.PageDown)
        press(Key.PageUp)
        val back = engine.starts.last { it.file == A }
        val from = back.from ?: Duration.ZERO
        assertTrue(abs((from - left).inWholeMilliseconds) <= SLACK.inWholeMilliseconds, "the clip left on $left started again from $from")
    }

    @Test
    fun aPlayingClipPagedBackToShowsTheFrameItWasLeftOnInsteadOfAnEarlierOne() = runPhoneUiTest {
        show(FakeClipEngine(length = 20.seconds), listOf(reel("a", 2, start), reel("b", 1, start)))
        openTile()
        playToEightSecondsAfterASeek()
        val left = assertNotNull(engine.position(A), "no frame of $A: starts ${engine.starts}, running ${engine.running(A)}")
        press(Key.PageDown)
        stage().performKeyInput { pressKey(Key.PageUp) }
        val centre = Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)
        val earlier = (0 until LANDED_FRAMES).mapNotNull { frame ->
            play(FRAME)
            val shown = pixel(centre)
            val at = engine.positionIn(shown)
            if (engine.shows(A, shown) && at != null && at < left - SLACK) "$at on frame $frame" else null
        }
        assertEquals(emptyList(), earlier, "the clip left on $left came back showing earlier frames")
    }

    @Test
    fun aClipShownInTwoTilesAndOpenedFromOneRunsOnePlayerThatSoundsOnlyInTheViewer() = runPhoneUiTest {
        show(FakeClipEngine(), listOf(reel("a", 1, start)), tiles = TwoTiles)
        play(1.seconds)
        assertEquals(1, engine.running(A), "the two tiles run their own players")
        openTile()
        play(1.seconds)
        assertEquals(1, engine.running(A), "the viewer runs a player of its own beside the tiles' one")
        assertEquals(1f, engine.volume(A), "the opened clip is not heard")
    }

    @Test
    fun aNeighbourClipPlayingInItsTileStartsFromWhereTheTileIsInsteadOfItsStart() = runPhoneUiTest {
        engine = FakeClipEngine(length = 20.seconds)
        val items = listOf(reel("a", 2, start), reel("b", 1, start))
        val state = elements { clip((items[1] as SeriesItem.Reel).clip) }
        val cards = CardAmbient(engine)
        val open = mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        CardGrid(OneTile.views(state), GridKind.DETAIL, null, B)
                        if (open.value) HostedViewer(TileSeries(items, emptySet()), 0, Rect(BesideTheGlyph, 8f), {}, {})
                    }
                }
            }
        }
        play(4.seconds)
        val tileAt = assertNotNull(engine.position(B), "the tile of $B plays no frame")
        open.value = true
        play(CARD_RESIZE_MS.milliseconds * 4)
        press(Key.PageDown)
        play(1.seconds)
        val opened = engine.starts.last { it.file == B && it.sound }
        val from = opened.from ?: Duration.ZERO
        assertTrue(from >= tileAt - SLACK, "the neighbour started from $from while its tile played at $tileAt")
        assertEquals(1, engine.running(B), "the tile of $B plays beside the opened neighbour")
    }

    @Test
    fun aClipWhoseFirstFrameIsLateKeepsItsPictureInTheViewerInsteadOfABlankFrame() = runPhoneUiTest {
        show(FakeClipEngine(firstFrameAfter = 1.5.seconds), listOf(reel("a", 1, start)))
        openTile()
        val centre = Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)
        val blank = (0 until LATE_FRAMES).filter {
            play(FRAME)
            !engine.shows(A, pixel(centre))
        }
        assertEquals(emptyList(), blank, "the viewer showed no picture of the clip on these frames")
    }

    @Test
    fun aClipOpenedWithoutATileWhoseFirstFrameIsLateKeepsItsPictureInsteadOfABlankFrame() = runPhoneUiTest {
        engine = FakeClipEngine(firstFrameAfter = 1.5.seconds)
        val cards = CardAmbient(engine)
        val centre = Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        HostedViewer(TileSeries(listOf(reel("a", 1, start)), emptySet()), 0, Rect(centre, 8f), {}, {})
                    }
                }
            }
        }
        play(CARD_RESIZE_MS.milliseconds * 4)
        val blank = (0 until LATE_FRAMES).filter {
            play(FRAME)
            !engine.shows(A, pixel(centre))
        }
        assertEquals(emptyList(), blank, "the viewer showed no picture of the clip on these frames")
    }

    @Test
    fun aClipWhoseLoopRestartsLateKeepsItsPictureInTheTileInsteadOfABlankFrame() = runPhoneUiTest {
        show(FakeClipEngine(firstFrameAfter = 1.5.seconds), listOf(reel("a", 1, start)))
        val tile = tileCentre()
        openTile()
        play(2.seconds)
        onNodeWithContentDescription(CLOSE).performClick()
        play(CARD_RESIZE_MS.milliseconds * 4)
        val blank = (0 until LATE_FRAMES).filter {
            play(FRAME)
            !engine.shows(A, pixel(tile))
        }
        assertEquals(emptyList(), blank, "the tile showed no picture of the clip on these frames")
    }

    @Test
    fun aRotatedPhoneKeepsAnOpenClipOnItsPositionAndFrame() = runPhoneUiTest {
        val rotation = mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
        show(FakeClipEngine(length = 20.seconds), listOf(reel("a", 1, start)), rotation = rotation)
        openTile()
        play(2.seconds)
        press(Key.Spacebar)
        press(Key.DirectionRight)
        val left = assertNotNull(engine.position(A), "no frame of $A: starts ${engine.starts}, running ${engine.running(A)}")
        val saved = checkNotNull(rotation.value).performSave()
        rotation.value = null
        play(FRAME)
        rotation.value = SaveableStateRegistry(saved) { true }
        play(1.seconds)
        onNodeWithContentDescription(CLOSE).assertExists()
        val now = assertNotNull(engine.position(A), "the rotated viewer shows no frame")
        assertTrue(abs((now - left).inWholeMilliseconds) <= SLACK.inWholeMilliseconds, "the clip left on $left shows $now after the rotation")
        val shown = engine.positionIn(pixel(BesideTheGlyph))
        assertTrue(shown != null && abs((shown - left).inWholeMilliseconds) <= SLACK.inWholeMilliseconds, "the rotated viewer draws $shown, left on $left")
    }

    @Test
    fun anEndedClipReopenedFromItsTileShowsTheReplayGlyphOnItsLastFrame() = runPhoneUiTest {
        show(FakeClipEngine(length = 2.seconds), listOf(reel("a", 1, start)))
        openTile()
        play(3.seconds)
        onNodeWithContentDescription(CLOSE).performClick()
        play(2.seconds)
        val starts = engine.starts.count { it.sound }
        openTile()
        play(1.seconds)
        assertTrue(glyphShown(), "the reopened ended clip shows no replay glyph")
        assertEquals(starts, engine.starts.count { it.sound }, "the reopened ended clip played again by itself")
        val shown = engine.positionIn(pixel(BesideTheGlyph))
        assertTrue(shown != null && shown >= engine.length - SLACK, "the reopened ended clip shows $shown, not its last frame")
        press(Key.Spacebar)
        val replay = engine.starts.last { it.sound }
        assertTrue((replay.from ?: Duration.ZERO) < SLACK, "the replay started from ${replay.from}")
    }

    @Test
    fun anEndedClipReopenedWithoutATileShowsTheReplayGlyphOnItsLastFrameInsteadOfABlur() = runPhoneUiTest {
        engine = FakeClipEngine(length = 2.seconds)
        val cards = CardAmbient(engine)
        val series = TileSeries(listOf(reel("a", 1, start)), emptySet())
        val open = mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(on = true) {
                        if (open.value) HostedViewer(series, 0, Rect(BesideTheGlyph, 8f), {}, {})
                    }
                }
            }
        }
        play(CARD_RESIZE_MS.milliseconds * 4)
        play(3.seconds)
        open.value = false
        play(1.seconds)
        val starts = engine.starts.count { it.sound }
        open.value = true
        play(CARD_RESIZE_MS.milliseconds * 4)
        assertTrue(glyphShown(), "the reopened ended clip shows no replay glyph")
        assertEquals(starts, engine.starts.count { it.sound }, "the reopened ended clip played again by itself")
        val shown = engine.positionIn(pixel(BesideTheGlyph))
        assertTrue(shown != null && shown >= engine.length - SLACK, "the reopened ended clip shows $shown, not its last frame")
        press(Key.Spacebar)
        val replay = engine.starts.last { it.sound }
        assertTrue((replay.from ?: Duration.ZERO) < SLACK, "the replay started from ${replay.from}")
    }

    @Test
    fun pausingAClipSilencesItOnTheFrameItsPauseGlyphAppears() = runPhoneUiTest {
        show(FakeClipEngine(length = 20.seconds), listOf(reel("a", 1, start)))
        openTile()
        play(1.seconds)
        assertEquals(1f, engine.volume(A), "the opened clip is not heard")
        stage().performKeyInput { pressKey(Key.Spacebar) }
        val loud = (0 until GLYPH_FRAMES).filter {
            play(FRAME)
            glyphShown() && engine.volume(A) > 0f
        }
        assertEquals(emptyList(), loud, "the clip is heard on these frames with its pause glyph shown")
        assertEquals(0f, engine.volume(A), "the paused clip is still heard")
    }

    private fun runPhoneUiTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(PhoneWindow) { block() }

    private fun ComposeUiTest.show(
        engine: FakeClipEngine,
        items: List<SeriesItem>,
        tiles: List<Widget> = OneTile,
        rotation: MutableState<SaveableStateRegistry?>? = null,
    ) {
        this@MediaObjectContractTest.engine = engine
        val clips = items.filterIsInstance<SeriesItem.Reel>()
        val state = elements { clips.lastOrNull()?.let { clip(it.clip) } }
        val series = TileSeries(items, emptySet(), onShare = {})
        val cards = CardAmbient(engine)
        mainClock.autoAdvance = false
        setContent {
            Rotating(rotation != null, rotation?.value) {
                TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme {
                        WithFullScreen(on = true) {
                            CardGrid(tiles.views(state), GridKind.DETAIL, null, clips.lastOrNull()?.file, series = series)
                        }
                    }
                }
            }
        }
        play(CARD_RESIZE_MS.milliseconds * 2)
    }

    private fun ComposeUiTest.play(by: Duration) {
        repeat((by / FRAME).toInt().coerceAtLeast(1)) {
            engine.advance(FRAME)
            mainClock.advanceTimeBy(FRAME.inWholeMilliseconds)
            waitForIdle()
        }
    }

    private fun ComposeUiTest.playToEightSecondsAfterASeek() {
        play(1.seconds)
        press(Key.Spacebar)
        press(Key.DirectionRight)
        press(Key.Spacebar)
        play(2.seconds)
    }

    private fun ComposeUiTest.tileBounds() = onAllNodesWithContentDescription(CLIP_TILE)[0].fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.tileCentre() = tileBounds().center

    private fun ComposeUiTest.openTile() {
        onAllNodesWithContentDescription(CLIP_TILE)[0].performTouchInput { click(center) }
        play(CARD_RESIZE_MS.milliseconds * 4)
    }

    private fun ComposeUiTest.stage(): SemanticsNodeInteraction {
        val withActions = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        val found = onAllNodes(withActions, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        return if (found) onNode(withActions, useUnmergedTree = true) else onRoot()
    }

    private fun ComposeUiTest.press(key: Key) {
        stage().performKeyInput { pressKey(key) }
        play(CARD_RESIZE_MS.milliseconds * 2)
    }

    private fun ComposeUiTest.clipPicture(): Rect {
        val frame = engine.colorAt(A, assertNotNull(engine.position(A), "$A shows no frame"))
        val map = onRoot().captureToImage().toPixelMap()
        return assertNotNull(map.boundsOf(ColorMatch(listOf(frame), CLIP_COLOR_SLACK)), "no picture of $A on screen").toRect()
    }

    private fun ComposeUiTest.pixel(at: Offset): Color {
        val image = onRoot().captureToImage().toPixelMap()
        return image[at.x.toInt().coerceIn(0, image.width - 1), at.y.toInt().coerceIn(0, image.height - 1)]
    }

    private fun ComposeUiTest.glyphShown() = onAllNodesWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val A = "a.mp4"
        const val B = "b.mp4"
        const val CLOSE = "Close"
        const val CLIP_TILE = "Clip"
        const val LANDED_FRAMES = 90
        const val CLIP_COLOR_SLACK = 0.02f
        const val LATE_FRAMES = 120
        const val GLYPH_FRAMES = 20
        val FRAME = 16.milliseconds
        val SLACK = 500.milliseconds
        val BesideTheGlyph = Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.55f)
        val OneTile = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)))
        val TwoTiles = listOf(
            tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)),
            tile(WidgetKind.PHOTOS, Place(col = 2, row = 0, cols = 2, rows = 2)),
        )
    }
}

@Composable
private fun Rotating(rotates: Boolean, registry: SaveableStateRegistry?, content: @Composable () -> Unit) {
    if (!rotates) return content()
    registry?.let { CompositionLocalProvider(LocalSaveableStateRegistry provides it, content = content) }
}
