package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkFrames

// What the first launch brings in once. It outlives the home without rooms, so the page of the first room goes on from the same frame.
@Stable
internal class HomeArrival(plays: Boolean) {
    val entry = LaunchEntry(plays)
    val starter = if (plays) StarterArrival() else null
}

@Composable
internal fun rememberHomeArrival(ui: RoomsUiState, actions: RoomsActions, start: HomeStart?, samples: Int): HomeArrival {
    // Until the rooms are read no home is shown, so there is nothing to bring in yet.
    val arrival = remember(actions, ui.reading) { HomeArrival(plays = !ui.reading && ui.entry && ui.current == null) }
    val entry = arrival.entry
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val parts = if (samples == 0) 1 else LaunchEntry.OWN + 1 + samples
    val ready by rememberUpdatedState(ui.current != null || ui.own != null || start != null)
    LaunchedEffect(entry) {
        if (!entry.plays) return@LaunchedEffect
        actions.entryShown()
        entry.play(parts, effects) { ready }
    }
    LaunchedEffect(arrival) { arrival.starter?.play(entry::landed, effects) }
    MarkFrames(FrameAction.LAUNCH_ENTRY) { entry.moving }
    return arrival
}
