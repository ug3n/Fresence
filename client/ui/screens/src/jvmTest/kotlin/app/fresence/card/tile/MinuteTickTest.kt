package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.MediaTile
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.time.agoText
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.MediaTile
import fresence.content.v1.Place
import fresence.content.v1.RecentTrack
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.geometry.Place as EditorPlace

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)
class MinuteTickTest {
    private val start = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun wire(at: Instant) = com.squareup.wire.Instant.ofEpochSecond(at.epochSeconds, 0)

    private fun skyView(): WidgetView {
        val forecast = Element(
            id = "weather",
            observed_at = wire(start),
            valid_for = com.squareup.wire.Duration.ofSeconds(36_000, 0),
            weather = Weather(
                place = "Oslo",
                hours = listOf(
                    WeatherHour(at = wire(start - 30.minutes), temp_c = 9f, condition = WeatherCondition.WEATHER_CONDITION_CLEAR),
                    WeatherHour(at = wire(start + 5.hours), temp_c = 9f, condition = WeatherCondition.WEATHER_CONDITION_CLEAR),
                ),
            ),
        )
        val sky = WeatherTile(ref = ElementRef(element = "weather"))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(row = listOf(Widget(place = Place(cols = 2, rows = 1), forms = listOf(Form.FORM_SKY), weather = sky))),
        )
        return resolveCard(card, setOf(laptop), mapOf(laptop to mapOf(ElementId("weather") to forecast)), start).row.single()
    }

    private fun mediaView(played: Boolean = false): WidgetView {
        val element = Element(
            id = "media",
            observed_at = wire(start),
            valid_for = com.squareup.wire.Duration.ofSeconds(36_000, 0),
            media = Media(
                title = if (played) "" else "Steady track",
                artist = "Steady artist",
                kind = MediaKind.MEDIA_KIND_MUSIC,
                recent = listOfNotNull(
                    RecentTrack(title = "Old steady track", ended_at = wire(start - 3.hours)).takeIf { played },
                    RecentTrack(title = "Hidden track", ended_at = wire(start - 6.minutes)),
                ),
            ),
        )
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(
                row = listOf(
                    Widget(
                        place = Place(cols = 2, rows = 1),
                        forms = listOf(Form.FORM_PLAYER),
                        media = MediaTile(ref = ElementRef(element = "media")),
                    ),
                ),
            ),
        )
        return resolveCard(card, setOf(laptop), mapOf(laptop to mapOf(ElementId("media") to element)), start).row.single()
    }

    @androidx.compose.runtime.Composable
    private fun Ago(at: Instant) = Text(agoText(at))

    @androidx.compose.runtime.Composable
    private fun steadyViews(): List<WidgetView> {
        val steady = tile(WidgetKind.MEASURE, EditorPlace(col = 0, row = 0, cols = 2, rows = 1), form = Form.FORM_TEXT, source = "t")
        return listOf(steady).views(elements { text("t", "Steady") })
    }

    private fun photoViews(expiresIn: Duration): List<WidgetView> =
        listOf(tile(WidgetKind.PHOTOS, EditorPlace(col = 0, row = 0, cols = 1, rows = 1))).views(elements { photo(photoOf("p$expiresIn", start + expiresIn)) })

    @Test
    fun aMinuteTickRecomposesOnlyTheScopesWhoseTextChanged() = runComposeUiTest {
        val ticker = mutableStateOf(start)
        val sky = skyView()
        val media = mediaView()
        val played = mediaView(played = true)
        setContent {
            TileTime(ticker, LocalMinute provides rememberMinute(ticker)) {
                MaterialTheme {
                    Column {
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { CardGrid(photoViews(5.hours + 30.minutes), GridKind.DETAIL, "x", null) }
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { CardGrid(photoViews(9.minutes + 30.seconds), GridKind.DETAIL, "x", null) }
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { MediaTile(media) }
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { MediaTile(played) }
                        Ago(start - 2.hours - 10.seconds)
                        Ago(start - 9.minutes - 30.seconds)
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { WeatherTile(sky, MaterialTheme.colorScheme.surface) }
                        BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { CardGrid(steadyViews(), GridKind.DETAIL, null, null, live = true) }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(WARM_UP_MS)
        onNodeWithContentDescription("5 h left", substring = true).assertExists()
        onNodeWithContentDescription("10 min left", substring = true).assertExists()
        onNodeWithText("9 min ago").assertExists()
        onNodeWithText("Steady track").assertExists()
        onNodeWithText("Hidden track").assertDoesNotExist()
        onNodeWithText("Old steady track").assertExists()
        val composed = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("app.fresence.")) composed += info.substringBefore(" (").substringAfterLast('.')
            }
            override fun traceEventEnd() {}
            override fun isTraceInProgress() = true
        })
        try {
            ticker.value = start + 1.minutes
            mainClock.advanceTimeBy(WARM_UP_MS)
        } finally {
            Composer.setTracer(null)
        }
        onNodeWithContentDescription("9 min left", substring = true).assertExists()
        onNodeWithText("10 min ago").assertExists()
        onNodeWithText("2 h ago").assertExists()
        onNodeWithText("Steady").assertExists()
        assertEquals(1, composed.count { it == "SpokenTimeLeft" }, "only the time left that is told in minutes changes with the minute: $composed")
        assertEquals(1, composed.count { it == "MediaRim" }, "only the draining arc moves with the minute: $composed")
        assertEquals(0, composed.count { it == "WidgetTile" }, "a minute of a draining arc recomposed its whole tile: $composed")
        assertEquals(1, composed.count { it == "Ago" }, "an hour age recomposed with the minute: $composed")
        val steadyScopes = setOf(
            "ValueRuleLayout", "ValueTile", "WeatherTile", "SkyTile", "WeatherSky", "SideSky", "CardGrid", "MediaTile", "PlayerTitles", "RuleLayout",
        )
        assertEquals(emptyList(), composed.filter { it in steadyScopes }, "a minute tick recomposed a tile whose text did not change: $composed")
    }

    private companion object {
        const val WARM_UP_MS = 1_000L
    }
}
