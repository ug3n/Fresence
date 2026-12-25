package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.room.HoldMenu

@Composable
internal fun rememberSampleTouch(state: RoomsState): SampleTouch {
    val overlay = state.overlayState.collectAsStateWithLifecycle()
    val hold = remember { HoldMenu() }
    return SampleTouch(state, hold, state.media) { overlay.value }
}
