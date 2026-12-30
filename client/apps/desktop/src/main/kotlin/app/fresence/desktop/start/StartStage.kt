package app.fresence.desktop.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import app.fresence.desktop.BrowserUriHandler
import app.fresence.desktop.DesktopCore
import app.fresence.desktop.LaunchReveal
import app.fresence.desktop.Zoomed
import app.fresence.ui.app.KeyringWaitScreen
import app.fresence.ui.app.NewerDataScreen
import app.fresence.ui.app.StartFailedScreen
import app.fresence.ui.platform.KeyringNotice
import app.fresence.ui.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

private val QUIET_START = 600.milliseconds

internal sealed interface StartStage {
    data object Quiet : StartStage

    data class Waiting(val notice: KeyringNotice?) : StartStage

    data object NewerData : StartStage

    data object Failed : StartStage

    data object Open : StartStage
}

internal fun DesktopCore.startStages(): Flow<StartStage> {
    val stalls = flow {
        emit(false)
        withTimeoutOrNull(QUIET_START) { keyringNotice.first { it != null } }
        emit(true)
    }
    return combine(client, newerData, keyringNotice, stalls, startFailed) { client, newer, notice, stalled, failed ->
        when {
            client != null -> StartStage.Open
            newer -> StartStage.NewerData
            failed -> StartStage.Failed
            stalled -> StartStage.Waiting(notice)
            else -> StartStage.Quiet
        }
    }
}

@Composable
internal fun StartReveal(
    core: DesktopCore,
    platform: Platform,
    actions: CoroutineScope,
    showing: () -> Boolean,
    surface: Color,
    zoom: Float,
    content: @Composable () -> Unit,
) {
    val stage by remember(core) { core.startStages() }.collectAsState(if (core.client.value != null) StartStage.Open else StartStage.Quiet)
    LaunchReveal(showing, ready = stage != StartStage.Quiet, surface) {
        Zoomed(zoom) {
            content()
            if (stage == StartStage.NewerData) {
                CompositionLocalProvider(LocalUriHandler provides BrowserUriHandler) { NewerDataScreen(core.version, platform.dynamicColors, actions) }
            }
            val waiting = stage as? StartStage.Waiting
            KeyringWaitScreen(waiting != null, waiting?.notice, platform.dynamicColors, actions, failed = stage == StartStage.Failed) {
                StartFailedScreen(platform, core.version, core::retryStart, actions)
            }
        }
    }
}
