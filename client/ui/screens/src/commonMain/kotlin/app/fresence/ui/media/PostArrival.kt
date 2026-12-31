package app.fresence.ui.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.clipFirstFrame
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.model.roomLabel
import app.fresence.ui.room.FabOutboxMark
import app.fresence.ui.room.RingFront
import app.fresence.ui.room.UploadArcs
import app.fresence.ui.room.UploadRing
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.PictureInset
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import coil3.compose.AsyncImage
import fresence.media.v1.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

const val ARRIVAL_PILL_TAG = "arrival_pill"
const val ARRIVAL_FAB_TAG = "arrival_fab"
private const val PILL_MS = 2_400L
private const val PILL_FROM_SCALE = 0.92f
private const val PILL_TO_SCALE = 0.9f
private const val LEAVE_TO_SCALE = 0.8f
private const val NOTICE_AFTER_MS = 500L
private val PillSink = 8.dp
private val PillAbove = 64.dp
private val PillRise = 10.dp

enum class ArrivalStage {
    UPLOADING,
    BEHIND_STEP,
    LANDED,
    LEAVING,
    ;

    val shown: Boolean get() = this == LANDED || this == LEAVING
}

@Composable
internal fun OutboxRingMark(state: OutboxUiState, ring: UploadRing, handedOver: Boolean, modifier: Modifier = Modifier) = FabOutboxMark(
    state.ringUp && !handedOver,
    state.sendingProgress,
    state.held,
    modifier,
    state.ringUploads,
    ring,
    state.ringSend,
    state.ringParts,
)

@Composable
internal fun PostMediaFile(post: PostState, row: PostRow) {
    DisposableEffect(post, row.media) {
        val key = "post-view-${row.media.bytes.hex()}"
        post.files.show(key, setOf(row.media))
        onDispose { post.files.hide(key) }
    }
}

@Composable
private fun SentPicture(sent: MediaEvent.Sent, cover: ImageBitmap?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (sent.media.kind == Kind.KIND_CLIP) {
            val decoder = cardAmbient().decoder
            val frame by produceState(cover, sent.media.file, cover) { value = cover ?: clipFirstFrame(sent.media.file.path, decoder = decoder) }
            frame?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: Symbol("videocam", tint = colors.onSurfaceVariant)
        } else {
            AsyncImage(sent.media.file.path, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

// The full ring takes over from the outbox progress ring at the same size and stroke. A picture that flew in from the
// send step is already in place and does not pop. Once checked it leaves the button, whose glyph is then the check.
@Composable
fun ArrivalFab(
    sent: MediaEvent.Sent,
    landed: Boolean,
    leaving: Boolean,
    modifier: Modifier = Modifier,
    flown: Boolean = false,
    cover: ImageBitmap? = sent.cover,
    uploaded: () -> Float = { 1f },
    arcs: Int = 1,
    checked: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val revealed = key(sent) { lastWhile(checked, checked) }
    val picture by animateFloatAsState(if (revealed) 0f else 1f, Motion.swapIn)
    val pop = rememberSettle(if (flown) 1f else 0f, Motion.bouncyPart())
    LaunchedEffect(sent) { pop.settle(1f) }
    val shown by animateFloatAsState(if (leaving) 0f else 1f, Motion.arrivalLeave)
    val sweep = remember(landed) { Animatable(if (landed) uploaded() else 1f) }
    LaunchedEffect(sweep) { sweep.animateTo(1f, Motion.arrivalSweep) }
    val parts = remember(landed) { arcs.toFloat() }
    val front = remember(landed) { RingFront() }
    Box(modifier.testTag(ARRIVAL_FAB_TAG), contentAlignment = Alignment.Center) {
        if (landed) {
            UploadArcs({ sweep.value }, { parts }, { front }, Color.Transparent, Modifier.graphicsLayer { alpha = shown })
        }
        SentPicture(
            sent,
            cover,
            Modifier
                .size(ClipFabSize - PictureInset * 2)
                .graphicsLayer {
                    val scale = pop.value * (LEAVE_TO_SCALE + (1 - LEAVE_TO_SCALE) * shown)
                    scaleX = scale
                    scaleY = scale
                    alpha = shown * picture
                }
                .clip(CircleShape),
        )
    }
}

@Composable
internal fun BoxScope.PostArrival(
    sent: MediaEvent.Sent,
    fab: () -> Rect?,
    stage: ArrivalStage,
    menuOpen: Boolean,
    onStage: (ArrivalStage) -> Unit,
    onFinish: () -> Unit,
) {
    val density = LocalDensity.current
    var root by remember { mutableStateOf<Rect?>(null) }
    val next by rememberUpdatedState(onStage)
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(stage) {
        if (stage != ArrivalStage.LANDED) return@LaunchedEffect
        delay(PILL_MS)
        next(ArrivalStage.LEAVING)
    }
    val leave by animateFloatAsState(if (stage == ArrivalStage.LEAVING) 1f else 0f, Motion.arrivalLeave)
    val covered by animateFloatAsState(if (menuOpen) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    LaunchedEffect(stage) {
        if (stage != ArrivalStage.LEAVING) return@LaunchedEffect
        snapshotFlow { leave }.first { it >= 1f }
        finish()
    }
    if (!stage.shown || sent.rooms.isEmpty()) return
    val rise = rememberSettle(0f, Motion.noticeRise)
    LaunchedEffect(sent) {
        delay(NOTICE_AFTER_MS)
        rise.settle(1f)
    }
    Box(Modifier.matchParentSize().onGloballyPositioned { root = it.boundsInRoot() })
    val gone by remember { derivedStateOf { leave >= 1f || covered >= 1f } }
    if (gone) return
    val origin = root ?: return
    val ring = fab() ?: return
    val colors = MaterialTheme.colorScheme
    val pillTop = ring.top - origin.top - with(density) { PillAbove.toPx() }
    Box(Modifier.fillMaxWidth().offset { IntOffset(0, pillTop.roundToInt()) }, contentAlignment = Alignment.Center) {
        Surface(
            shape = CircleShape,
            color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface,
            modifier = Modifier.testTag(ARRIVAL_PILL_TAG).padding(horizontal = 16.dp).graphicsLayer {
                alpha = rise.value.coerceIn(0f, 1f) * (1f - leave) * (1f - covered)
                translationY = (1 - rise.value) * PillRise.toPx() + leave * PillSink.toPx()
                val scale = (PILL_FROM_SCALE + (1 - PILL_FROM_SCALE) * rise.value) * (1 - (1 - PILL_TO_SCALE) * leave)
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.5f, 1f)
            },
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Symbol("notifications_active", size = 18.dp)
                Text(sent.rooms.map { roomLabel(it.name) }.joinToString(), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
