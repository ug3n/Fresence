package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.media.art
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Card
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameSession
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.ChessTile as ChessWidget
import fresence.content.v1.GameTile as GameWidget

@OptIn(ExperimentalTestApi::class)
class GameTileViewTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun card(widget: Widget) = Card(
        devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
        layout = Layout(detail = listOf(widget)),
    )

    private fun gameWidget(vararg forms: Form, cols: Int = 4, rows: Int = 1) =
        Widget(place = Place(cols = cols, rows = rows), forms = forms.toList(), game = GameWidget(ref = ElementRef(element = "game")))

    private fun chessWidget(form: Form, cols: Int, rows: Int) =
        Widget(place = Place(cols = cols, rows = rows), forms = listOf(form), chess = ChessWidget(ref = ElementRef(element = "chess")))

    private fun element(id: String, observed: Instant, build: (Element) -> Element) = build(
        Element(id = id, observed_at = observed.toWire(), valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0)),
    )

    private fun game(observed: Instant) = element("game", observed) {
        val started = (now - 65.minutes).toWire()
        it.copy(game = Game(name = "Hades", started_at = started, today = listOf(GameSession(name = "Hades", started_at = started))))
    }

    private val lastGame = ChessGame(
        fen = "8/8/8/8/8/8/8/K6k",
        color = ChessColor.CHESS_COLOR_WHITE,
        result = ChessResult.CHESS_RESULT_WIN,
        ending = ChessEnding.CHESS_ENDING_CHECKMATE,
        opponent = "knightmare",
        opponent_rating = 1250,
        moves = 31,
        delta = 8,
        ended_at = now.toWire(),
    )

    private fun chess(observed: Instant, last: ChessGame? = lastGame) = element("chess", observed) {
        it.copy(chess = Chess(user = "pawnstorm", mode = ChessMode.CHESS_MODE_RAPID, rating = 1225, best = 1300, history = listOf(1200, 1225), last = last))
    }

    private fun view(widget: Widget, vararg elements: Pair<String, Element>): WidgetView =
        resolveCard(card(widget), setOf(laptop), mapOf(laptop to elements.associate { (id, e) -> ElementId(id) to e }), now).detail.single()

    private fun show(view: WidgetView, width: Dp, height: Dp, tile: @Composable BoxWithConstraintsScope.(WidgetView) -> Unit, check: ComposeUiTest.() -> Unit) =
        runComposeUiTest {
            setContent {
                TileTime(now) { MaterialTheme(typography = fresenceTypography()) { BoxWithConstraints(Modifier.size(width, height)) { tile(view) } } }
            }
            check()
        }

    private fun showGame(view: WidgetView, check: ComposeUiTest.() -> Unit) = show(view, 280.dp, 64.dp, { GameTile(it) }, check)

    private fun showChess(view: WidgetView, width: Dp, height: Dp, check: ComposeUiTest.() -> Unit) = show(view, width, height, { ChessTile(it) }, check)

    @Test
    fun aFreshGameShowsItsNameAndTheSession() {
        val fresh = view(gameWidget(Form.FORM_BANNER), "game" to game(now))

        assertTrue(!assertIs<WidgetState.Shown>(fresh.state).offline)
        showGame(fresh) {
            onNodeWithText("Hades").assertExists()
            onNodeWithText("1h 5m").assertExists()
        }
    }

    @Test
    fun anArtlessGameNameShrinksOnOneLineBeforeItWraps() {
        val name = "Kingdom Come Rising"
        val artless = element("game", now) { it.copy(game = Game(name = name, started_at = (now - 65.minutes).toWire())) }
        show(view(gameWidget(Form.FORM_BANNER, cols = 2), "game" to artless), 168.dp, 80.dp, { GameTile(it) }) {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(name).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(1, layouts.single().lineCount)
        }
    }

    @Test
    fun aStaleGameKeepsTheLastSessionOffline() {
        val stale = view(gameWidget(Form.FORM_BANNER), "game" to game(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        showGame(stale) {
            onNodeWithText("Hades").assertExists()
            onNodeWithText("1h 5m").assertExists()
        }
    }

    @Test
    fun anAbsentGameShowsThePlaceholder() {
        val absent = view(gameWidget(Form.FORM_BANNER))

        assertEquals(WidgetState.Absent, absent.state)
        showGame(absent) { onNodeWithText("Not in a game").assertExists() }
    }

    @Test
    fun aOneByOneCoverShowsOnlyTheTimeWithoutTheName() {
        val cover = view(gameWidget(Form.FORM_COVER, cols = 1, rows = 1), "game" to game(now))

        show(cover, 70.dp, 70.dp, { GameTile(it) }) {
            onNode(SemanticsMatcher.expectValue(TileSlot, "time")).assertExists()
            onNodeWithText("Hades").assertDoesNotExist()
        }
    }

    private fun timeHeightAt(fontScale: Float, art: GameArt?): Int {
        val played = element("game", now) {
            it.copy(game = Game(name = "Hades", started_at = (now - 65.minutes).toWire(), art = art))
        }
        val tile = view(gameWidget(Form.FORM_BANNER), "game" to played)
        var height = 0
        runComposeUiTest {
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    TileTime(now) { MaterialTheme(typography = fresenceTypography()) { BoxWithConstraints(Modifier.size(280.dp, 64.dp)) { GameTile(tile) } } }
                }
            }
            height = onNodeWithText("1h 5m").fetchSemanticsNode().size.height
        }
        return height
    }

    @Test
    fun aGamePillOnArtStaysReadableAtFontTwo() {
        val art = GameArt(header_ = CardRes.getUri("drawable/demo_kite_marshals_header.jpg"))

        assertEquals(timeHeightAt(1.3f, art), timeHeightAt(2f, art))
    }

    @Test
    fun aGamePillWithoutArtStillFollowsTheFontScale() {
        assertTrue(timeHeightAt(2f, null) > timeHeightAt(1.3f, null))
    }

    @Test
    fun aFreshChessProfileShowsTheRatingOnline() {
        val fresh = view(chessWidget(Form.FORM_RATING, 4, 2), "chess" to chess(now))

        assertTrue(!assertIs<WidgetState.Shown>(fresh.state).offline)
        showChess(fresh, 280.dp, 128.dp) { onNodeWithText("1225").assertExists() }
    }

    @Test
    fun aStaleChessProfileKeepsTheLastRatingOffline() {
        val stale = view(chessWidget(Form.FORM_RATING, 4, 2), "chess" to chess(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        showChess(stale, 280.dp, 128.dp) { onNodeWithText("1225").assertExists() }
    }

    @Test
    fun anAbsentChessProfileShowsThePlaceholder() {
        val absent = view(chessWidget(Form.FORM_RATING, 4, 1))

        assertEquals(WidgetState.Absent, absent.state)
        showChess(absent, 280.dp, 64.dp) { onNodeWithText("No games").assertExists() }
    }

    @Test
    fun aRatingFormShowsTheRatingWithoutAGame() {
        val rating = view(chessWidget(Form.FORM_RATING, 4, 1), "chess" to chess(now, last = null))

        showChess(rating, 280.dp, 64.dp) {
            onNodeWithText("1225").assertExists()
            onNodeWithText("best 1300").assertDoesNotExist()
        }
    }

    @Test
    fun aRatingFormShowsNeitherTheModeNorTheLastGameDelta() {
        val rating = view(chessWidget(Form.FORM_RATING, 2, 1), "chess" to chess(now))

        showChess(rating, 140.dp, 70.dp) {
            onNodeWithText("1225").assertExists()
            onNodeWithText("Rapid").assertDoesNotExist()
            onNodeWithText("+8").assertDoesNotExist()
        }
    }

    @Test
    fun aSavedBoardTileShowsTheRating() {
        val board = view(chessWidget(Form.FORM_BOARD, 4, 2), "chess" to chess(now))

        showChess(board, 280.dp, 128.dp) {
            onNodeWithText("1225").assertExists()
            onNodeWithText("Won by checkmate").assertDoesNotExist()
        }
    }

    @Test
    fun aKindThisClientDoesNotKnowShowsItsFallbackText() = runComposeUiTest {
        val unknown = Widget(place = Place(cols = 4, rows = 1), fallback = Fallback(label = "Pulse", text = "72 bpm"))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(unknown)),
        )
        val view = resolveCard(card, setOf(laptop), emptyMap(), now).detail.single()
        assertIs<WidgetState.Unknown>(view.state)
        setContent { TileTime(now) { MaterialTheme { WidgetTile(view, null, null, false, Modifier.size(280.dp, 64.dp)) } } }
        onNodeWithText("72 bpm").assertExists()
        onNodeWithText("Pulse").assertExists()
    }
}
