package app.fresence.ui.room.sticker

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.sticker.StickerArt
import app.fresence.card.sticker.StickerPaper
import app.fresence.card.sticker.StickerTilts
import app.fresence.card.sticker.paperInk
import app.fresence.card.sticker.paperShadow
import app.fresence.card.sticker.paperShadowAlpha
import app.fresence.card.sticker.stickerArt
import app.fresence.card.sticker.stickerDescription
import app.fresence.card.sticker.stickerShape
import app.fresence.card.sticker.tonedPaper
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.model.toInstant
import app.fresence.ui.model.StickerUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hold_sticker
import app.fresence.ui.resources.sticker_not_sent
import app.fresence.ui.resources.sticker_open
import app.fresence.ui.room.HeldCard
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.clip.ink
import app.fresence.ui.room.label
import app.fresence.uikit.handCursor
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import okio.ByteString
import org.jetbrains.compose.resources.stringResource

private const val ROW_SHOWN = 3
private const val ROW_EDGES = 2
private const val FLAP_EDGE_ALPHA = 0.16f
private const val FOLD_BACK_MIX = 0.3f
private const val LIFT_SCALE = 0.06f
private const val LIFT_SHADOW_ALPHA = 0.3f
private val LIFT_DROP = 10.dp
private const val OUTLINE_HOVER_GROWTH = 0.06f
private val OutlineWidth = 1.5.dp
private val OutlineDash = 4.dp
private val OutlineGap = 3.dp
private val CornerReach = 24.dp
internal val NoteSize = 44.dp
internal val NoteOverhang = 10.dp
internal val RowEnd = 12.dp
internal val NoteStep = 22.dp
internal val EdgeShift = 4.dp

fun stickerTilt(index: Int): Float = StickerTilts[index % StickerTilts.size]

internal fun rowWidth(count: Int): Dp {
    val front = count.coerceAtMost(ROW_SHOWN)
    val edges = (count - front).coerceIn(0, ROW_EDGES)
    return NoteSize + NoteStep * (front - 1).coerceAtLeast(0) + EdgeShift * edges
}

internal fun outlineFromEnd(count: Int): Dp = if (count == 0) 0.dp else rowWidth(count) - NoteSize + NoteStep

fun stickerSlot(card: Rect, density: Density, count: Int): Rect = with(density) {
    val side = NoteSize.toPx()
    Rect(Offset(card.right - RowEnd.toPx() - rowWidth(count).toPx(), card.bottom + NoteOverhang.toPx() - side), Size(side, side))
}

@Composable
fun stickerByline(sticker: StickerUi): String {
    val at = sticker.at ?: sticker.sticker.made_at?.toInstant()
    return listOfNotNull(sticker.by, at?.let { agoText(it) }).joinToString(" · ")
}

internal fun reconcileOrder(order: List<ByteString>, ids: List<ByteString>): List<ByteString> = order.filter { it in ids } + ids.filter { it !in order }

@Composable
fun StickerRow(
    stickers: List<StickerUi>,
    modifier: Modifier = Modifier,
    onOpen: (Int) -> Unit = {},
    order: List<ByteString> = emptyList(),
    incoming: Boolean = false,
    onScreen: Boolean = true,
    warm: suspend (List<Paper>) -> Unit = { DefaultStickerEdges.warm(it) },
) {
    val ranked = reconcileOrder(order, stickers.map { it.sticker.id })
    val shown = stickers.withIndex().sortedBy { ranked.indexOf(it.value.sticker.id) }
    if (shown.isEmpty()) return
    val total = shown.size + if (incoming) 1 else 0
    val frontCount = total.coerceAtMost(ROW_SHOWN)
    val edgeCount = (total - frontCount).coerceIn(0, ROW_EDGES)
    val hidden = total - frontCount - edgeCount
    val width = rowWidth(total)
    val papers = stickers.map { it.sticker.paper }.distinct()
    val warmEdges by rememberUpdatedState(warm)
    LaunchedEffect(papers) { warmEdges(papers) }
    Box(modifier.size(width, NoteSize).claimsHold(cardAmbient().claims)) {
        shown.drop(hidden).forEachIndexed { at, (index, sticker) ->
            val x = if (at < edgeCount) EdgeShift * at else EdgeShift * edgeCount + NoteStep * (at - edgeCount)
            key(sticker.sticker.id) {
                val fromEnd by animateDpAsState(x, if (onScreen) Motion.panel() else snap())
                StickerNote(
                    sticker,
                    { stickerTilt(index) },
                    growth = { 0f },
                    modifier = Modifier.align(Alignment.TopEnd).offset { IntOffset(-fromEnd.roundToPx(), 0) }.size(NoteSize),
                    onTap = { onOpen(index) },
                )
            }
        }
    }
}

private fun Modifier.liftShadow(shape: Shape, color: Color, lift: () -> Float): Modifier = drawBehind {
    val up = lift()
    if (up > 0f) {
        translate(top = LIFT_DROP.toPx() * up) {
            drawOutline(shape.createOutline(size, layoutDirection, this), color, alpha = LIFT_SHADOW_ALPHA * up)
        }
    }
}

private fun Modifier.outlined(shape: Shape, color: Color?): Modifier = if (color == null) {
    this
} else {
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val line = Stroke(2.dp.toPx())
        onDrawWithContent {
            drawContent()
            drawOutline(outline, color, style = line)
        }
    }
}

const val NEW_STICKER_TAG = "new-sticker"

// Reports whether a pointer rests on the corner where the card's next note would go.
internal fun Modifier.watchesNoteCorner(count: Int, onPointed: (Boolean) -> Unit) = pointerInput(count) {
    val width = RowEnd + outlineFromEnd(count) + NoteSize + CornerReach
    val height = NoteSize + CornerReach
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val at = event.changes.first().position
            onPointed(event.type != PointerEventType.Exit && at.x >= size.width - width.toPx() && at.y >= size.height - height.toPx())
        }
    }
}

// A mouse has no hold to write a note with, so the corner of a friend's card offers one under the pointer.
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun BoxScope.StickerOffer(target: HoldTarget, held: HeldCard, pointed: Boolean, room: () -> Float) {
    val menu = held.menu
    val friend = (target as? HoldTarget.Friend)?.takeIf { menu?.pointerHover == true && !it.full }
    val offered = friend != null && pointed && menu?.open != true
    val shown = animateFloatAsState(if (offered) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    if (friend == null || !offered && shown.value <= 0f) return
    NewStickerOutline(
        friend.stickers,
        shown = { shown.value },
        onClick = { held.coordinates?.let { menu?.writeSticker(friend, it) } },
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = RowEnd + outlineFromEnd(friend.stickers))
            .offset { IntOffset(0, (NoteOverhang * (1f - room())).roundToPx()) },
    )
}

@Composable
private fun NewStickerOutline(count: Int, shown: () -> Float, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = stickerShape(Paper.PAPER_YELLOW)
    val pointer = remember { MutableInteractionSource() }
    val over by pointer.collectIsHoveredAsState()
    val grown by animateFloatAsState(if (over) 1f + OUTLINE_HOVER_GROWTH else 1f, Motion.page(Motion.RestFraction))
    val label = stringResource(Res.string.hold_sticker)
    Box(
        modifier.size(NoteSize).testTag(NEW_STICKER_TAG).graphicsLayer {
            alpha = shown()
            rotationZ = stickerTilt(count)
            scaleX = grown
            scaleY = grown
        }.drawBehind {
            val dash = PathEffect.dashPathEffect(floatArrayOf(OutlineDash.toPx(), OutlineGap.toPx()))
            drawOutline(shape.createOutline(size, layoutDirection, this), ink, style = Stroke(OutlineWidth.toPx(), pathEffect = dash))
        }.handCursor().clickable(pointer, indication = FocusLayer(shape), role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
    )
}

@Composable
internal fun StickerNote(
    sticker: StickerUi,
    tilt: () -> Float,
    growth: () -> Float,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
    artSide: Dp? = null,
    peel: (() -> Offset)? = null,
    folded: () -> Float = { 1f },
    lift: () -> Float = { 0f },
    rowShare: () -> Float = { 0f },
) {
    val paper = sticker.sticker.paper
    val shape = stickerShape(paper, sticker.sticker.shape)
    val colors = MaterialTheme.colorScheme
    val look = FoldLook(lerp(tonedPaper(paper), colors.surface, FOLD_BACK_MIX), colors.scrim)
    val shadow = paperShadowAlpha()
    val open = stringResource(Res.string.sticker_open)
    val full by remember { derivedStateOf { growth() > 0f } }
    val art = remember(sticker.sticker) { stickerArt(sticker.sticker) }
    val byline = if (full) stickerByline(sticker) else sticker.by
    val notSent = stringResource(Res.string.sticker_not_sent).takeIf { sticker.notSent }
    val described = if (onTap == null || art == null) {
        modifier
    } else {
        modifier.clearAndSetSemantics {
            contentDescription = listOfNotNull(stickerDescription(art, byline), notSent).joinToString(", ")
            role = Role.Button
            onClick(open) {
                onTap()
                true
            }
        }
    }
    Box(described) {
        Box(
            Modifier.matchParentSize().graphicsLayer {
                rotationZ = tilt()
                val up = lift()
                scaleX = 1f + LIFT_SCALE * up
                scaleY = 1f + LIFT_SCALE * up
            }.then(
                if (peel == null) {
                    Modifier
                } else {
                    Modifier.drawWithContent {
                        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithContent)) }
                        drawFold(outline, stickerEdge(paper, sticker.sticker.shape), look, peel(), folded()) { drawContent() }
                    }
                },
            ).liftShadow(shape, colors.scrim, lift).outlined(shape, colors.error.takeIf { sticker.notSent }).paperShadow(shape) { shadow },
        ) {
            if (art != null) {
                if (artSide == null) {
                    NotePaper(art, Modifier.matchParentSize(), byline)
                } else {
                    Box(Modifier.matchParentSize().drawnAt(artSide) { if (rowShare() >= 1f) 0f else 1f }) {
                        NotePaper(art, Modifier.matchParentSize(), byline)
                    }
                    Box(Modifier.matchParentSize().clearAndSetSemantics {}.drawnAt(NoteSize, rowShare)) {
                        NotePaper(art, Modifier.matchParentSize())
                    }
                }
            }
        }
        if (onTap != null) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    rotationZ = tilt()
                    this.shape = shape
                    clip = true
                }.handCursor().clickable(null, FocusLayer(shape, paperInk(Ink.INK_BLACK, paper)), role = Role.Button, onClickLabel = open, onClick = onTap),
            )
        }
    }
}

// No shadow of its own: the paper is drawn at one size and scaled to another, so the caller casts it at the shown size.
@Composable
internal fun NotePaper(art: StickerArt, modifier: Modifier = Modifier, byline: String? = null) {
    Box(modifier.semantics { contentDescription = stickerDescription(art, byline) }) {
        StickerPaper(
            art,
            Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
            byline,
            shadowed = false,
            described = false,
        )
    }
}

private fun Modifier.drawnAt(side: Dp, shown: () -> Float) = layout { measurable, constraints ->
    val drawn = side.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(drawn, drawn))
    layout(constraints.maxWidth, constraints.maxHeight) {
        placeable.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = constraints.maxWidth / drawn.toFloat()
            scaleY = constraints.maxHeight / drawn.toFloat()
            alpha = shown().coerceIn(0f, 1f)
            compositingStrategy = if (alpha < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
    }
}

private class Fold(val keptHalf: Path?, val flap: Path?)

// The fold line is the perpendicular bisector between the corner and the finger; the corner's side flips over it.
private fun fold(size: Size, finger: Offset, outline: Path, corner: Offset): Fold {
    val reach = corner - finger
    val length = reach.getDistance()
    if (length < 1f) return Fold(null, null)
    val d = reach / length
    val mid = (corner + finger) / 2f
    fun side(p: Offset) = (p - mid).x * d.x + (p - mid).y * d.y
    val rect = listOf(Offset.Zero, Offset(size.width, 0f), Offset(size.width, size.height), Offset(0f, size.height))
    val kept = clipHalf(rect) { side(it) }.takeIf { it.size >= 3 }?.path() ?: Path()
    val flap = clipHalf(rect) { -side(it) }.takeIf { it.size >= 3 }?.let {
        Path.combine(PathOperation.Intersect, outline, it.path()).apply { transform(reflection(d, mid)) }
    }
    return Fold(kept, flap)
}

internal fun DrawScope.drawFolded(finger: Offset, back: Color, shape: Shape, corner: Offset = Offset(0f, size.height), content: () -> Unit) {
    val outline = shape.createOutline(size, layoutDirection, this)
    val folded = fold(size, finger, Path().apply { addOutline(outline) }, corner)
    folded.keptHalf?.let { clipPath(it) { content() } } ?: content()
    folded.flap?.let {
        drawPath(it, back)
        drawPath(it, Color.Black.copy(alpha = FLAP_EDGE_ALPHA), style = Stroke(1.dp.toPx()))
    }
}

internal fun reflection(normal: Offset, through: Offset): Matrix {
    val shift = 2 * (through.x * normal.x + through.y * normal.y)
    return Matrix().apply {
        this[0, 0] = 1 - 2 * normal.x * normal.x
        this[0, 1] = -2 * normal.x * normal.y
        this[1, 0] = -2 * normal.x * normal.y
        this[1, 1] = 1 - 2 * normal.y * normal.y
        this[3, 0] = shift * normal.x
        this[3, 1] = shift * normal.y
    }
}

private fun clipHalf(poly: List<Offset>, f: (Offset) -> Float): List<Offset> {
    val out = mutableListOf<Offset>()
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val fa = f(a)
        val fb = f(b)
        if (fa <= 0f) out += a
        if ((fa <= 0f) != (fb <= 0f)) out += a + (b - a) * (fa / (fa - fb))
    }
    return out
}

private fun List<Offset>.path() = Path().apply {
    moveTo(first().x, first().y)
    drop(1).forEach { lineTo(it.x, it.y) }
    close()
}
