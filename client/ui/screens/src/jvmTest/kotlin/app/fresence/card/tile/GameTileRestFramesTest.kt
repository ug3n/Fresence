package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.TICK_MS
import app.fresence.uikit.framesRequested
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameSession
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.coroutines.delay
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import fresence.content.v1.GameTile as GameWidget

private const val WINDOW_MS = 2_000L

@OptIn(ExperimentalTestApi::class)
class GameTileRestFramesTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun view(form: Form, cols: Int, rows: Int): WidgetView {
        val started = (now - 65.minutes).toWire()
        val game = Element(
            id = "game",
            observed_at = now.toWire(),
            valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
            game = Game(name = "Hades", started_at = started, today = listOf(GameSession(name = "Hades", started_at = started))),
        )
        val widget = Widget(place = Place(cols = cols, rows = rows), forms = listOf(form), game = GameWidget(ref = ElementRef(element = "game")))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(widget)),
        )
        return resolveCard(card, setOf(laptop), mapOf(laptop to mapOf(ElementId("game") to game)), now).detail.single()
    }

    private fun ComposeUiTest.show(view: WidgetView, width: Dp, height: Dp) {
        mainClock.autoAdvance = false
        setContent {
            val time = remember { mutableStateOf(now) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(TICK_MS)
                    time.value += 1.seconds
                }
            }
            TileTime(time, LocalMinute provides rememberMinute(time)) {
                MaterialTheme { BoxWithConstraints(Modifier.size(width, height)) { GameTile(view) } }
            }
        }
        mainClock.advanceTimeBy(TICK_MS)
    }

    private fun assertQuietPastTheLimit(form: Form, cols: Int, rows: Int, width: Dp, height: Dp) = runComposeUiTest {
        show(view(form, cols, rows), width, height)
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds + TICK_MS)
        assertEquals(0, framesRequested(WINDOW_MS), "a game tile shown as $form requests frames past the animation limit")
    }

    @Test
    fun aBannerRowShowsTheSessionInMinutesAndFollowsTheMinuteClock() = runComposeUiTest {
        show(view(Form.FORM_BANNER, 4, 1), 280.dp, 64.dp)
        onNodeWithText("1h 5m").assertExists()
        mainClock.advanceTimeBy(1.minutes.inWholeMilliseconds)
        onNodeWithText("1h 6m").assertExists()
    }

    @Test
    fun aBannerRowRequestsNoFramePastTheAnimationLimit() = assertQuietPastTheLimit(Form.FORM_BANNER, 4, 1, 280.dp, 64.dp)

    @Test
    fun aTallBannerRequestsNoFramePastTheAnimationLimit() = assertQuietPastTheLimit(Form.FORM_BANNER, 2, 2, 160.dp, 160.dp)

    @Test
    fun aHeroRequestsNoFramePastTheAnimationLimit() = assertQuietPastTheLimit(Form.FORM_HERO, 4, 1, 280.dp, 64.dp)

    @Test
    fun aCoverRequestsNoFramePastTheAnimationLimit() = assertQuietPastTheLimit(Form.FORM_COVER, 2, 1, 160.dp, 64.dp)
}
