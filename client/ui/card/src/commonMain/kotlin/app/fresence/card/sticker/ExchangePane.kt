package app.fresence.card.sticker

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import app.fresence.card.tile.PolygonShape
import fresence.content.v1.Ink
import fresence.content.v1.Paper

val ExchangeSenderShape: Shape = PolygonShape(exchangeSenderCut())

val ExchangeFriendShape: Shape = PolygonShape(exchangeFriendCut())

@Composable
fun ExchangeSenderCover(paper: Paper, modifier: Modifier = Modifier) = CameraCover(paper, modifier)

@Composable
fun ExchangeFriendCover(paper: Paper, modifier: Modifier = Modifier) = CameraCover(paper, modifier)

@Composable
private fun CameraCover(paper: Paper, modifier: Modifier = Modifier) {
    val toned = tonedPaper(paper)
    val ink = paperInk(Ink.INK_BLACK, paper)
    Canvas(modifier) { cameraCover(toned, ink) }
}
