package app.fresence.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.uikit.theme.Motion
import kotlin.math.PI
import kotlin.math.sin

private const val PUSH_SLACK = 0.15f
private const val PUSH_THRESHOLD = 0.85f
private const val SHAKE_HZ = 14f
private const val DECK_SCALE = 0.9f
private const val DECK_STEP_SCALE = 0.05f
private const val DECK_SHADE = 0.3f
private const val DECK_STEP_SHADE = 0.12f
const val DECK_SHOWN_DEPTH = 2f
private const val DEPART_SCALE = 0.12f
private val PushOutPeek = 8.dp
private val DeckStep = 4.dp
private val ShakeReach = 3.dp

class Pushing(val edge: TileEdge, val pressure: Float, val threatened: Set<Int>)

class TilePush(val edge: TileEdge, val pressure: Float, val out: Boolean, val depth: Int = 0)

fun pushPressure(past: Float, step: Float): Float = ((past / step - PUSH_SLACK) / (PUSH_THRESHOLD - PUSH_SLACK)).coerceIn(0f, 1f)

val TileEdge.outward: Int get() = if (this == TileEdge.RIGHT || this == TileEdge.BOTTOM) 1 else -1

fun Place.atWall(edge: TileEdge, kind: GridKind): Place = when (edge) {
    TileEdge.RIGHT -> copy(col = GRID_COLUMNS - cols)
    TileEdge.LEFT -> copy(col = 0)
    TileEdge.BOTTOM -> copy(row = kind.rows - rows)
    TileEdge.TOP -> copy(row = 0)
}

val TileEdge.direction: Offset get() = when (this) {
    TileEdge.RIGHT -> Offset(1f, 0f)
    TileEdge.LEFT -> Offset(-1f, 0f)
    TileEdge.BOTTOM -> Offset(0f, 1f)
    TileEdge.TOP -> Offset(0f, -1f)
}

class PushLook(
    val edge: TileEdge,
    private val peekOf: () -> Float,
    private val shakeOf: () -> Float,
    private val depthOf: () -> Float = { 0f },
    private val departedOf: () -> Float = { 0f },
) {
    val peek get() = peekOf()
    val shake get() = shakeOf()
    val depth get() = depthOf()
    val departed get() = departedOf()
}

@Composable
fun rememberPushLook(push: TilePush?, returning: Any?, returningFrom: TileEdge? = null): PushLook {
    val lastEdge = remember { arrayOf(returningFrom ?: TileEdge.RIGHT) }
    push?.let { lastEdge[0] = it.edge }
    val out = push?.out == true
    val risen = remember(returning) { Animatable(if (returningFrom != null) 1f else 0f) }
    LaunchedEffect(returning, out) { risen.animateTo(if (out) 1f else 0f, Motion.panel(Motion.RestFraction)) }
    val pressure = push?.takeIf { !it.out }?.pressure ?: 0f
    val shaking = pressure > 0f
    val clockMs by produceState(0L, shaking) { if (shaking) while (true) withFrameMillis { value = it } }
    val depth by animateFloatAsState(push?.depth?.toFloat()?.coerceAtMost(DECK_SHOWN_DEPTH) ?: 0f, Motion.panel(Motion.RestFraction))
    return PushLook(
        lastEdge[0],
        peekOf = { risen.value },
        shakeOf = { if (shaking) pressure * sin(clockMs / 1000f * 2f * PI.toFloat() * SHAKE_HZ) else 0f },
        depthOf = { depth },
    )
}

private val TileEdge.wallSide: TransformOrigin get() = when (this) {
    TileEdge.RIGHT -> TransformOrigin(1f, 0.5f)
    TileEdge.LEFT -> TransformOrigin(0f, 0.5f)
    TileEdge.BOTTOM -> TransformOrigin(0.5f, 1f)
    TileEdge.TOP -> TransformOrigin(0.5f, 0f)
}

fun Modifier.pushMotion(look: PushLook, scrim: Color): Modifier = graphicsLayer {
    val sunk = look.peek * (1f - look.departed)
    val scale = lerp(1f, DECK_SCALE, look.peek) - DECK_STEP_SCALE * look.depth - DEPART_SCALE * look.departed
    val shift = look.edge.direction * ((PushOutPeek.toPx() + DeckStep.toPx() * look.depth) * sunk + ShakeReach.toPx() * look.shake)
    translationX = shift.x
    translationY = shift.y
    scaleX = scale
    scaleY = scale
    transformOrigin = look.edge.wallSide
    alpha = 1f - look.departed
    if (look.peek > 0f) compositingStrategy = CompositingStrategy.Offscreen
}.drawWithContent {
    drawContent()
    val shade = DECK_SHADE * look.peek + DECK_STEP_SHADE * look.depth
    if (shade > 0f) drawRect(scrim.copy(alpha = shade.coerceAtMost(1f)), blendMode = BlendMode.SrcAtop)
}
