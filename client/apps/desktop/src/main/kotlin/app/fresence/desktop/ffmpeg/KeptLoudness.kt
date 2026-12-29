package app.fresence.desktop.ffmpeg

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.fresence.desktop.ProcessLog
import app.fresence.media.Loudness
import app.fresence.model.Agent
import app.fresence.uikit.attempt
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.local.v1.Config
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlin.time.Duration.Companion.milliseconds

// A drag changes the level every frame; the config is written once it rests.
private val Settled = 300.milliseconds

internal fun Config.loudness() = Loudness(adjustable = true, muted = clip_muted, level = clip_volume ?: 1f)

@Composable
internal fun keptLoudness(agent: Agent): Loudness {
    val loudness = remember(agent) { agent.model.value.config.loudness() }
    LaunchedEffect(agent, loudness) { keep(loudness, agent) }
    return loudness
}

@OptIn(FlowPreview::class)
internal suspend fun keep(loudness: Loudness, agent: Agent) {
    snapshotFlow { loudness.muted to loudness.level }.debounce(Settled).collect { (muted, level) ->
        val config = agent.model.value.config
        if (config.clip_muted == muted && (config.clip_volume ?: 1f) == level) return@collect
        attempt { agent.editConfig { it.copy(clip_muted = muted, clip_volume = level) } }
            .onFailure { ProcessLog.warn("desktop_clip_volume_not_kept", cause = it) }
    }
}
