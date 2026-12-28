package app.fresence.ui.editor.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.uikit.theme.Motion

@Stable
internal class SheetAsk(val choosing: AskChoosing, val back: State<Float>)

@Composable
internal fun rememberSheetAsk(work: EditorWork): SheetAsk {
    val standing = standsIn(work.frame.ask)
    val selection by rememberUpdatedState(work.selection)
    LaunchedEffect(standing) {
        if (!standing) return@LaunchedEffect
        selection.select(null)
        selection.closeGallery()
    }
    val choosing = remember { AskChoosing() }
    val back = choosing.cardBack()
    return remember { SheetAsk(choosing, back) }
}

@Composable
internal fun AskChoosing.cardBack(): State<Float> = animateFloatAsState(if (on) CARD_BACK else 1f, Motion.swapInOverlap, label = "card-back")

private const val CARD_BACK = 0.45f
