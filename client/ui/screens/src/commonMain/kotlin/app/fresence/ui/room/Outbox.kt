package app.fresence.ui.room

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.model.UploadId
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion

internal val FabRingSize = ClipFabSize + 8.dp
internal val FabRingStroke = 3.dp
private val FabBadgeSize = 22.dp
private val FabBadgeGlyph = 15.dp
private const val FAB_RING_TRACK_ALPHA = 0.18f

internal class UploadRing {
    private var upload: UploadId? = null
    private var send: Any? = null
    private var line by mutableStateOf(AnimationState(0f))
    private var aim = 0f
    private var moving = false

    // A clip's line starts before it has an upload: `of` names the line, `id` the upload that takes it over.
    suspend fun follow(id: UploadId?, sent: Float, of: Any? = id) {
        if (of != send) {
            send = of
            line = AnimationState(0f)
            aim = 0f
            moving = false
        }
        upload = id
        aim = maxOf(aim, sent)
        // A retarget keeps the clock of the move it cuts, or every update costs a standing frame.
        val cutsAMove = moving
        moving = true
        line.animateTo(aim, Motion.uploadFollow, sequentialAnimation = cutsAMove)
        moving = false
    }

    fun uploadsAs(id: UploadId, of: Any) {
        if (of == send) upload = id
    }

    fun rest() {
        moving = false
    }

    fun drawn(): Float = line.value

    fun takeOver(id: UploadId, fallback: Float): Float = if (id == upload) drawn() else fallback
}

@Composable
internal fun FabOutboxMark(
    sending: Boolean,
    sendingProgress: Float,
    waiting: Boolean,
    modifier: Modifier = Modifier,
    upload: UploadId? = null,
    ring: UploadRing = remember { UploadRing() },
    send: Any? = upload,
) {
    LaunchedEffect(ring, sending, send, upload, sendingProgress) { if (sending) ring.follow(upload, sendingProgress, send) else ring.rest() }
    DisposableEffect(ring) { onDispose(ring::rest) }
    val colors = MaterialTheme.colorScheme
    val enter = fadeIn(Motion.swapIn)
    val exit = fadeOut(Motion.swapOut)
    Box(modifier) {
        // A fading layer is clipped to its own node, so the ring's node has the ring's size, not the button's.
        AnimatedVisibility(sending, Modifier.align(Alignment.Center).requiredSize(FabRingSize), enter, exit) {
            CircularProgressIndicator(
                progress = ring::drawn,
                modifier = Modifier.fillMaxSize(),
                color = colors.primary,
                trackColor = colors.primary.copy(alpha = FAB_RING_TRACK_ALPHA),
                strokeWidth = FabRingStroke,
            )
        }
        AnimatedVisibility(waiting && !sending, Modifier.align(Alignment.TopEnd), enter, exit) {
            Box(Modifier.size(FabBadgeSize).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                Symbol("schedule", size = FabBadgeGlyph, tint = colors.onSurfaceVariant)
            }
        }
    }
}
