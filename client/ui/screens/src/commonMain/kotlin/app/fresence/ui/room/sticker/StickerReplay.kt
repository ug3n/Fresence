package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.sticker.stickerArt
import app.fresence.ui.model.StickerUi
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.platform.mark
import app.fresence.uikit.LocalNow
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val ReplayedFor = 30.days

private fun StickerUi.replayedUntil(): Instant? = at?.takeIf { if (exchange == null) !mine else exchange.friend != null }?.plus(ReplayedFor)

private fun SeenMedia.firstOpening(sticker: StickerUi, now: Instant): Boolean =
    sticker.replayedUntil().let { it != null && it > now } && sticker.sticker.id.hex() !in expiries.value

/** An answered exchange this viewer has not opened yet keeps its covers on. */
@Composable
internal fun StickerUi.stillClosed(): Boolean {
    val seen = LocalSeenMedia.current
    if (exchange == null || seen == null) return false
    val now = LocalNow.current
    val expiries = seen.expiries.collectAsStateWithLifecycle()
    return remember(this, seen) {
        derivedStateOf { replayedUntil().let { it != null && it > now.value } && sticker.id.hex() !in expiries.value }
    }.value
}

@Stable
internal class StickerReplay(private val id: ByteString?, private val spec: FiniteAnimationSpec<Float>) {
    private val ink = Animatable(if (id == null) 1f else 0f)
    private val written get() = ink.value == 1f
    var hurried by mutableStateOf(false)
        private set

    fun drawn(note: ByteString): Float = if (note == id) ink.value else 1f

    suspend fun play() = coroutineScope {
        launch { ink.animateTo(1f, spec) }
        snapshotFlow { hurried || written }.first { it }
        if (!written) ink.animateTo(1f, Motion.swapInOverlap)
    }

    fun finish(): Boolean {
        if (hurried || written) return false
        hurried = true
        return true
    }
}

@Composable
internal fun rememberStickerReplay(sticker: StickerUi?, arrived: () -> Boolean): StickerReplay {
    val seen = LocalSeenMedia.current
    val now = LocalNow.current
    val here by rememberUpdatedState(arrived)
    val first = remember { sticker?.takeIf { seen?.firstOpening(it, now.value) == true } }
    val replay = remember {
        val spec = first?.let { opening ->
            if (opening.exchange != null) {
                Motion.handoff(Motion.RestFraction)
            } else {
                stickerArt(opening.sticker)?.let { Motion.constantPace<Float>(it.replay.millis) }
            }
        }
        StickerReplay(first?.sticker?.id.takeIf { spec != null }, spec ?: Motion.swapInOverlap)
    }
    LaunchedEffect(replay) {
        val until = first?.replayedUntil() ?: return@LaunchedEffect
        snapshotFlow { here() || replay.hurried }.first { it }
        launch { seen?.mark(mapOf(first.sticker.id.hex() to until), now.value) }
        replay.play()
    }
    return replay
}
