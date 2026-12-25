@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.geometry.GridSize
import app.fresence.card.media.Placeholder
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_chess_user_hint
import app.fresence.card.resources.tile_no_chess
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import fresence.content.v1.Chess
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource

const val CHESS_SYMBOL = "chess_queen"

val LocalChessUserMissing = staticCompositionLocalOf { false }

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.ChessTile(view: WidgetView) {
    val widget = view.widget
    val chess = (view.state as? WidgetState.Shown)?.elements?.get(CHESS_ELEMENT)?.element?.chess
    RatingTile(chess, widget)
}

@Composable
private fun BoxWithConstraintsScope.NoChessPlaceholder(modifier: Modifier = Modifier) {
    val hint = if (LocalChessUserMissing.current) Res.string.tile_chess_user_hint else Res.string.tile_no_chess
    Placeholder(CHESS_SYMBOL, stringResource(hint), Modifier.padding(inset()), modifier)
}

private const val SQUARE_PAWNS = 6
private const val WIDE_PAWNS = 8
private const val WIDE_COLS = 4
private val CellNumber = 26.sp
private val RowNumber = 28.sp
private val SquareNumber = 44.sp
private val BareNumber = 48.sp
private val PawnMargin = 8.dp
private val BottomPad = 12.dp
private val RowPad = 16.dp
private val CellPad = 6.dp
private val KnightSize = 32.dp
private val LoneKingRow = 36.dp
private val LoneKing = 56.dp
private val CellKing = 30.dp
private const val EARLIER_PAWN_TONE = 0.45f

private val ChessRule = TileRules.first { it.type == WidgetType.CHESS }

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
private fun BoxWithConstraintsScope.RatingTile(chess: Chess?, widget: Widget) {
    val reading = chess?.rating?.takeIf { it != 0 } != null
    val conditions = if (reading) setOf(TileCondition.READING) else emptySet()
    val layout = remember(widget, conditions) {
        ChessRule.layoutFor(Target(widget.shownForm, null, GridSize(widget.cols, widget.rows), widget.shownShape), conditions)
            ?.takeIf { !reading || it.condition != null }
    }
    RuleLayout(layout, conditions, widget to chess, Modifier.fillMaxSize()) {
        when {
            chess == null -> NoChessPlaceholder(Modifier.slot("missing"))
            else -> RatingForm(chess, widget)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
private fun BoxWithConstraintsScope.RatingForm(chess: Chess, widget: Widget) {
    val rating = chess.rating.takeIf { it != 0 }
    val history = chess.history.takeIf { it.size > 1 }
    when {
        rating == null -> if (shows("piece")) RatingPiece('k', if (widget.rows == 1) LoneKingRow else LoneKing, Modifier.align(Alignment.Center))
        widget.cols == 1 -> Column(Modifier.fillMaxSize().padding(CellPad), Arrangement.Center, Alignment.CenterHorizontally) {
            RatingPiece('k', CellKing)
            RatingNumber(rating, CellNumber, center = true)
        }
        widget.rows == 1 -> Row(Modifier.fillMaxSize().padding(horizontal = RowPad), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { RatingNumber(rating, RowNumber) }
            RatingPiece('n', KnightSize)
        }
        else -> {
            val wide = widget.cols >= WIDE_COLS
            val pad = if (wide) 14.dp else 12.dp
            val slots = if (wide) WIDE_PAWNS else SQUARE_PAWNS
            Column(Modifier.fillMaxSize().padding(bottom = BottomPad)) {
                if (history != null && shows("pawns")) {
                    Pawns(history.takeLast(slots + 1), slots, Modifier.weight(1f).fillMaxWidth().padding(horizontal = pad, vertical = PawnMargin))
                    RatingNumber(rating, SquareNumber, Modifier.padding(horizontal = pad), center = true)
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = pad), Arrangement.Center, Alignment.CenterHorizontally) {
                        if (shows("piece")) RatingPiece('k', CellKing)
                        RatingNumber(rating, BareNumber, center = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun RatingNumber(rating: Int, max: TextUnit, modifier: Modifier = Modifier, center: Boolean = false) {
    val style = valueStyle(MaterialTheme.typography.displayLarge).copy(
        fontWeight = FontWeight.Black,
        letterSpacing = (-0.04).em,
        fontFeatureSettings = "tnum",
        fontSize = max,
        lineHeight = max,
    )
    RuleText("rating", rating.toString(), modifier.fillMaxWidth(), style, textAlign = if (center) TextAlign.Center else TextAlign.Start)
}

@Composable
private fun RatingPiece(piece: Char, side: Dp, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(side).slot("piece")) { drawPiece(piece, color, size.width) }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun Pawns(history: List<Int>, slots: Int, modifier: Modifier) {
    val ink = flatInk()
    val colors = TallyColors(latest = ink.solid, earlier = lerp(ink.light, ink.solid, EARLIER_PAWN_TONE), rule = ink.soft)
    Canvas(modifier.slot("pawns")) { drawTally(history, slots, colors) }
}
