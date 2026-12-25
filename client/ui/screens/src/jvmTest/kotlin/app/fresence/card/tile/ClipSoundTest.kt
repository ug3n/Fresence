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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.HostedViewer
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.mutes.containsKey("quiet.mp4") }
        onRoot().performKeyInput { pressKey(Key.M) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()

        assertEquals(true, decoder.mutes.getValue("quiet.mp4").value)
        assertNull(decoder.pauses.getValue("quiet.mp4").value)
        assertEquals(listOf("quiet.mp4"), decoder.loudFiles.toList())
    }

    @Test
    fun theNextOpenedClipStaysQuiet() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        cards.media.muted = true
        show(cards) { opened("next.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.mutes.containsKey("next.mp4") }

        assertEquals(true, decoder.mutes.getValue("next.mp4").value)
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
        assertEquals(true, decoder.mutes.getValue("loud.mp4").value)
        assertNull(decoder.pauses.getValue("loud.mp4").value)
    }

    @Test
    fun anOpenedClipWithoutSoundHasNoSoundToggle() = runComposeUiTest {
        val decoder = soundDecoder(silent = setOf("silent.mp4"))
        show(CardAmbient(decoder)) { opened("silent.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { decoder.mutes.containsKey("silent.mp4") }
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
    @Ignore("#591: a paused clip keeps the audio token until it is disposed, and its player is paused a frame late")
    fun aPausedClipReleasesItsSoundInTheFrameOfThePause() = runComposeUiTest {
        val decoder = soundDecoder()
        val cards = CardAmbient(decoder)
        show(cards) { opened("pause-frame.mp4") }
        waitUntil(timeoutMillis = UI_WAIT_MS) { "pause-frame.mp4" in decoder.loudFiles }
        waitForIdle()
        assertNotNull(cards.audio.loud)
        mainClock.autoAdvance = false
        onRoot().performTouchInput { click(Offset(PAUSE_TAP, PAUSE_TAP)) }
        mainClock.advanceTimeByFrame()

        assertNotNull(decoder.pauses.getValue("pause-frame.mp4").value, "the player runs on in the frame of the pause")
        assertNull(cards.audio.loud, "the paused clip still holds the audio token")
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

    private fun ComposeUiTest.openTile() {
        onRoot().performTouchInput { click(Offset(10f, 120f)) }
        mainClock.advanceTimeBy(CARD_RESIZE_MS * 2L)
        waitForIdle()
    }
}

private val HEARD_FOR = 5.seconds
private const val PAUSE_TAP = 150f
