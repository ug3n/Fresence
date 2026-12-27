package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import app.fresence.uikit.FrameAction
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val INVITE_STEP = 0.001f

// What the first launch brings in once. It outlives the home without rooms, so the page of the first room goes on from the same frame.
@Stable
internal class HomeArrival(plays: Boolean, invitePending: Boolean) {
    val entry = LaunchEntry(plays)
    val starter = if (plays) StarterArrival() else null
    val invite = InviteArrival(invitePending)
}

@Stable
internal class InviteArrival(pending: Boolean) {
    private val progress = Animatable(if (pending) 0f else 1f)
    private var spec by mutableStateOf<FiniteAnimationSpec<Float>?>(null)
    var pending by mutableStateOf(pending)
        private set

    fun start(spec: FiniteAnimationSpec<Float>) {
        if (this.spec == null) this.spec = spec
    }

    suspend fun play() {
        progress.animateTo(1f, snapshotFlow { spec }.filterNotNull().first())
        pending = false
    }

    fun rising(): Modifier = Modifier.graphicsLayer { translationY = (1f - progress.value) * size.height }

    fun unfolding(): Modifier = Modifier.graphicsLayer {
        alpha = progress.value
        clip = progress.value < 1f
    }.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, (placeable.height * progress.value).roundToInt()) { placeable.place(0, 0) }
    }
}

@Composable
internal fun rememberHomeArrival(ui: RoomsUiState, actions: RoomsActions, start: HomeStart?, samples: Int, accountReady: Boolean): HomeArrival {
    val arrival = remember(actions) { HomeArrival(plays = ui.entry && ui.current == null, invitePending = !accountReady) }
    val entry = arrival.entry
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val parts = if (samples == 0) 1 else LaunchEntry.OWN + 1 + samples
    val ready by rememberUpdatedState(ui.current != null || ui.own != null || start != null)
    LaunchedEffect(entry) {
        if (!entry.plays) return@LaunchedEffect
        actions.entryShown()
        entry.play(parts, effects) { ready }
    }
    LaunchedEffect(arrival) {
        launch { arrival.invite.play() }
        arrival.starter?.play(entry::landed, effects)
    }
    MarkFrames(FrameAction.LAUNCH_ENTRY) { entry.moving }
    return arrival
}

@Composable
internal fun ArrivingDock(shown: Boolean, arrival: InviteArrival, enter: EnterTransition, exit: ExitTransition, content: @Composable () -> Unit) =
    Arriving(shown, arrival, Motion.dockRise, enter, exit, arrival.rising(), content)

@Composable
internal fun ArrivingInvite(shown: Boolean, arrival: InviteArrival, enter: EnterTransition, exit: ExitTransition, content: @Composable () -> Unit) =
    Arriving(shown, arrival, Motion.page(INVITE_STEP), enter, exit, arrival.unfolding(), content)

@Composable
private fun Arriving(
    shown: Boolean,
    arrival: InviteArrival,
    spec: FiniteAnimationSpec<Float>,
    enter: EnterTransition,
    exit: ExitTransition,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val visible = remember { MutableTransitionState(shown) }
    visible.targetState = shown
    LaunchedEffect(shown) { if (shown) arrival.start(spec) }
    AnimatedVisibility(visible, enter = if (arrival.pending) EnterTransition.None else enter, exit = exit) { Box(modifier) { content() } }
}
