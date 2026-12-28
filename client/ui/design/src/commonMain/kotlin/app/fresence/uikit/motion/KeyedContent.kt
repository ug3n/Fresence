package app.fresence.uikit.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.updateTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@Stable
class KeyedState<S> internal constructor(internal val key: Any?, first: S) {
    var value by mutableStateOf(first)
        internal set
}

// The contentKey of AnimatedContent rewrites its own list in every composition while a transition runs between two states of one key.
// A stopped screen gets no animation frames, so there that transition never ends and the main thread recomposes without end.
// Here a state of the same key starts no transition, the content on screen reads the new value.
@Composable
fun <S> KeyedContent(
    targetState: S,
    contentKey: (S) -> Any?,
    transitionSpec: AnimatedContentTransitionScope<KeyedState<S>>.() -> ContentTransform,
    label: String,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable AnimatedContentScope.(S) -> Unit,
) {
    val key = contentKey(targetState)
    val states = remember { HashMap<Any?, KeyedState<S>>() }
    val target = states.getOrPut(key) { KeyedState(key, targetState) }
    target.value = targetState
    val transition = updateTransition(target, label)
    if (transition.currentState == target) states.keys.retainAll { it == key }
    transition.AnimatedContent(modifier, transitionSpec, contentAlignment, contentKey = { it.key }) { shown -> content(shown.value) }
}
