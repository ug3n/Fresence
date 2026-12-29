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

private fun StickerUi.replayedUntil(): Instant? {
    val opens = if (exchange == null) !mine else exchange.sender != null && exchange.friend != null
    return if (opens) at?.plus(ReplayedFor) else null
}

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

private class Opening(val id: ByteString, val until: Instant, private val spec: FiniteAnimationSpec<Float>) {
    private val ink = Animatable(0f)
    val drawn: Float get() = ink.value
    val written get() = drawn == 1f
    var hurried by mutableStateOf(false)

    suspend fun play() = coroutineScope {
        launch { ink.animateTo(1f, spec) }
        snapshotFlow { hurried || written }.first { it }
        if (!written) ink.animateTo(1f, Motion.swapInOverlap)
    }
}

private fun StickerUi.opening(): Opening? {
    val until = replayedUntil() ?: return null
    val spec = if (exchange != null) {
        Motion.handoff(Motion.RestFraction)
    } else {
        stickerArt(sticker)?.let { Motion.constantPace<Float>(it.replay.millis) }
    }
    return Opening(sticker.id, until, spec ?: Motion.swapInOverlap)
}

@Stable
internal class StickerReplay(first: StickerUi?) {
    private var current by mutableStateOf(first?.opening())

    fun drawn(note: ByteString): Float = current?.takeIf { it.id == note }?.drawn ?: 1f

    fun finish(): Boolean {
        val opening = current?.takeUnless { it.hurried || it.written } ?: return false
        opening.hurried = true
        return true
    }

    suspend fun play(front: () -> StickerUi?, arrived: () -> Boolean, onOpened: suspend (id: ByteString, until: Instant) -> Unit) = coroutineScope {
        suspend fun play(opening: Opening) {
            snapshotFlow { arrived() || opening.hurried }.first { it }
            launch { onOpened(opening.id, opening.until) }
            opening.play()
        }
        val played = hashSetOf<ByteString>()
        current?.let {
            played += it.id
            play(it)
        }
        snapshotFlow { front()?.takeIf { it.exchange != null } }.collect { exchange ->
            val opening = exchange?.opening()?.takeIf { played.add(it.id) } ?: return@collect
            current = opening
            play(opening)
        }
    }
}

@Composable
internal fun rememberStickerReplay(start: StickerUi?, front: StickerUi?, arrived: () -> Boolean): StickerReplay {
    val seen = LocalSeenMedia.current
    val now = LocalNow.current
    val here by rememberUpdatedState(arrived)
    val inFront by rememberUpdatedState(front)
    fun StickerUi.unopened() = takeIf { seen?.firstOpening(it, now.value) == true }
    val replay = remember { StickerReplay(start?.unopened()) }
    LaunchedEffect(replay) {
        replay.play({ inFront?.unopened() }, { here() }) { id, until -> seen?.mark(mapOf(id.hex() to until), now.value) }
    }
    return replay
}
