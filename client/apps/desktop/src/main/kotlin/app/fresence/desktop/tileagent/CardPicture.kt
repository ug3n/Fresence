package app.fresence.desktop.tileagent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.media.StillDrawing
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.editor.FilledCard
import app.fresence.ui.editor.ShownCard
import app.fresence.ui.model.PersonUi
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import fresence.content.v1.TileArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.time.Instant

private const val CARD_WIDTH = 392
private const val CARD_HEIGHT = 660
private const val MARGIN = 12
private const val SCALE = 1.5f
private const val SMALLER_SCALE = 1f
private const val MAX_BYTES = 1024 * 1024
private const val WARM_FRAMES = 30
private const val FRAME_NANOS = 50_000_000L

internal suspend fun cardPicture(
    name: String,
    layout: Layout,
    drawings: List<SceneDrawing>,
    now: Instant,
    canvases: Map<CanvasSlot, TileArt> = emptyMap(),
): ByteArray = cardPicture { scheme, actions -> FilledCard(name, layout, drawings, now, scheme, actions, canvases = canvases) }

internal suspend fun cardPicture(person: PersonUi, now: Instant, canvases: Map<CanvasSlot, TileArt> = emptyMap()): ByteArray =
    cardPicture { scheme, actions -> ShownCard(person, now, scheme, actions, canvases = canvases) }

private suspend fun cardPicture(card: @Composable (ColorScheme, CoroutineScope) -> Unit): ByteArray = withContext(paintingThread) {
    val picture = paintCard(SCALE, card)
    if (picture.size <= MAX_BYTES) picture else paintCard(SMALLER_SCALE, card)
}

private suspend fun paintCard(scale: Float, card: @Composable (ColorScheme, CoroutineScope) -> Unit): ByteArray {
    val wide = (tileSchemes.size * CARD_WIDTH * scale).toInt()
    val tall = (CARD_HEIGHT * scale).toInt()
    val actions = CoroutineScope(currentCoroutineContext() + Job())
    val still = StillDrawing()
    return ImageComposeScene(wide, tall, Density(scale)) {
        val ambient = remember { CardAmbient(still = still) }
        CompositionLocalProvider(*LocalCardAmbient providesWithMedia ambient) {
            Row {
                for (scheme in tileSchemes.values) {
                    Box(Modifier.width(CARD_WIDTH.dp).fillMaxHeight().background(scheme.surface)) {
                        Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(MARGIN.dp)) {
                            card(scheme, actions)
                        }
                    }
                }
            }
        }
    }.use { scene ->
        repeat(WARM_FRAMES) { scene.render(it * FRAME_NANOS).close() }
        scene.settledPng(still, WARM_FRAMES)
    }.also { actions.cancel() }
}
