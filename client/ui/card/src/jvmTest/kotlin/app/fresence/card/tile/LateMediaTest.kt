package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.Registers
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.rememberMediaViewing
import app.fresence.media.LocalLogWarn
import app.fresence.media.LogError
import app.fresence.media.SlotShape
import app.fresence.media.ViewerPhase
import app.fresence.media.mediaSlot
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.datetime.TimeZone
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class LateMediaTest {
    private val now = Instant.parse("2026-10-01T12:00:00Z")
    private val photo = photo("late")
    private val pair = listOf("older", "tapped").map { SeriesItem.Shot(it, photo(it), null) }
    private val warnings = mutableListOf<Pair<String, Map<String, Any?>>>()
    private var viewing: MediaViewing? = null

    @Test
    fun aViewerOpenedBeforeItsPhotoArrivedRebuildsTheScreenMediaWhenTheFileArrives() = runComposeUiTest {
        var file by mutableStateOf<String?>(null)
        var screen: MediaScreen? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(now)) {
                MediaScreenLayout {
                    screen = LocalMediaScreen.current
                    val series = TileSeries(listOf(SeriesItem.Shot(photo.media_id.utf8(), photo, file)), emptySet())
                    ThumbHostedViewer(series)
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val before = assertNotNull(screen?.shown?.media, "the viewer registers its media before the file arrives")
        file = "late.jpg"
        mainClock.advanceTimeBy(SETTLE_MS)
        val after = assertNotNull(screen?.shown?.media, "the viewer keeps media after the file arrives")
        assertNotSame(before, after, "the media built without a file is still the one the screen hosts, so the host keeps drawing no photo")
    }

    @Test
    fun anotherItemShownWhileTheViewerOpensIsReportedOnce() = runPairViewer {
        mainClock.advanceTimeBy(FLIGHT_START_MS)
        goTo(0)
        mainClock.advanceTimeBy(SETTLE_MS)
        val (event, fields) = warnings.single()
        assertEquals("viewer_flight_other_item", event)
        assertEquals(
            mapOf<String, Any?>(
                "tapped" to "tapped",
                "expected" to "tapped",
                "shown" to "older",
                "items" to "older tapped",
                "files" to "false false",
                "page" to 0,
                "phase" to "opening",
            ),
            fields,
        )
    }

    @Test
    fun anItemSwipedToOnTheOpenViewerClosesWithoutAReport() = runPairViewer {
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(viewing?.viewer?.phase is ViewerPhase.Open)
        goTo(0)
        mainClock.advanceTimeBy(SETTLE_MS)
        runOnIdle { viewing?.viewer?.showFullScreen(false) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(emptyList(), warnings.map { it.second })
    }

    @Test
    fun aGlobeUnderTheFullScreenViewerDoesNotListenForShakes() = runComposeUiTest {
        val jerks = MutableSharedFlow<Offset>()
        var over by mutableStateOf<TileSeries?>(null)
        val globe = Widget(
            season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027),
            forms = listOf(Form.FORM_GLOBE),
            place = Place(col = 0, row = 0, cols = 2, rows = 2),
        )
        val view = resolveCard(Card(layout = Layout(detail = listOf(globe))), emptySet(), emptyMap(), now).detail
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(now),
                LocalZone provides TimeZone.UTC,
                LocalShakes provides Shakes(jerks, byTouch = false),
            ) {
                MaterialTheme {
                    MediaScreenLayout {
                        Box(Modifier.width(360.dp)) { CardGrid(view, GridKind.DETAIL, null, null) }
                        over?.let { ThumbHostedViewer(it) }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(1, jerks.subscriptionCount.value)

        over = TileSeries(pair, emptySet())
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(0, jerks.subscriptionCount.value, "the globe still listens under the full screen viewer")

        runOnIdle { viewing?.viewer?.showFullScreen(false) }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(1, jerks.subscriptionCount.value, "the globe does not listen again after the viewer closed")
    }

    private fun photo(id: String) = Photo(
        media_id = id.encodeUtf8(),
        key = "key".encodeUtf8(),
        mime = PhotoMime.PHOTO_MIME_JPEG,
        width = 4,
        height = 3,
        expires_at = (now + 1.hours).toWire(),
        posted_at = now.toWire(),
    )

    private fun ComposeUiTest.goTo(page: Int) = runOnIdle { viewing?.viewer?.goTo(page) }

    private fun runPairViewer(block: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        val log: LogError = { event, fields, _ -> warnings += event to fields.toMap() }
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(now), LocalLogWarn provides log) {
                MediaScreenLayout { ThumbHostedViewer(TileSeries(pair, emptySet()), start = 1) }
            }
        }
        block()
    }

    @Composable
    private fun ThumbHostedViewer(series: TileSeries, start: Int = 0) {
        val shown = rememberMediaViewing(series, series.items[start].id, DpSize(40.dp, 40.dp), {}) ?: return
        viewing = shown
        shown.Registers()
        Box(Modifier.offset(40.dp, 40.dp).size(40.dp).mediaSlot(shown.slot, SlotShape.Circle)) { shown.ThumbPicture(shown.current.id) }
    }

    private companion object {
        const val FLIGHT_START_MS = 64L
        const val SETTLE_MS = 1_500L
    }
}
