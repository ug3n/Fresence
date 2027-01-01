package app.fresence.ui.media.capture

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.VideoPalette
import app.fresence.uikit.time.agoText
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal const val CAPTURE_SHOT_TAG = "capture-shot"
internal const val CAPTURE_THROWN_TAG = "capture-thrown"
private const val POP_FROM = 0.72f
private const val POP_OPAQUE_BY = 3f
private const val SHOT_DIM = 0.4f
private const val SHOT_DIM_MS = 110
private const val THROWN_FADES_FROM = 1.5f
private const val DRAWN_AT_REST = 2
private val LongestPictureHold = 500.milliseconds
private val ThrownEnd = 12.dp
private val AgeInset = 14.dp
private val AgeShadeHeight = 72.dp
private val ageShade = VideoPalette.CameraBackdrop.copy(alpha = 0.5f)

@Stable
internal class HeldShot(item: StripItem, pops: Boolean, present: Boolean) {
    var item by mutableStateOf(item)
    var rank by mutableIntStateOf(0)
    var leaving by mutableStateOf(false)
    val pop = Animatable(if (pops) 0f else 1f)
    val presence = Animatable(if (present) 1f else 0f)
    val cover = Animatable(1f)
    var stacked by mutableStateOf(false)

    val gone get() = leaving && presence.value == 0f && !stacked
}

internal class HeldShots {
    private val seen = mutableSetOf<Any>()
    private var held: List<HeldShot>? = null
    val dim = Animatable(0f)

    fun follow(items: List<StripItem>): List<HeldShot> {
        val before = held.orEmpty().filterNot { it.gone }
        val known = before.associateBy { it.item.id }
        val present = items.mapIndexed { rank, item ->
            (known[item.id] ?: arrived(item)).also {
                it.item = item
                it.rank = rank
                it.leaving = false
            }
        }
        val now = present.toMutableList()
        before.filter { it !in present }.forEach {
            it.leaving = true
            now.add(it.rank.coerceAtMost(now.size), it)
        }
        items.mapTo(seen) { it.id }
        held = now
        return now
    }

    private fun arrived(item: StripItem): HeldShot {
        val first = held == null
        val taken = !first && item.id !in seen && item is StripItem.Shot && item.shot.ofThisVisit
        return HeldShot(item, pops = taken, present = first || taken)
    }
}

@Composable
internal fun rememberHeldShots(shots: HeldShots, items: List<StripItem>): List<HeldShot> {
    val held = remember(items) { shots.follow(items) }
    held.forEach { shot ->
        key(shot) {
            val presence = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            LaunchedEffect(shot) {
                if (shot.pop.value == 0f) {
                    launch {
                        shots.dim.snapTo(SHOT_DIM)
                        shots.dim.animateTo(0f, Motion.constantPace(SHOT_DIM_MS))
                    }
                }
                shot.pop.animateTo(1f, Motion.panel(Motion.RestFraction))
            }
            LaunchedEffect(shot, shot.leaving) { shot.presence.animateTo(if (shot.leaving) 0f else 1f, presence) }
        }
    }
    val standing by remember(held) { derivedStateOf { held.filterNot { it.gone } } }
    return standing
}

private val HeldShot.popAlpha get() = (pop.value * POP_OPAQUE_BY).coerceIn(0f, 1f)

private fun Modifier.popped(shot: HeldShot) = graphicsLayer {
    scaleX = POP_FROM + (1f - POP_FROM) * shot.pop.value
    scaleY = scaleX
    alpha = shot.popAlpha
}

// Outside the list a newer shot takes the ring over as it fades in, as it covers it once at rest.
private fun List<HeldShot>.ringAlpha(shot: HeldShot): Float {
    val covered = if (shot.stacked) 0f else maxOf { if (!it.leaving && it.rank < shot.rank) it.popAlpha * it.presence.value else 0f }
    return shot.popAlpha * (1f - covered)
}

private fun List<HeldShot>.popsAllAbove(shot: HeldShot) = all { it.leaving || it.rank >= shot.rank || it.pop.value < 1f }

// The chosen picture fades in over the one it replaces, which goes only once it is covered.
@Stable
internal class OpenedShots {
    private var stack by mutableStateOf(emptyList<HeldShot>())
    var next by mutableStateOf<HeldShot?>(null)

    fun depth(shot: HeldShot) = stack.indexOf(shot)

    val top get() = stack.lastOrNull()

    fun replaces(shot: HeldShot) = top.let { it != null && it !== shot }

    // A picture joins the stack still transparent; it is the only one there once it has faded in.
    fun shows(item: StripItem) = stack.singleOrNull()?.item?.id == item.id

    fun shown(shot: HeldShot, uncovered: () -> Boolean): Float = when {
        stack.isEmpty() -> if (shot.rank < DRAWN_AT_REST || shot.leaving || uncovered()) shot.presence.value else 0f
        shot !in stack -> 0f
        // A deleted picture with a replacement to come is covered by it, not faded out ahead of it.
        shot === stack.last() -> shot.cover.value * if (next == null || next === shot) shot.presence.value else 1f
        else -> shot.cover.value
    }

    suspend fun show(shot: HeldShot, fade: FiniteAnimationSpec<Float>) {
        if (shot !in stack) {
            shot.cover.snapTo(if (stack.isEmpty()) 1f else 0f)
            put(stack + shot)
        }
        coroutineScope {
            stack.drop(depth(shot) + 1).forEach { above -> launch { above.cover.animateTo(0f, fade) } }
            shot.cover.animateTo(1f, fade)
        }
        put(listOf(shot))
    }

    fun close() = put(emptyList())

    private fun put(shots: List<HeldShot>) {
        (stack - shots.toSet()).forEach { it.stacked = false }
        shots.forEach { it.stacked = true }
        stack = shots
    }
}

@Composable
private fun ShowChosen(opened: OpenedShots, scene: CaptureScene, chosen: HeldShot?) {
    val open by remember(scene.phase, scene.looking) { derivedStateOf { scene.looking || scene.phase.list > 0f } }
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val side = with(LocalDensity.current) { scene.geometry.card.width.roundToPx() }
    var ready by remember { mutableStateOf<HeldShot?>(null) }
    val decoding = chosen?.takeIf { scene.looking && it !== ready && opened.replaces(it) }?.let { scene.actions.decoding(it.item, side) }
    val due = if (decoding == null) chosen else opened.top
    val holding = rememberAnswer<HeldShot> { LongestPictureHold }
    SideEffect { opened.next = chosen }
    // A picture composed before it is decoded shows its small copy and pops sharp, so the one on screen stays meanwhile.
    LaunchedEffect(chosen) {
        ready = null
        if (chosen == null || decoding == null) return@LaunchedEffect
        holding.show(chosen)
        launch {
            decoding()
            holding.clear()
        }
        snapshotFlow { holding.value }.first { it == null }
        ready = chosen
    }
    LaunchedEffect(open, due) {
        when {
            !open -> opened.close()
            due != null -> opened.show(due, fade)
        }
    }
}

@Composable
internal fun FlyingShots(
    scene: CaptureScene,
    held: List<HeldShot>,
    chosen: StripItem?,
    online: Boolean,
    outline: ShotOutline,
    picture: ShotPictures,
    player: ShotPlayer,
) {
    ShowChosen(scene.opened, scene, held.firstOrNull { it.item.id == chosen?.id })
    held.asReversed().sortedBy(scene.opened::depth).forEach { shot ->
        key(shot) {
            // The edit tile draws this picture itself while it widens.
            val here = { if (scene.phase.editStarted) 0f else scene.phase.controls }
            val box = { lerp(scene.geometry.sent, scene.page.frame, scene.phase.list) }
            val phase by rememberUpdatedState(scene.phase)
            Shown({ scene.opened.shown(shot) { held.popsAllAbove(shot) } * here() }, Modifier.at(box)) {
                val whole = remember { WholeShot { phase.list } }
                val tagged = if (shot.rank == 0 && !shot.leaving) Modifier.testTag(CAPTURE_SHOT_TAG) else Modifier
                Box(Modifier.matchParentSize().popped(shot).then(tagged).cutTo(outline) { scene.phase.list }) {
                    WholeShotFace(whole) {
                        ShotFace(shot.item, picture, online, { outline.asTaken }, whole = whole, ringed = null)
                    }
                    Shown({ if (shot.stacked) scene.phase.page else 0f }, Modifier.matchParentSize()) {
                        player(shot.item, scene.looking && shot.item.id == chosen?.id, Modifier.wholeAt(whole))
                        ShotAge(shot.item.at)
                    }
                }
                // Outside the popped box: the ring stands on the tile's edge while the picture grows inside it.
                val item = shot.item
                if (item is StripItem.Shot) {
                    uploadProgress(item.shot, online, { outline.asTaken }) { leaving(scene.phase.list) * held.ringAlpha(shot) }
                }
            }
        }
    }
}

@Composable
private fun ShotAge(at: Instant) {
    Box(
        Modifier.fillMaxSize().drawBehind {
            val from = size.height - AgeShadeHeight.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, ageShade), from, size.height), Offset(0f, from))
        },
    ) {
        Text(
            agoText(at),
            Modifier.align(Alignment.BottomStart).padding(start = AgeInset, bottom = AgeInset),
            style = MaterialTheme.typography.labelLarge,
            color = VideoPalette.OnCamera,
            maxLines = 1,
        )
    }
}

internal fun Modifier.recordedTo(layer: GraphicsLayer) = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

@Composable
internal fun rememberThrow(thrown: Int): State<Float> {
    val thrownBeforeThisScreen = remember { thrown }
    val fly = remember { Animatable(1f) }
    LaunchedEffect(thrown) {
        if (thrown == thrownBeforeThisScreen) return@LaunchedEffect
        fly.snapTo(0f)
        fly.animateTo(1f, Motion.panel(Motion.RestFraction))
    }
    return fly.asState()
}

@Composable
internal fun ThrownShot(scene: CaptureScene, flight: () -> Float, picture: GraphicsLayer) {
    val fly = flight()
    Shown({ (1f - fly) * THROWN_FADES_FROM }, Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize()) {
            val box = { lerp(scene.geometry.frame, around(scene.geometry.left, ThrownEnd), fly) }
            Box(
                Modifier.at(box).testTag(CAPTURE_THROWN_TAG).clip(RoundedCornerShape(TileCorner)).drawBehind {
                    if (picture.size.width > 0) scale(size.width / picture.size.width, Offset.Zero) { drawLayer(picture) }
                },
            )
        }
    }
}
