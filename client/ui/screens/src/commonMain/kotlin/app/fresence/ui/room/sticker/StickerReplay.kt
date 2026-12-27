package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.fresence.card.sticker.InkReplay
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

private fun StickerUi.replayedUntil(): Instant? = at?.takeUnless { mine }?.plus(ReplayedFor)

private fun SeenMedia.firstOpening(sticker: StickerUi, now: Instant): Boolean =
    sticker.replayedUntil().let { it != null && it > now } && sticker.sticker.id.hex() !in expiries.value

@Stable
internal class StickerReplay(private val id: ByteString?, private val millis: Int) {
    private val ink = Animatable(if (id == null) 1f else 0f)
    private val written get() = ink.value == 1f
    var hurried by mutableStateOf(false)
        private set

    fun drawn(note: ByteString): Float = if (note == id) ink.value else 1f

    suspend fun play() = coroutineScope {
        launch { ink.animateTo(1f, Motion.constantPace(millis)) }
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
        val art = first?.let { stickerArt(it.sticker) }
        StickerReplay(first?.sticker?.id.takeIf { art != null }, art?.let { InkReplay(it.marks).millis } ?: 0)
    }
    LaunchedEffect(replay) {
        val until = first?.replayedUntil() ?: return@LaunchedEffect
        snapshotFlow { here() || replay.hurried }.first { it }
        launch { seen?.mark(mapOf(first.sticker.id.hex() to until), now.value) }
        replay.play()
    }
    return replay
}
