package app.fresence.ui.room

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.protocol.Key
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.room.clip.ClipFabGlyph
import app.fresence.ui.room.clip.ClipFabLabel
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberFed
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val HINT_GLYPH_TAG = "room_pull_hint_glyph"
private val HintMaxWidth = 192.dp
private const val RollFrom = 0.1f
private const val RollTo = 0.7f
private const val FabRollFrom = 0.05f
private const val FabRollTo = 0.65f
private val RollDistance = 40.dp

private fun ramp(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)

private fun smooth(x: Float) = x * x * (3f - 2f * x)

@Composable
internal fun PullHint(swipe: RoomSwipe, side: Int, label: @Composable (Key) -> Unit, bottom: Dp, fab: Dp?) {
    val target = swipe.targetOn(side) ?: return
    if (side <= 0) {
        PullDownHint(swipe, target, label)
        return
    }
    val armed = rememberFed(swipe, side) { swipe.armedOn(side) }
    val morph = fab != null
    val scheme = MaterialTheme.colorScheme
    val rest = if (armed) scheme.primaryContainer else scheme.surfaceContainerHigh
    val roll = { smooth(ramp(swipe.fabRolled, FabRollFrom, FabRollTo)) }
    val rollPx = with(LocalDensity.current) { RollDistance.toPx() }
    Box(
        Modifier
            .layout { measurable, constraints ->
                val outer = swipe.outer?.takeIf { it.isAttached }
                val area = swipe.area?.takeIf { it.isAttached }
                val bounds = if (outer != null && area != null) outer.localBoundingBoxOf(area, clipBounds = false) else null
                val height = bounds?.let { (it.height - bottom.toPx()).coerceAtLeast(0f) }
                val placeable = measurable.measure(Constraints.fixed(bounds?.width?.roundToInt() ?: 0, height?.roundToInt() ?: 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    if (bounds != null && swipe.hints(side)) placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt())
                }
            }
            .graphicsLayer { alpha = 1f - swipe.dissolve.value }
            .clipToBounds(),
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .then(
                    if (fab != null) {
                        Modifier
                            .rideSeamFromFab(swipe, fab, bottom)
                            .morphFrom(fab, { swipe.fabWidth }) { swipe.fabRolled }
                            .graphicsLayer { alpha = if (swipe.landing) swipe.pill else 1f }
                    } else {
                        Modifier
                            .centerInGap(swipe, true, bottom)
                            .graphicsLayer { alpha = swipe.pill }
                    },
                )
                .clearAndSetSemantics { testTag = "room_pull_hint" }
                .widthIn(max = HintMaxWidth)
                .clip(CircleShape)
                .drawBehind { drawRect(if (morph && !armed) lerp(scheme.primaryContainer, rest, swipe.fabRolled) else rest) },
            contentAlignment = Alignment.Center,
        ) {
            if (morph) {
                Row(
                    Modifier.matchParentSize().wrapContentWidth(unbounded = true)
                        .padding(start = if (swipe.fabLabeled) 16.dp else 0.dp, end = if (swipe.fabLabeled) 20.dp else 0.dp).graphicsLayer {
                            alpha = 1f - ramp(roll(), 0f, 0.7f)
                            translationY = -roll() * rollPx
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CameraMorphGlyph(
                        { if (swipe.fabCamera == ClipCamera.BACK) 1f else 0f },
                        { scheme.onPrimaryContainer },
                        Modifier.testTag(HINT_GLYPH_TAG),
                        size = ClipFabGlyph,
                    )
                    if (swipe.fabLabeled) CompositionLocalProvider(LocalContentColor provides scheme.onPrimaryContainer) { ClipFabLabel() }
                }
            }
            Row(
                Modifier
                    .then(
                        if (morph) {
                            Modifier.wrapContentWidth(unbounded = true).widthIn(max = HintMaxWidth).graphicsLayer {
                                alpha = ramp(roll(), 0.4f, 1f)
                                translationY = (1f - roll()) * rollPx
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    val ring = if (armed) scheme.onPrimaryContainer else scheme.primary
                    Canvas(Modifier.matchParentSize()) {
                        if (armed) {
                            drawCircle(ring)
                        } else {
                            drawArc(ring, -90f, 360f * abs(swipe.offset) / swipe.commit, useCenter = false, style = Stroke(2.dp.toPx()))
                        }
                    }
                    Symbol("arrow_upward", size = 16.dp, tint = if (armed) scheme.primaryContainer else scheme.onSurface)
                }
                CompositionLocalProvider(LocalContentColor provides if (armed) scheme.onPrimaryContainer else scheme.onSurface) { label(target) }
            }
        }
    }
}

@Composable
private fun PullDownHint(swipe: RoomSwipe, target: Key, label: @Composable (Key) -> Unit) {
    val armed = rememberFed(swipe) { swipe.armedOn(-1) }
    val scheme = MaterialTheme.colorScheme
    val rest = if (armed) scheme.primaryContainer else scheme.surfaceContainerHigh
    val roll = { smooth(ramp(swipe.pillGrown, RollFrom, RollTo)) }
    Box(
        Modifier.drawWithContent {
            val outer = swipe.outer?.takeIf { it.isAttached }
            val area = swipe.area?.takeIf { it.isAttached }
            val bounds = if (outer != null && area != null) outer.localBoundingBoxOf(area, clipBounds = false) else null
            if (bounds != null) {
                clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) { this@drawWithContent.drawContent() }
            } else {
                drawContent()
            }
        }.layout { measurable, constraints ->
            val outer = swipe.outer?.takeIf { it.isAttached }
            val area = swipe.area?.takeIf { it.isAttached }
            val bounds = if (outer != null && area != null) outer.localBoundingBoxOf(area, clipBounds = false) else null
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            val center = bounds?.let { Offset(it.center.x, it.top + swipe.seamCenter) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                if (center != null && swipe.hints(-1)) {
                    placeable.placeWithLayer(0, 0) {
                        alpha = 1f - swipe.dissolve.value
                        translationX = center.x - placeable.width / 2f
                        translationY = center.y - placeable.height / 2f
                    }
                }
            }
        },
    ) {
        Box(
            Modifier.morphFrom({ null }) { swipe.pillGrown }
                .graphicsLayer { alpha = swipe.pill }
                .clearAndSetSemantics { testTag = "room_pull_hint" }
                .widthIn(max = HintMaxWidth)
                .clip(CircleShape)
                .drawBehind { drawRect(rest) },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.centerNaturalContent().testTag("room_pull_content").widthIn(max = HintMaxWidth)
                    .graphicsLayer { alpha = ramp(roll(), 0.4f, 1f) }
                    .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(28.dp).testTag("room_pull_indicator"), contentAlignment = Alignment.Center) {
                    val ring = if (armed) scheme.onPrimaryContainer else scheme.primary
                    Canvas(Modifier.matchParentSize()) {
                        if (armed) drawCircle(ring) else drawArc(ring, -90f, 360f * swipe.offset / swipe.commit, false, style = Stroke(2.dp.toPx()))
                    }
                    Symbol("arrow_downward", Modifier.testTag("room_pull_arrow"), size = 16.dp, tint = if (armed) scheme.primaryContainer else scheme.onSurface)
                }
                CompositionLocalProvider(LocalContentColor provides if (armed) scheme.onPrimaryContainer else scheme.onSurface) { label(target) }
            }
        }
    }
}

private fun Modifier.centerNaturalContent() = layout { measurable, constraints ->
    val content = measurable.measure(Constraints())
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else content.width
    val height = if (constraints.hasBoundedHeight) constraints.maxHeight else content.height
    layout(width, height) {
        content.placeWithLayer(0, 0) {
            translationX = (width - content.width) / 2f
            translationY = (height - content.height) / 2f
        }
    }
}

private fun Modifier.morphFrom(source: () -> Size?, progress: () -> Float) = layout { measurable, constraints ->
    val height = measurable.minIntrinsicHeight(constraints.maxWidth)
    val width = measurable.maxIntrinsicWidth(height).coerceAtMost(constraints.maxWidth)
    val from = source() ?: Size(height.toFloat(), height.toFloat())
    val p = progress()
    val w = lerp(from.width, width.toFloat(), p).roundToInt()
    val h = lerp(from.height, height.toFloat(), p).roundToInt()
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(w, h) { placeable.place(0, 0) }
}

private fun Modifier.centerInGap(swipe: RoomSwipe, up: Boolean, bottom: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val top = swipe.seamCenter - placeable.height / 2f
    val boxBottom = swipe.height - swipe.seam - bottom.toPx()
    val y = if (up) top - (boxBottom - placeable.height) else top
    layout(placeable.width, placeable.height) { placeable.place(0, y.roundToInt()) }
}

private fun Modifier.rideSeamFromFab(swipe: RoomSwipe, fab: Dp, bottom: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        val fabCenter = swipe.height - swipe.seam - bottom.toPx() - fab.toPx() / 2f
        val lift = (swipe.seamCenter - fabCenter).coerceAtMost(0f)
        placeable.place(0, lift.roundToInt())
    }
}

private fun Modifier.morphFrom(size: Dp, fromWidth: () -> Int, progress: () -> Float) = layout { measurable, constraints ->
    val from = size.roundToPx()
    val height = measurable.minIntrinsicHeight(constraints.maxWidth)
    val width = measurable.maxIntrinsicWidth(height).coerceAtMost(constraints.maxWidth)
    val p = progress()
    val w = lerp(fromWidth().coerceAtLeast(from).toFloat(), width.toFloat(), p).roundToInt()
    val h = lerp(from.toFloat(), height.toFloat(), p).roundToInt()
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(w, from) { placeable.place(0, (from - h) / 2) }
}
