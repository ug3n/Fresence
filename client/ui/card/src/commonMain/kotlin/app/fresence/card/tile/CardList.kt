package app.fresence.card.tile

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow

class CardList internal constructor(private val state: ScrollState) {
    internal var viewport: LayoutCoordinates? = null

    val viewportTop: Float? get() = viewport?.takeIf { it.isAttached }?.positionInWindow()?.y

    val offset: Int get() = state.value

    suspend fun scrollBy(px: Float, spec: AnimationSpec<Float>) {
        state.animateScrollBy(px, spec)
    }

    suspend fun scrollBackTo(offset: Int, spec: AnimationSpec<Float>) {
        if (offset < state.value) state.animateScrollBy((offset - state.value).toFloat(), spec)
    }
}

@Composable
fun Modifier.cardList(scroll: ScrollState, shown: Boolean = true): Modifier {
    val ambient = cardAmbient()
    val list = remember(scroll) { CardList(scroll) }
    if (shown) {
        DisposableEffect(ambient, list) {
            ambient.list = list
            onDispose { if (ambient.list === list) ambient.list = null }
        }
    }
    return onPlaced { list.viewport = it }
}
