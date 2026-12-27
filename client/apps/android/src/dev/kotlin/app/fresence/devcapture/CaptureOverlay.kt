package app.fresence.devcapture

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.DurationUnit

private val PILL_RADIUS = 32.dp
private val THUMB_WIDTH = 22.dp
private val THUMB_HEIGHT = 40.dp
private val THUMB_STRIDE = 18.dp
private val THUMB_FRAME = 3.dp

internal class OverlayState(val thumbnails: List<Thumbnail>, val sending: Boolean, val failed: Boolean)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CaptureOverlay(state: OverlayState, onSend: () -> Unit, onDrop: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    val shown = remember { mutableStateOf(state) }
    if (state.thumbnails.isNotEmpty()) shown.value = state
    val enter = slideInVertically(motion.defaultSpatialSpec()) { it } + fadeIn(motion.defaultEffectsSpec())
    val exit = slideOutVertically(motion.defaultSpatialSpec()) { it } + fadeOut(motion.defaultEffectsSpec())
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            state.thumbnails.isNotEmpty(),
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            enter = enter,
            exit = exit,
        ) { BatchPill(shown.value, onSend, onDrop) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BatchPill(state: OverlayState, onSend: () -> Unit, onDrop: () -> Unit) {
    val count = state.thumbnails.size
    val label = when {
        state.failed -> "Not sent"
        count == 1 -> "1 capture"
        else -> "$count captures"
    }
    Surface(
        shape = RoundedCornerShape(PILL_RADIUS),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnails(state.thumbnails)
            Box(Modifier.weight(1f).padding(start = 4.dp)) {
                Crossfade(label, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { text ->
                    Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                }
            }
            Button(
                onClick = onSend,
                enabled = !state.sending,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.heightIn(min = 40.dp),
                contentPadding = ButtonDefaults.contentPaddingFor(40.dp),
            ) {
                Text(
                    when {
                        state.sending -> "Sending"
                        state.failed -> "Retry"
                        else -> "Send to PC"
                    },
                    softWrap = false,
                )
            }
            Spacer(Modifier.width(2.dp))
            Pressable(onClick = onDrop, enabled = !state.sending, modifier = Modifier.size(44.dp).clip(CircleShape), onClickLabel = "Drop captures") {
                Symbol("close", Modifier.align(Alignment.Center), size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Thumbnails(thumbnails: List<Thumbnail>) {
    val frame = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(Modifier.size(width = THUMB_WIDTH + THUMB_STRIDE * (thumbnails.size - 1) + THUMB_FRAME * 2, height = THUMB_HEIGHT)) {
        thumbnails.forEachIndexed { index, thumbnail ->
            Box(
                Modifier.offset { IntOffset((THUMB_STRIDE * index).roundToPx(), 0) }
                    .background(frame, RoundedCornerShape(THUMB_FRAME + 4.dp))
                    .padding(start = if (index == 0) 0.dp else THUMB_FRAME),
            ) {
                val shape = RoundedCornerShape(5.dp)
                val modifier = Modifier.size(width = THUMB_WIDTH, height = THUMB_HEIGHT).clip(shape)
                Box(modifier) {
                    if (thumbnail.still == null) {
                        Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainer))
                    } else {
                        Image(thumbnail.still, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    }
                    thumbnail.video?.let { VideoBadge(it) }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.VideoBadge(length: Duration) {
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)
    Column(Modifier.matchParentSize().background(scrim), Arrangement.Center, Alignment.CenterHorizontally) {
        Symbol("videocam", size = 14.dp, tint = Color.White, contentDescription = "Video")
        Text("${length.toDouble(DurationUnit.SECONDS).roundToInt()}s", color = Color.White, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1)
    }
}
