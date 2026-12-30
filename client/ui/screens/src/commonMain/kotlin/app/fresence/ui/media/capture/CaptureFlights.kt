package app.fresence.ui.media.capture

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.uikit.theme.Motion

internal const val CAPTURE_SHOT_TAG = "capture-shot"
internal const val CAPTURE_THROWN_TAG = "capture-thrown"
private const val LANDED_AT = 0.9f
private const val THROWN_FADES_FROM = 1.5f
private const val DRAWN_AT_REST = 2
private val ThrownEnd = 12.dp

@Stable
internal class HeldShot(item: StripItem, flies: Boolean, present: Boolean) {
    var item by mutableStateOf(item)
    var rank by mutableIntStateOf(0)
    var leaving by mutableStateOf(false)
    val fly = Animatable(if (flies) 0f else 1f)
    val presence = Animatable(if (present) 1f else 0f)

    val landed get() = fly.value > LANDED_AT
    val gone get() = leaving && presence.value == 0f
}

internal class HeldShots {
    private val seen = mutableSetOf<Any>()
    private var held: List<HeldShot>? = null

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
        return HeldShot(item, flies = taken, present = first || taken)
    }
}

@Composable
internal fun rememberHeldShots(items: List<StripItem>): List<HeldShot> {
    val shots = remember { HeldShots() }
    val held = remember(items) { shots.follow(items) }
    held.forEach { shot ->
        key(shot) {
            val presence = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            LaunchedEffect(shot) { shot.fly.animateTo(1f, Motion.panel(Motion.RestFraction)) }
            LaunchedEffect(shot, shot.leaving) { shot.presence.animateTo(if (shot.leaving) 0f else 1f, presence) }
        }
    }
    return held
}

@Composable
internal fun FlyingShots(scene: CaptureScene, held: List<HeldShot>, chosen: StripItem?, online: Boolean, picture: @Composable (StripItem, Modifier) -> Unit) {
    val looking = scene.looking
    held.asReversed().forEach { shot ->
        key(shot) {
            val picked by shownWhen(!looking || shot.item.id == chosen?.id)
            val drawn = { if (shot.rank < DRAWN_AT_REST || shot.leaving || looking || scene.phase.list > 0f) 1f else 0f }
            // The edit tile draws this picture itself while it widens.
            val here = { if (scene.phase.editStarted) 0f else scene.phase.controls }
            Shown({ drawn() * picked * shot.presence.value * here() }, Modifier.fillMaxSize()) {
                val box = {
                    val rest = lerp(scene.geometry.sent, scene.geometry.frame, scene.phase.list)
                    lerp(scene.geometry.frame, rest, shot.fly.value)
                }
                Box(Modifier.matchParentSize()) {
                    val tagged = if (shot.rank == 0 && !shot.leaving) Modifier.testTag(CAPTURE_SHOT_TAG) else Modifier
                    Box(Modifier.at(box).then(tagged).clip(RoundedCornerShape(TileCorner))) {
                        picture(shot.item, Modifier.fillMaxSize())
                        (shot.item as? StripItem.Shot)?.let { ShotTrouble(it.shot, online, shot.landed) }
                    }
                }
            }
        }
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
