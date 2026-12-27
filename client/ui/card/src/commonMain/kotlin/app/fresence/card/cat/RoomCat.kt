@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.cat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import app.fresence.card.motion.TilePropNode
import app.fresence.card.motion.findProp

enum class CatAct(internal val scene: CatScene) {
    TAPS(TapsScene),
    NUMBER(NumberScene),
    TAIL(TailScene),
    WAKE(WakeScene),
    ;

    val id: String = name.lowercase()
}

interface CatCard {
    val online: Boolean
}

interface CatOffer {
    val act: CatAct
    val reason: CatReason
    val particular: Boolean

    fun play(): Boolean
}

interface CatHost {
    val out: Boolean
    val friends: List<CatCard>
    val headPresses: Int

    fun offers(on: CatCard? = null): List<CatOffer>

    fun notice(press: Offset)

    fun disturb()

    fun sendAway()
}

@Stable
class RoomCat(val pace: CatPace = CatPace.Rare) : CatHost {
    private val cards = mutableStateListOf<CardCat>()

    var ceiling = 0f

    override val out: Boolean get() = cards.any { it.visit != null }

    override val friends: List<CatCard> get() = cards.toList()

    override var headPresses by mutableIntStateOf(0)
        internal set

    override fun offers(on: CatCard?): List<CatOffer> =
        cards.filter { on == null || it === on }.flatMap { card -> CatAct.entries.filter { card.hasSeatFor(it.scene) }.map { Offer(card, it) } }

    fun play(act: CatAct): Boolean {
        if (out) return false
        val seated = cards.firstOrNull { it.come(act.scene) } ?: return false
        cards -= seated
        cards += seated
        return true
    }

    override fun notice(press: Offset) = cards.forEach { it.notice(press) }

    override fun disturb() = cards.forEach { it.visit?.disturbed() }

    override fun sendAway() = cards.forEach { it.leave() }

    private inner class Offer(private val card: CardCat, override val act: CatAct) : CatOffer {
        override val reason: CatReason get() = act.scene.reason
        override val particular: Boolean get() = act.scene.seat !is SeatWish.AnyTile

        override fun play(): Boolean = !out && card in cards && card.come(act.scene)
    }

    internal fun joined(card: CardCat) {
        cards += card
    }

    internal fun left(card: CardCat) {
        cards -= card
    }
}

val LocalRoomCat = staticCompositionLocalOf<RoomCat?> { null }

private const val STAYS_WITHIN = 2f
private const val TILE_IN_SIGHT = 24f
internal const val HEAD_MARGIN = 8f

internal class CatSpot(val seat: CatSeatNode, val x: Float, val prop: TilePropNode?) {
    private data class Cut(val shape: Shape, val size: IntSize, val stance: Stance, val density: Float)

    private var kept: Pair<Cut, TileEdge>? = null

    fun edge(stance: Stance, density: Float): TileEdge {
        val cut = Cut(seat.shape, seat.coordinates.size, stance, density)
        kept?.let { (last, edge) -> if (last == cut) return edge }
        return seat.edge(x, stance.scale * density, deep = if (stance.sits) SEAT_DEEP else 0f).also { kept = cut to it }
    }
}

@Stable
internal class CardCat(private val room: RoomCat) : CatCard {
    override var online by mutableStateOf(false)
    var card: CatCardNode? = null
    var enabled = true
    var pageShown: State<Boolean>? = null

    private var spots = emptyList<CatSpot>()
    private var frames by mutableIntStateOf(0)

    var visit by mutableStateOf<CatVisit?>(null)
        private set
    var head by mutableStateOf<Rect?>(null)
        private set

    fun hasSeatFor(scene: CatScene): Boolean = freeSpots(scene).isNotEmpty()

    fun come(scene: CatScene): Boolean {
        spots = freeSpots(scene)
        if (spots.isEmpty()) return false
        val coming = CatVisit(scene, Spots(scene))
        spots.forEach { spot ->
            spot.prop?.pose = {
                frames
                coming.prop
            }
        }
        visit = coming
        return true
    }

    fun leave() {
        spots.forEach { it.prop?.pose = null }
        visit = null
        head = null
        spots = emptyList()
    }

    fun frame(nanos: Long) {
        val visit = visit ?: return
        if (spots.getOrNull(visit.seat)?.let { fits(it, visit.scene) } != true) visit.noLongerFits()
        visit.frame(nanos)
        val edge = edge(visit)
        if (visit.over || edge == null || !inSight(edge, visit.scene)) {
            leave()
            return
        }
        head = visit.tapTail() ?: visit.head(edge, visit.scale * density())?.easyToHit()
        frames++
    }

    fun pressed() {
        room.headPresses++
    }

    fun tapped() {
        visit?.tapped(head)
    }

    fun notice(press: Offset) {
        val visit = visit ?: return
        val edge = edge(visit) ?: return
        val card = card?.coordinates ?: return
        visit.noticed((card.localPositionOf(card.findRootCoordinates(), press) - edge) / (visit.scale * density()))
    }

    fun sitsOn(seat: CatSeatNode): Boolean {
        val visit = visit ?: return false
        return spots.withIndex().any { (i, spot) -> spot.seat === seat && visit.sitsOn(i) }
    }

    fun moving(): CatVisit? {
        frames
        return visit
    }

    fun draw(scope: DrawScope, ink: CatInk) {
        frames
        val visit = visit ?: return
        val edge = edge(visit) ?: return
        val shot = visit.shot
        val behind = spots[visit.seat].edge(shot.stance, density()).behind(shot.pose.x, visit.tilt)
        with(scope) {
            inCat(edge, shot.stance.scale) {
                if (shot.stance.sits) sittingCat(shot, ink, behind) else peekingCat(shot.pose, ink, behind)
            }
        }
    }

    private inner class Spots(private val scene: CatScene) : CatPlace {
        override fun isFree(seat: Int): Boolean = spots.getOrNull(seat)?.let { fits(it, scene) } == true

        override fun aim(seat: Int, at: Offset): Offset? {
            val visit = visit ?: return null
            val spot = spots.getOrNull(seat)?.takeIf { it.seat.isAttached } ?: return null
            val prop = spot.prop?.takeIf { it.isAttached }?.coordinates ?: return null
            val target = spot.seat.coordinates.localPositionOf(prop, Offset(prop.size.width * at.x, prop.size.height * at.y))
            return Offset(target.x - spot.x, target.y - visit.shift * density()) / (visit.scale * density())
        }
    }

    private fun fits(spot: CatSpot, scene: CatScene): Boolean {
        if (!spot.seat.isAttached || spot.prop?.isAttached == false || !scene.seat.suits(spot.seat.shows)) return false
        val tile = place(spot.seat.coordinates)
        return freeSpot(tile, header(), scene.need(slack = STAYS_WITHIN), wished = tile.left + spot.x) != null
    }

    private fun Rect.easyToHit(): Rect = (HEAD_MARGIN * density()).let { Rect(left - it, top - it, right + it, bottom) }

    private fun inSight(edge: Offset, scene: CatScene): Boolean {
        val card = card?.coordinates ?: return false
        val root = card.findRootCoordinates()
        val seen = root.seen(card)
        val at = root.localPositionOf(card, edge).y
        return !seen.isEmpty && at > seen.top && at - scene.tall * density() < seen.bottom
    }

    private fun LayoutCoordinates.seen(card: LayoutCoordinates): Rect =
        localBoundingBoxOf(card, clipBounds = true).let { it.copy(top = maxOf(it.top, room.ceiling)) }

    private fun density() = card?.takeIf { it.isAttached }?.requireDensity()?.density ?: 1f

    private fun edge(visit: CatVisit): Offset? {
        val card = card?.takeIf { it.isAttached } ?: return null
        val spot = spots.getOrNull(visit.seat)?.takeIf { it.seat.isAttached } ?: return null
        val at = card.coordinates.localPositionOf(spot.seat.coordinates, Offset(spot.x, 0f))
        return at + Offset(0f, visit.shift * density())
    }

    private fun freeSpots(scene: CatScene): List<CatSpot> {
        val card = card?.takeIf { enabled && pageShown?.value != false && it.isAttached } ?: return emptyList()
        val root = card.coordinates.findRootCoordinates()
        val whole = root.localBoundingBoxOf(card.coordinates, clipBounds = false)
        val seen = root.seen(card.coordinates)
        if (seen.isEmpty || seen.top > whole.top) return emptyList()
        return card.seats.filter { it.isAttached }
            .filter { root.localPositionOf(it.coordinates, Offset.Zero).y + TILE_IN_SIGHT * density() < seen.bottom }
            .mapNotNull { spotOn(it, scene) }
            .sortedByDescending { place(it.seat.coordinates).left }
            .take(scene.seat.seats)
    }

    private fun spotOn(seat: CatSeatNode, scene: CatScene): CatSpot? {
        if (!scene.seat.suits(seat.shows)) return null
        val beside = scene.seat as? SeatWish.RightOf
        val prop = beside?.let { seat.findProp(it.prop) ?: return null }
        val wished = if (prop == null) null else place(prop.coordinates).right + beside.gap * density()
        val tile = place(seat.coordinates)
        val x = freeSpot(tile, header(), scene.need(), wished) ?: return null
        return CatSpot(seat, x - tile.left, prop)
    }

    private fun CatScene.need(slack: Float = 0f) =
        CatNeed(side = (half + GAP - slack) * density(), tall = (tall - slack) * density(), clear = (clear - slack) * density())

    private fun header(): List<Rect> = card?.header.orEmpty().filter { it.isAttached }.map { place(it.coordinates) }

    private fun place(area: LayoutCoordinates): Rect {
        val card = card?.takeIf { it.isAttached } ?: return Rect.Zero
        return Rect(card.coordinates.localPositionOf(area, Offset.Zero), area.size.toSize())
    }
}
