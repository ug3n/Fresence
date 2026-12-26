package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.AppModel
import app.fresence.model.ModelSource
import app.fresence.ui.platform.NotificationPrompt
import app.fresence.ui.rooms.RoomsState
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.awaitSteadyFrames
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val SETTLE_FRAMES = 20
private val SettleFrame = 32.milliseconds
private val SettleWithin = 3.seconds

internal fun friendIsThere(model: AppModel): Boolean {
    val mine = model.me?.account ?: return false
    return model.rooms.any { room -> !room.joining && !room.refused && room.members.any { it.account != mine && !it.gone } }
}

internal data class HomeStill(val bare: Boolean, val moving: Boolean, val covered: Boolean, val focused: Boolean, val requested: Boolean)

internal fun asksNotifications(friend: Boolean, home: HomeStill): Boolean =
    friend && home.bare && home.focused && !home.moving && !home.covered && !home.requested

@Composable
internal fun NotificationAsk(prompt: NotificationPrompt, agent: ModelSource, navigator: HomeNavigator, rooms: RoomsState, requested: Boolean) {
    val friend by remember(agent) { agent.model.map(::friendIsThere).distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    val overlay by rooms.overlayState.collectAsStateWithLifecycle()
    val layers = LocalPageBack.current.layers
    val bare by remember(navigator) { derivedStateOf { navigator.atBareHome } }
    val moving by remember(navigator) { derivedStateOf { navigator.pages.busy } }
    val layered by remember(layers) { derivedStateOf { layers?.any == true } }
    val still = HomeStill(bare, moving, layered || overlay.anyOpen, LocalWindowInfo.current.isWindowFocused, requested)
    val now = asksNotifications(friend, still)
    LaunchedEffect(prompt, now) {
        if (!now || !prompt.due) return@LaunchedEffect
        awaitSteadyFrames(SETTLE_FRAMES, SettleFrame, SettleWithin)
        prompt.ask()
    }
}
