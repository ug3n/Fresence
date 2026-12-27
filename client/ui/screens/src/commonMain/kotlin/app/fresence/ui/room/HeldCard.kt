package app.fresence.ui.room

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.ShownTiles
import app.fresence.card.tile.HoldClaims
import app.fresence.card.tile.cardAmbient
import kotlin.math.roundToInt

// The width a pencil takes after the text of the held card.
internal val PencilRoom = 32.dp
internal val NamePencil = 18.dp
internal val NamePencilGap = 8.dp

private val HeldHeader = 80.dp

// A slot further than this below the press is out of the finger's reach.
private val FooterReach = 280.dp

// `viewport` is the height of the list around the card, 0 when there is none.
class HeldArea(val roomBelow: Dp = 0.dp, val viewport: () -> Float = { 0f })

// `bounds` is what the list leaves of the notes, `origin` is where they would start unclipped.
internal data class NotesPlace(val origin: Offset, val bounds: Rect)

@Stable
class NameEdit {
    var open by mutableStateOf(false)
}

internal class HeldCard(val menu: HoldMenu?, private val claims: HoldClaims, val nameEdit: NameEdit = NameEdit()) : RememberObserver {
    val requester = BringIntoViewRequester()
    val tiles = GridKind.entries.associateWith { ShownTiles() }
    val pointer = MutableInteractionSource()
    var coordinates: LayoutCoordinates? = null
    var target: HoldTarget = HoldTarget.Own
    private var viewport: () -> Float = { 0f }
    private var roomBelow = 0f
    private var header = 0f
    private var density = Density(1f)
    private var reach = 0f

    // Written whenever the slot moves, so that what follows it is laid out and drawn again.
    var slot by mutableStateOf(Rect.Zero)
        private set
    private var slotCoordinates: LayoutCoordinates? = null
    var slotGap = 0f
    private var headerRow by mutableStateOf(Rect.Zero)
    private var avatar by mutableStateOf(Rect.Zero)
    private var name by mutableStateOf(Rect.Zero)
    private var line by mutableStateOf(Rect.Zero)

    // Derived, so that a hold recomposes only the card it turns.
    private val shown = derivedStateOf { menu?.takeIf { it.holds(this) }?.step }
    val step: HoldStep? get() = shown.value

    // The card stays in the list, under whatever is above it, so the menu draws it once more over its scrim.
    var copy: GraphicsLayer? = null
    var notesCopy: GraphicsLayer? = null

    // Null while no notes show, so that the menu draws nothing of a removed row or one out of the list.
    var notesPlace by mutableStateOf<NotesPlace?>(null)
    val copied = derivedStateOf { menu?.let { it.holder === this && (it.open || it.preparing || it.reveal > 0f) } == true }

    // How far this card has turned into the held one, 0 at rest.
    val turned: Float get() = menu?.takeIf { it.holder === this }?.reveal ?: 0f

    // Derived for the same reason as the step.
    private val floating = derivedStateOf { menu?.let { it.holder === this && it.floats } == true }
    val floats: Boolean get() = floating.value

    // How far this card has made room for the footer: a floating one takes none.
    val docking: Float get() = if (floats) 0f else turned
    val footerHeight: Int get() = menu?.footerHeight ?: 0

    // Both points are taken from the card as laid out at rest, so the answer cannot feed back into it.
    fun slotIsFarBelow(press: Offset): Boolean {
        val card = coordinates?.takeIf { it.isAttached } ?: return false
        val at = slotCoordinates?.takeIf { it.isAttached } ?: return false
        return card.localPositionOf(at, Offset.Zero).y - (press.y - card.positionInRoot().y) > reach
    }

    fun slotPlaced(coordinates: LayoutCoordinates) {
        slotCoordinates = coordinates
        slot = slotNow()
    }

    // Where the footer shows, as laid out right now. The gap above it opens by the same share as the slot, so it never
    // reaches past the slot's bottom. `slot` is a frame old for a reader that runs before this card is placed again.
    fun slotNow(): Rect {
        val at = slotCoordinates?.takeIf { it.isAttached } ?: return slot
        val origin = at.positionInRoot()
        val bottom = origin.y + at.size.height
        return Rect(origin.x, minOf(origin.y + slotGap * turned, bottom), origin.x + at.size.width, bottom)
    }

    override fun onRemembered() = Unit

    override fun onAbandoned() = Unit

    override fun onForgotten() {
        menu?.left(this)
    }

    fun anchor(which: HoldAnchor): Rect = when (which) {
        HoldAnchor.HEADER -> headerRow
        HoldAnchor.AVATAR -> avatar
        HoldAnchor.NAME -> name
        HoldAnchor.LINE -> line
    }

    fun anchored(which: HoldAnchor, at: Rect) {
        when (which) {
            HoldAnchor.HEADER -> headerRow = at
            HoldAnchor.AVATAR -> avatar = at
            HoldAnchor.NAME -> name = at
            HoldAnchor.LINE -> line = at
        }
    }

    fun holds(area: HeldArea, density: Density) {
        viewport = area.viewport
        roomBelow = with(density) { area.roomBelow.toPx() }
        header = with(density) { HeldHeader.toPx() }
        reach = with(density) { FooterReach.toPx() }
        this.density = density
    }

    fun claims(point: Offset): Boolean = coordinates?.let { claims.covers(it, point) } == true

    fun rootOf(point: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.localToRoot(point)

    fun tileUnder(press: Offset): String? = tiles.values.firstNotNullOfOrNull { it.under(press, density) }

    // The card scrolls into view whole, with the room below it, or by its header when it is taller than the list.
    // `grown` is what the card is still to grow by.
    suspend fun bringClearIntoView(grown: Float = 0f) {
        val size = coordinates?.takeIf { it.isAttached }?.size ?: return
        val view = viewport().takeIf { it > 0f } ?: Float.MAX_VALUE
        val whole = size.height + grown
        val height = if (whole > view) header else minOf(whole + roomBelow, view)
        requester.bringIntoView(Rect(0f, 0f, size.width.toFloat(), height))
    }
}

@Composable
internal fun rememberHeldCard(menu: HoldMenu?, area: HeldArea = HeldArea()): HeldCard {
    val claims = cardAmbient().claims
    val nameEdit = remember { NameEdit() }
    val card = remember(menu, claims) { HeldCard(menu, claims, nameEdit) }
    card.holds(area, LocalDensity.current)
    card.copy = if (menu != null) rememberGraphicsLayer() else null
    card.notesCopy = if (menu != null) rememberGraphicsLayer() else null
    return card
}

// Recorded after the card's own layer, or the copy would bring a second shadow.
internal fun Modifier.liftedWhileHeld(card: HeldCard, shape: Shape, elevation: Dp) = graphicsLayer {
    shadowElevation = elevation.toPx() * card.turned
    this.shape = shape
}.recordedWhileHeld(card) { card.copy }

// Before the notes' alpha layer, so that the copy fades with them.
internal fun Modifier.notesCopiedWhileHeld(card: HeldCard) = then(NotesPlaceElement(card)).recordedWhileHeld(card) { card.notesCopy }

private data class NotesPlaceElement(val card: HeldCard) : ModifierNodeElement<NotesPlaceNode>() {
    override fun create() = NotesPlaceNode(card)

    override fun update(node: NotesPlaceNode) {
        node.card = card
    }
}

private class NotesPlaceNode(var card: HeldCard) :
    Modifier.Node(),
    GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val bounds = coordinates.boundsInRoot()
        card.notesPlace = if (bounds.isEmpty) null else NotesPlace(coordinates.positionInRoot(), bounds)
    }

    override fun onDetach() {
        card.notesPlace = null
    }
}

private fun Modifier.recordedWhileHeld(card: HeldCard, layer: () -> GraphicsLayer?) = drawWithContent {
    val copy = layer()?.takeIf { card.copied.value }
    if (copy == null) {
        drawContent()
    } else {
        copy.record { this@drawWithContent.drawContent() }
        drawLayer(copy)
    }
}

private fun LayoutCoordinates.unclippedInRoot() = Rect(positionInRoot(), size.toSize())

internal fun Modifier.holdAnchor(card: HeldCard, which: HoldAnchor) = onGloballyPositioned { card.anchored(which, it.unclippedInRoot()) }

// An anchor is written only while its pencil is there, so that the pencil fades out where it stood.
internal fun Modifier.holdAnchorWhile(card: HeldCard, which: HoldAnchor, pencil: Boolean) = if (pencil) holdAnchor(card, which) else this

// The room the footer takes in the card; the overlay draws the footer over it.
internal fun Modifier.holdSlot(card: HeldCard, gap: Dp) = layout { measurable, constraints ->
    val height = ((card.footerHeight + gap.roundToPx()) * card.docking).roundToInt()
    card.slotGap = gap.toPx()
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.place(0, 0) }
}.onGloballyPositioned { card.slotPlaced(it) }

// What the footer replaces folds away as far as the footer has come in.
internal fun Modifier.foldedWhileHeld(card: HeldCard) = graphicsLayer {
    val docking = card.docking
    alpha = 1f - docking
    clip = docking > 0f
}.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, (placeable.height * (1f - card.docking)).roundToInt()) { placeable.place(0, 0) }
}
