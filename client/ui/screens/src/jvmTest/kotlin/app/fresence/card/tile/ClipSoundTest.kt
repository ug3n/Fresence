package app.fresence.card.tile

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VOLUME_SLIDER
import app.fresence.media.Loudness
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ClipSoundTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val clip = clipOf("sound", start + 1.hours)
    private val soundToggle = isToggleable()

    private fun soundDecoder(silent: Set<String> = emptySet()) =
        FakeClipDecoder(soundIn = { it !in silent }, playhead = HEARD_FOR, advance = HEARD_FOR, length = 20.seconds, mutedShows = true)

    private fun photoTile(cols: Int) = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = cols, rows = cols))

    private fun ComposeUiTest.show(cards: CardAmbient, content: @Composable () -> Unit) {
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme { WithFullScreen(on = true) { content() } }
            }
        }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }

    @Composable
    private fun grid(file: String, cols: Int = 2) =
        CardGrid(listOf(photoTile(cols)).views(elements { clip(clip) }), GridKind.DETAIL, null, file, Modifier.width(336.dp))

    @Composable
    private fun opened(file: String) = CardGrid(
        listOf(photoTile(2)).views(elements { clip(clip) }),
        GridKind.DETAIL,
        null,
        file,
        Modifier.width(336.dp),
        reveal = Revealing(WidgetKind.PHOTOS, opens = true),
        series = TileSeries(listOf(clip.toReel(file)), emptySet()),
    )

    @Test
    fun theToggleOnALargeClipTurnsItsSoundOnInPlace() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { grid("in-place.mp4") }
        onNode(soundToggle).assertIsOff().performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.loudFiles.isNotEmpty() }

        onNode(soundToggle).assertIsOn()
        assertEquals(listOf("in-place.mp4"), decoder.loudFiles.toList())
    }

    @Test
    fun aClipTellsItsTimeLeftBesideTheSoundToggle() = runComposeUiTest {
        show(CardAmbient(soundDecoder())) { grid("told.mp4") }
        onNode(soundToggle).assertExists()
        onNodeWithContentDescription("1 h left").assertExists()
    }

    @Test
    fun theToggleTurnsTheSoundOffAgain() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { grid("again.mp4") }
        onNode(soundToggle).performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.loudFiles.isNotEmpty() }
        onNode(soundToggle).performClick()
        waitForIdle()

        onNode(soundToggle).assertIsOff()
    }

    @Test
    fun aClipWithoutAnAudioTrackHasNoSoundToggle() = runComposeUiTest {
        show(CardAmbient(soundDecoder(silent = setOf("silent.mp4")))) { grid("silent.mp4") }
        onNode(soundToggle).assertDoesNotExist()
    }

    @Test
    fun aOneCellClipHasNoSoundToggle() = runComposeUiTest {
        show(CardAmbient(soundDecoder())) { grid("one-cell.mp4", cols = 1) }
        onNode(soundToggle).assertDoesNotExist()
    }

    @Test
    fun anotherClipTakingSoundPausesTheViewer() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        lateinit var otherSound: ClipSound
        show(cards) {
            otherSound = rememberClipSound()
            opened("opened.mp4")
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { "opened.mp4" in decoder.loudFiles && cards.audio.loud != null }
        otherSound.toggle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.pauses.getValue("opened.mp4").value != null }

        assertNotNull(decoder.pauses.getValue("opened.mp4").value)
    }

    @Test
    fun anotherClipTakingSoundPausesATilelessViewer() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        lateinit var otherSound: ClipSound
        show(cards) {
            otherSound = rememberClipSound()
            HostedViewer(TileSeries(listOf(clip.toReel("tileless.mp4")), emptySet()), 0, Rect(0f, 0f, 100f, 100f), {}, {})
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { "tileless.mp4" in decoder.loudFiles && cards.audio.loud != null }
        otherSound.toggle()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.pauses.getValue("tileless.mp4").value != null }
        assertNotNull(decoder.pauses.getValue("tileless.mp4").value)
    }

    @Test
    fun openingAClipHeardInPlaceGoesOnFromWhereItIs() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { grid("go-on.mp4") }
        onNode(soundToggle).performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.starts.isNotEmpty() }
        waitForIdle()
        openTile()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.starts.size >= 2 }

        assertEquals(listOf(HEARD_FOR, HEARD_FOR * 2), decoder.starts.map { it ?: Duration.ZERO })
    }

    @Test
    fun openingAMutedClipGoesOnFromItsTilesFrame() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { grid("from-tile.mp4") }
        openTile()
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.starts.isNotEmpty() }

        assertEquals(listOf(HEARD_FOR), decoder.starts.map { it ?: Duration.ZERO })
    }

    @Test
    fun theMuteKeyQuietsAnOpenedClipWithoutStoppingIt() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { opened("quiet.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.gains.containsKey("quiet.mp4") }
        onRoot().performKeyInput { pressKey(Key.M) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()

        assertEquals(0f, decoder.gains.getValue("quiet.mp4").value)
        assertNull(decoder.pauses.getValue("quiet.mp4").value)
        assertEquals(listOf("quiet.mp4"), decoder.loudFiles.toList())
    }

    @Test
    fun hoveringTheSoundToggleOffersAVolumeThatTheWheelAndADragSet() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder, loudness = Loudness(adjustable = true))
        show(cards) { opened("volume.mp4") }
        awaitHeard("volume.mp4", decoder, cards.audio)
        onNodeWithTag(VOLUME_SLIDER).assertDoesNotExist()

        onNode(soundToggle).performMouseInput { moveTo(center) }
        settle()
        onNodeWithTag(VOLUME_SLIDER).assertExists()
        onNode(soundToggle).performMouseInput { scroll(10f) }
        settle()
        assertEquals(0.5f, cards.media.loudness.level, 0.001f)
        assertEquals(0.125f, decoder.gains.getValue("volume.mp4").value, 0.001f)

        onNodeWithTag(VOLUME_SLIDER).performMouseInput {
            moveTo(center)
            press()
            moveTo(Offset(center.x, bottom + height))
            release()
        }
        settle()
        onNode(soundToggle).assertIsOff()
        assertEquals(0f, decoder.gains.getValue("volume.mp4").value)

        onNode(soundToggle).performClick()
        settle()
        onNode(soundToggle).assertIsOn()
        assertTrue(cards.media.loudness.level > 0f, "unmuting a zero volume left it silent")

        onNode(soundToggle).performMouseInput {
            moveTo(center)
            moveTo(Offset(center.x + width * 3, center.y))
        }
        settle()
        onNodeWithTag(VOLUME_SLIDER).assertDoesNotExist()
    }

    @Test
    fun aToggleThatCannotAdjustTheVolumeOffersNoSlider() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        show(cards) { opened("fixed.mp4") }
        awaitHeard("fixed.mp4", decoder, cards.audio)

        onNode(soundToggle).performMouseInput { moveTo(center) }
        settle()

        onNodeWithTag(VOLUME_SLIDER).assertDoesNotExist()
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }

    @Test
    fun theNextOpenedClipStaysQuiet() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        cards.media.muted = true
        show(cards) { opened("next.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.gains.containsKey("next.mp4") }

        assertEquals(0f, decoder.gains.getValue("next.mp4").value)
    }

    @Test
    fun anOpenedClipWithSoundMutesFromTheSoundToggleWithoutStopping() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { opened("loud.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { "loud.mp4" in decoder.loudFiles }
        waitForIdle()

        onNode(soundToggle).assertIsOn().performClick()
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()

        onNode(soundToggle).assertIsOff()
        assertEquals(0f, decoder.gains.getValue("loud.mp4").value)
        assertNull(decoder.pauses.getValue("loud.mp4").value)
    }

    @Test
    fun anOpenedClipWithoutSoundHasNoSoundToggle() = runComposeUiTest {
        val decoder = soundDecoder(silent = setOf("silent.mp4"))
        show(CardAmbient(decoder)) { opened("silent.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.gains.containsKey("silent.mp4") }
        waitForIdle()

        onNode(soundToggle).assertDoesNotExist()
    }

    @Test
    fun theMuteKeyIgnoresAClipWithoutSound() = runComposeUiTest {
        val cards = CardAmbient(soundDecoder(silent = setOf("silent-key.mp4")))
        show(cards) { opened("silent-key.mp4") }
        onRoot().performKeyInput { pressKey(Key.M) }
        waitForIdle()
        assertEquals(false, cards.media.muted)
    }

    @Test
    fun aPausedClipReleasesItsSoundInTheFrameOfThePause() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        show(cards) { opened("pause-frame.mp4") }
        awaitHeard("pause-frame.mp4", decoder, cards.audio)
        mainClock.autoAdvance = false
        onRoot().performKeyInput { keyDown(Key.Spacebar) }
        mainClock.advanceTimeByFrame()

        assertNotNull(decoder.pauses.getValue("pause-frame.mp4").value, "the player runs on in the frame of the pause")
        assertNull(cards.audio.loud, "the paused clip still holds the audio token")
    }

    @Test
    fun aMutedClipReleasesItsSoundAndTakesItBackWhenUnmuted() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        show(cards) { opened("muted-token.mp4") }
        awaitHeard("muted-token.mp4", decoder, cards.audio)

        onRoot().performKeyInput { pressKey(Key.M) }
        waitForIdle()
        assertNull(cards.audio.loud, "the muted clip still holds the audio token")
        onRoot().performKeyInput { pressKey(Key.M) }
        waitForIdle()

        assertNotNull(cards.audio.loud)
        assertNull(decoder.pauses.getValue("muted-token.mp4").value)
    }

    @Test
    fun aSeekKeepsTheSoundUntilAnotherClipTakesIt() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        lateinit var otherSound: ClipSound
        show(cards) {
            otherSound = rememberClipSound()
            HostedViewer(TileSeries(listOf(clip.toReel("seek-token.mp4")), emptySet()), 0, Rect(0f, 0f, 100f, 100f), {}, {})
        }
        awaitHeard("seek-token.mp4", decoder, cards.audio)
        val meter = onNodeWithTag(VIEWER_METER, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { down(meter.center) }
        waitForIdle()
        assertNotNull(decoder.pauses.getValue("seek-token.mp4").value)
        assertNotNull(cards.audio.loud, "a seek gave up the sound")

        otherSound.toggle()
        waitForIdle()
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SEEK_SETTLED_MS)
        waitForIdle()

        assertNotNull(decoder.pauses.getValue("seek-token.mp4").value, "the viewer plays over the other clip")
        assertTrue(otherSound.loud, "the sought clip took the sound back")
    }

    @Test
    fun aClosedViewerPlaysNoSound() = runComposeUiTest {
        val decoder = soundDecoder()
        show(CardAmbient(decoder)) { opened("closing.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { "closing.mp4" in decoder.loudFiles }
        waitForIdle()
        assertNull(decoder.pauses.getValue("closing.mp4").value)
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Close").performClick()
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 4L)
        waitForIdle()
        onNodeWithContentDescription("Close").assertDoesNotExist()
        assertNotNull(decoder.pauses.getValue("closing.mp4").value, "the closed viewer plays on")
    }

    private fun ComposeUiTest.awaitHeard(file: String, decoder: FakeClipDecoder, audio: ClipAudio) {
        waitUntil(timeoutMillis = UI_WAIT_MS) { file in decoder.loudFiles && audio.loud != null }
        waitForIdle()
    }

    private fun ComposeUiTest.openTile() {
        onRoot().performTouchInput { click(Offset(10f, 120f)) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }
}

private val HEARD_FOR = 5.seconds
private const val SEEK_SETTLED_MS = 1_000L
