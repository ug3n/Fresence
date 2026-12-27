package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.State as ComposeState

private const val THUMBNAILS_PER_FRAME = 2

/** Thumbnails of the pane that opens with the page wait for the card, then draw a few per frame; once all have drawn, new ones draw at once. */
@Stable
internal class ThumbnailQueue {
    private var taken = 0
    private var drawn by mutableIntStateOf(0)

    fun turn(): Int = taken++

    fun reached(turn: Int): Boolean = turn < drawn

    suspend fun drawAfter(card: ComposeState<Boolean>) {
        snapshotFlow { card.value }.first { it }
        while (drawn < taken) {
            awaitDrawn()
            drawn += THUMBNAILS_PER_FRAME
        }
        drawn = Int.MAX_VALUE
    }
}

@Composable
internal fun rememberThumbnailQueue(card: ComposeState<Boolean>, shown: Any): ThumbnailQueue {
    val queue = remember(shown) { ThumbnailQueue() }
    LaunchedEffect(queue, card) { queue.drawAfter(card) }
    return queue
}

@Composable
internal fun Modifier.fadesIn(arrives: Boolean): Modifier {
    val arrival = remember { Animatable(if (arrives) 0f else 1f) }
    val arrive = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    if (arrives) LaunchedEffect(arrival) { arrival.animateTo(1f, arrive) }
    return if (arrives) graphicsLayer { alpha = arrival.value } else this
}
