package app.fresence.uikit

import androidx.compose.animation.Crossfade
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

val CopiedHold = 2.seconds

@Composable
fun CopySymbol(copied: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = LocalContentColor.current, contentDescription: String? = null) {
    Crossfade(copied, modifier, animationSpec = Motion.swapIn) { done ->
        Symbol(if (done) "check" else "content_copy", size = size, tint = tint, contentDescription = contentDescription)
    }
}

class Answer<T : Any>(private val hold: (T) -> Duration) {
    private var held by mutableStateOf<Held<T>?>(null)

    val value: T? get() = held?.value

    fun show(value: T) {
        held = Held(value)
    }

    fun clear() {
        held = null
    }

    @Composable
    fun Expires() {
        val shown = held ?: return
        LaunchedEffect(shown) {
            delay(hold(shown.value))
            if (held === shown) held = null
        }
    }
}

private class Held<T>(val value: T)

@Composable
fun <T : Any> rememberAnswer(hold: (T) -> Duration): Answer<T> = remember { Answer(hold) }.also { it.Expires() }
