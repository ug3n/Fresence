package app.fresence.ui.rooms

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import app.fresence.card.tile.kind
import app.fresence.model.AccountName
import app.fresence.model.PersonCardView
import app.fresence.model.SealedView
import app.fresence.ui.model.MemberPresence
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_unnamed
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun SwappingCard(card: RoomCardUi, modifier: Modifier = Modifier, content: @Composable (RoomCardUi) -> Unit) {
    val unnamed = stringResource(Res.string.member_unnamed)
    val shown = remember(card, unnamed) { card.hiddenAsPerson(unnamed) }
    SwapContent(shown, { it is SealedUi }, modifier, CardShape, content)
}

private fun RoomCardUi.hiddenAsPerson(unnamed: String): RoomCardUi {
    val why = (this as? SealedUi)?.why as? SealedWhy.Hidden ?: return this
    val view = PersonCardView(AccountName(name ?: unnamed), SealedView(why.note, null), dnd = false, row = emptyList(), detail = emptyList())
    return PersonUi(account, me = false, card = view, presence = MemberPresence.Hidden, stale = null, example = example)
}

@Stable
private class SwapTurn<T>(val from: T, val startHeight: Int) {
    val fade = Animatable(0f)
    val size = Animatable(0f)
}

@Stable
private class SwapState<T>(var last: T) {
    var turn by mutableStateOf<SwapTurn<T>?>(null)
    var laidHeight = 0
}

@Composable
@Suppress("ktlint:compose:content-slot-reused")
internal fun <T> SwapContent(value: T, kindOf: (T) -> Any, modifier: Modifier = Modifier, shape: Shape = RectangleShape, content: @Composable (T) -> Unit) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val state = remember { SwapState(value) }
    val kind = kindOf(value)
    if (kindOf(state.last) != kind) state.turn = SwapTurn(state.last, state.laidHeight)
    state.last = value
    val turn = state.turn
    if (turn != null) {
        LaunchedEffect(turn) {
            coroutineScope {
                launch { turn.fade.animateTo(1f, effects) }
                launch { turn.size.animateTo(1f, Motion.page(SWAP_SIZE_THRESHOLD)) }
            }
            if (state.turn === turn) state.turn = null
        }
    }
    Layout(
        {
            if (turn != null) key(kindOf(turn.from)) { Box(Modifier.graphicsLayer { alpha = 1f - turn.fade.value }) { content(turn.from) } }
            key(kind) { Box(Modifier.graphicsLayer { alpha = turn?.fade?.value ?: 1f }) { content(value) } }
        },
        if (turn != null) modifier.clip(shape) else modifier,
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val target = placeables.last().height
        val height = turn?.let { target + ((it.startHeight - target) * (1f - it.size.value)).roundToInt() } ?: target
        state.laidHeight = height
        layout(placeables.maxOf { it.width }, height) { placeables.forEach { it.place(0, 0) } }
    }
}

private const val SWAP_SIZE_THRESHOLD = 0.001f
