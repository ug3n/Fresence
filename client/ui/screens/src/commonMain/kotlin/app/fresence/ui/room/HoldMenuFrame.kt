package app.fresence.ui.room

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toRect
import app.fresence.uikit.FrameAction
import app.fresence.uikit.HoldNotices
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.UnscaledTime
import app.fresence.uikit.blockTouches
import app.fresence.uikit.motionProgress
import app.fresence.uikit.onPressAt
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.steadyKeyboard
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleValue
import app.fresence.uikit.theme.cardSurface
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// The footer sits in the card's own slot. A floating one, given the press it floats by, comes to the finger instead,
// and stays under the card's header while there is room for it there.
fun holdFooterTop(slotTop: Float, press: Float?, height: Float, areaBottom: Float, gap: Float, headerBottom: Float): Float {
    val floor = (areaBottom - height).coerceAtLeast(0f)
    if (press == null) return slotTop.coerceIn(0f, floor)
    val below = press + gap
    val byFinger = (if (below <= floor) below else press - gap - height).coerceIn(0f, floor)
    return if (headerBottom <= floor) maxOf(byFinger, headerBottom) else byFinger
}

private val CardCorner = 28.dp
private val LiftedMargin = 2.dp
private val PressGap = 16.dp
private val FloatPadding = 8.dp
private val FloatElevation = 6.dp
private val FloatShape = RoundedCornerShape(24.dp)
private val HandleHeight = 48.dp
private val FieldLabelOverhang = 8.dp
private const val SCRIM_ALPHA = 0.6f
private val ScrimColor = Color.Black.copy(alpha = SCRIM_ALPHA)
private val SecondTapRadius = 48.dp

// A drawn node cannot be told to ignore pointers, and a Surface, a scroll or a row takes them on its own. So a closed
// menu fades placed this far aside, and is drawn this far back.
private const val OUT_OF_REACH = 1 shl 16

private const val FOOTER = "footer"

@Composable
internal fun BoxScope.HoldMenuFrame(frame: HeldFrame, dims: Boolean, content: @Composable HeldFrame.(Transition<HoldStep>) -> Unit) {
    val menu = frame.menu
    val shown = frame.shown
    with(frame) { SecondTapGuard() }
    LaunchedEffect(shown, menu.open) { if (menu.reopened) shown.follow(1f) else shown.settle(if (menu.open) 1f else 0f) }
    MarkFrames(FrameAction.HOLD_MENU, remember(shown) { shown.motionProgress() }) { shown.running }
    val dim = animateFloatAsState(if (dims && menu.open) 1f else 0f, if (menu.reopened) snap() else MaterialTheme.motionScheme.defaultEffectsSpec())
    val mounted by remember(shown) { derivedStateOf { menu.open || menu.preparing || shown.running || shown.value > 0f || dim.value > 0f } }
    val dormant by remember(shown) { derivedStateOf { !menu.open && !shown.running && shown.value <= 0f && dim.value <= 0f } }
    // A restore dims the room before the card is found: the content waits for it, or it would compose the wrong step.
    if (!mounted && !(dims && menu.restoring)) return
    HoldNotices()
    val area = WindowInsets.safeDrawingWithoutKeyboard
    val keyboard = steadyKeyboard()
    Box(Modifier.matchParentSize().then(frame.scrim(dims, dormant) { dim.value })) {
        if (mounted) {
            val steps = updateTransition(menu.step)
            MarkFrames(FrameAction.SWAP) { steps.isRunning }
            Layout(
                content = { frame.content(steps) },
                modifier = Modifier.fillMaxSize().windowInsetsPadding(area).then(frame.drawnInPlace()),
                measurePolicy = remember(frame, area, keyboard) { frame.placement(area, keyboard) },
            )
        }
    }
}

// What is drawn over the screen for the held card: the scrim around it, the footer in its slot and the handles on its header.
internal class HeldFrame(val menu: HoldMenu, val shown: SettleValue) {
    private var floating by mutableStateOf(false)
    private var crowded by mutableStateOf(false)
    private var placedTop = 0f
    private var origin = Offset.Zero
    private val hole = HoleMask()
    private var pressedAt = Offset.Zero
    private var tappedAway by mutableStateOf<Offset?>(null)
    private val press: (Offset) -> Unit = { pressedAt = it }
    private val tapAway: () -> Unit = {
        tappedAway = pressedAt
        menu.dismiss()
    }

    @Composable
    @Suppress("ktlint:compose:modifier-missing-check")
    fun BoxScope.SecondTapGuard() {
        val at = tappedAway ?: return
        val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
        LaunchedEffect(at) {
            withContext(UnscaledTime) { animate(0f, 1f, animationSpec = snap(timeout.toInt())) { _, _ -> } }
            tappedAway = null
        }
        Box(
            Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset { (at - Offset(SecondTapRadius.toPx(), SecondTapRadius.toPx())).round() }
                .size(SecondTapRadius * 2)
                .blockTouches(),
        )
    }

    @Composable
    @Suppress("ktlint:compose:modifier-missing-check")
    fun Footer(content: @Composable () -> Unit) {
        FooterSurface(
            floating = floating,
            crowded = crowded,
            onSize = { menu.footerHeight = it },
            modifier = Modifier.layoutId(FOOTER).revealed(),
            content = content,
        )
    }

    // A docked footer is drawn where this frame laid its slot out, and only inside it: its own placement can be a
    // frame behind the card. A floating one opens by wipe and closes whole.
    private fun Modifier.revealed() = drawWithContent {
        val reveal = menu.reveal
        if (reveal <= 0f) return@drawWithContent
        val dock = menu.holder?.takeIf { !floating && it.slot != Rect.Zero }
        if (dock != null) {
            val slot = dock.slotNow()
            translate(top = slot.top - placedTop) { clipRect(bottom = slot.height) { this@drawWithContent.drawContent() } }
        } else {
            val room = FloatElevation.toPx() * 3
            val share = if (menu.open) reveal.coerceAtMost(1f) else 1f
            clipRect(-room, -room, size.width + room, (size.height + room) * share) { this@drawWithContent.drawContent() }
        }
    }

    private val aside: Int get() = if (menu.open) 0 else OUT_OF_REACH

    fun drawnInPlace(): Modifier = Modifier.drawWithContent { translate(left = -aside.toFloat()) { this@drawWithContent.drawContent() } }

    fun scrim(dims: Boolean, dormant: Boolean, dim: () -> Float): Modifier {
        val restoring = dims && menu.restoring
        // A restored menu was mounted unseen: an animation, even a snapping one, would dim it a frame late.
        val drawn = veil(dims) { if (dims && (menu.reopened || menu.restoring)) 1f else dim() }
        val read = if (dormant && !restoring) drawn.clearAndSetSemantics {} else drawn
        return if (menu.open || restoring) read.onPressAt(press).clickable(null, null, onClick = tapAway) else read
    }

    private fun veil(dims: Boolean, dim: () -> Float): Modifier = Modifier
        .onGloballyPositioned { origin = it.positionInRoot() }
        .drawBehind {
            val dimmed = dim().coerceIn(0f, 1f)
            if (dimmed > 0f) {
                val card = RoundRect(menu.cardBounds.translate(-origin), CornerRadius(CardCorner.toPx()))
                drawScrimBehindNotes { hole.drawScrim(this, card, ScrimColor, dimmed) }
            }
            menu.holder?.let { drawHeld(it, if (dims) dimmed else menu.reveal) }
        }

    private val fade = Paint()
    private val whole = Paint()
    private val cutOut = Paint().apply { blendMode = BlendMode.DstOut }

    // The list's own notes hang below the card's hole: the scrim keeps off their shape, or they would darken until
    // their copy over it is opaque.
    private fun DrawScope.drawScrimBehindNotes(drawScrim: DrawScope.() -> Unit) {
        val held = menu.holder
        val notes = held?.notesCopy
        val place = held?.notesPlace
        if (notes == null || place == null) return drawScrim()
        val area = notesArea(place).roundToIntRect().toRect()
        val canvas = drawContext.canvas
        clipRect(area.left, area.top, area.right, area.bottom, ClipOp.Difference) { drawScrim() }
        canvas.saveLayer(area, whole)
        clipRect(area.left, area.top, area.right, area.bottom) { drawScrim() }
        canvas.saveLayer(area, cutOut)
        drawCopy(notes, place.origin, area)
        canvas.restore()
        canvas.restore()
    }

    private fun DrawScope.notesArea(place: NotesPlace) = place.bounds.translate(-origin).inflate(LiftedMargin.toPx())

    // The layers' own alpha is not set: the list draws from the same ones. One group for the card and its notes, or the
    // card would show through them halfway through the fade.
    private fun DrawScope.drawHeld(held: HeldCard, alpha: Float) {
        val card = held.copy ?: return
        if (alpha <= 0f) return
        val cardArea = menu.cardBounds.translate(-origin)
        val place = held.notesPlace
        val notes = held.notesCopy
        val canvas = drawContext.canvas
        if (alpha < 1f) canvas.saveLayer(if (place != null) cardArea.union(notesArea(place)) else cardArea, fade.also { it.alpha = alpha })
        drawCopy(card, menu.cardOrigin, cardArea)
        if (notes != null && place != null) drawCopy(notes, place.origin, notesArea(place))
        if (alpha < 1f) canvas.restore()
    }

    private fun DrawScope.drawCopy(copy: GraphicsLayer, at: Offset, area: Rect) = clipRect(area.left, area.top, area.right, area.bottom) {
        translate(at.x - origin.x, at.y - origin.y) { drawLayer(copy) }
    }

    private fun Rect.union(other: Rect) = Rect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    fun placement(area: WindowInsets, keyboard: WindowInsets) = MeasurePolicy { measurables, constraints ->
        val held = menu.holder
        val slot = held?.slot ?: Rect.Zero
        val slotWidth = if (slot.width > 0f) slot.width.roundToInt() else constraints.maxWidth
        val floats = menu.floats
        val press = menu.pressAt?.takeIf { floats }
        val pad = if (floats) FloatPadding.roundToPx() else 0
        val width = minOf(slotWidth + 2 * pad, constraints.maxWidth)
        val covered = (keyboard.getBottom(this) - area.getBottom(this)).coerceAtLeast(0)
        val free = (constraints.maxHeight - covered).coerceAtLeast(0)
        crowded = covered > 0 && menu.footerHeight + 2 * FloatPadding.roundToPx() >= free
        val footerPlaced = measurables.first { it.layoutId == FOOTER }
            .measure(Constraints.fixedWidth(width).copy(maxHeight = free))
        val handlePlaced = measurables.filter { it.layoutId != FOOTER }.map { handle(it, held) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val here = coordinates?.positionInRoot() ?: Offset.Zero
            val room = constraints.maxHeight.toFloat()
            val height = footerPlaced.height.toFloat()
            val slotTop = if (slot == Rect.Zero) room else slot.top - here.y
            val headerBottom = (held?.anchor(HoldAnchor.HEADER)?.bottom ?: 0f) - here.y
            val restTop = if (floats) maxOf(slotTop - height, headerBottom) else slotTop
            val y = holdFooterTop(restTop, press?.let { it.y - here.y }, height, room, PressGap.toPx(), headerBottom)
            val top = minOf(y.roundToInt(), free - footerPlaced.height)
            floating = floats || (slot != Rect.Zero && top != slotTop.roundToInt())
            placedTop = here.y + top
            val x = (slot.left - here.x).roundToInt() - pad
            footerPlaced.placeWithLayer(x.coerceIn(0, (constraints.maxWidth - width).coerceAtLeast(0)) + aside, top) {
                alpha = presence()
            }
            handlePlaced.forEach { (anchor, at, placeable) -> placeHandle(anchor, at, placeable, here) }
        }
    }

    private fun presence() = if (menu.open) 1f else shown.value.coerceIn(0f, 1f)

    private fun Density.handle(measurable: Measurable, held: HeldCard?): Triple<HoldAnchor, Rect, Placeable> {
        val anchor = measurable.layoutId as HoldAnchor
        val at = held?.anchor(anchor) ?: Rect.Zero
        val size = if (anchor == HoldAnchor.AVATAR) {
            Constraints.fixed(at.width.roundToInt(), at.height.roundToInt())
        } else {
            Constraints.fixed(at.width.roundToInt() + PencilRoom.roundToPx(), HandleHeight.roundToPx())
        }
        return Triple(anchor, at, measurable.measure(size))
    }

    private fun Placeable.PlacementScope.placeHandle(anchor: HoldAnchor, at: Rect, placeable: Placeable, here: Offset) {
        if (at == Rect.Zero) return
        val spot = IntOffset((at.left - here.x).roundToInt(), (at.center.y - here.y - placeable.height / 2f).roundToInt())
        placeable.placeWithLayer(spot + IntOffset(aside, 0)) {
            if (anchor == HoldAnchor.LINE) alpha = presence()
            clip = true
            shape = CardWindow(menu.cardBounds.translate(-(here + spot.toOffset())))
        }
    }
}

// Handles are drawn above the whole screen, so each takes the clip its card has from the list it scrolls in.
private class CardWindow(private val visible: Rect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rectangle(visible)
}

// Skia clips one round rect per path analytically; a path of two shapes becomes a full-screen mask texture uploaded every frame.
internal class HoleMask {
    var builds = 0
        private set
    private var hole: RoundRect? = null
    private val path = Path()

    fun drawScrim(scope: DrawScope, next: RoundRect, scrim: Color, alpha: Float) {
        if (next != hole) {
            path.rewind()
            path.addRoundRect(next)
            hole = next
            builds++
        }
        scope.clipPath(path, ClipOp.Difference) { drawRect(scrim, alpha = alpha) }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun FooterSurface(floating: Boolean, crowded: Boolean, onSize: (Int) -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val pad = if (floating) FloatPadding else 0.dp
    Surface(
        shape = FloatShape,
        color = if (floating) MaterialTheme.colorScheme.cardSurface else Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = if (floating) FloatElevation else 0.dp,
        modifier = modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Box(
            Modifier.padding(horizontal = pad, vertical = if (crowded) 0.dp else pad).onSizeChanged { onSize(it.height) }
                .animateContentSize(Motion.panel(IntSize.VisibilityThreshold)),
        ) { content() }
    }
}

// Each step scrolls on its own, so the one fading out keeps its place. The note step rests at its end, at the durations.
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FooterStep(endFirst: Boolean, content: @Composable () -> Unit) {
    val platform = LocalBringIntoViewSpec.current
    val label = with(LocalDensity.current) { FieldLabelOverhang.toPx() }
    val spec = remember(platform, label) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                platform.calculateScrollDistance(offset - label, size + label, containerSize)
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        Box(Modifier.verticalScroll(rememberScrollState(), reverseScrolling = endFirst)) {
            CompositionLocalProvider(LocalBringIntoViewSpec provides platform, content = content)
        }
    }
}
