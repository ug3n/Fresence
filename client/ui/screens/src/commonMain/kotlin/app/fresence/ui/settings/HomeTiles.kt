package app.fresence.ui.settings

import app.fresence.card.scene.artFor
import app.fresence.card.scene.drawnScene
import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.sceneDrawing
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.hasLook
import app.fresence.model.scene.programTile
import app.fresence.ui.factory.tileSize
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.rooms.roomUi
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import kotlin.time.Instant

private const val KEY_SEPARATOR = '/'

sealed interface HomeTileDrawing {
    /** [scene] is what the card shows, [scenes] are all the sizes drawn of it, [art] is that of the ones with a canvas. */
    data class Drawn(val scene: Scene, val scenes: List<Scene>, val takesTaps: Boolean, val art: Map<Scene, TileArt> = emptyMap()) : HomeTileDrawing {
        fun played(wire: Scene) = drawnScene(wire, art[wire])
    }

    /** The built-in tile under a look, while the card shows it instead of the look. */
    data class Builtin(val view: WidgetView) : HomeTileDrawing
}

/** A tile on a card that a program draws, [size] is the one it has there. */
data class HomeTile(
    val room: RoomId,
    val owner: AccountId,
    val ownerName: String,
    val me: Boolean,
    val tile: String,
    val size: TileSize,
    val drawing: HomeTileDrawing,
) {
    /** The same in every room, so a widget outlives the room its tile was picked in. */
    val key: String get() = "${owner.bytes.hex()}$KEY_SEPARATOR$tile"
}

sealed interface HomeTileView {
    data object Joining : HomeTileView

    data object Gone : HomeTileView

    data object Incognito : HomeTileView

    data object Waiting : HomeTileView

    data class Shown(val tile: HomeTile) : HomeTileView
}

/** The custom tiles on every card this device reads, the user's own first. */
fun AppModel.homeTiles(now: Instant, canvases: Map<CanvasSlot, TileArt> = emptyMap()): List<HomeTile> = homeCards(now)
    .flatMap { (room, card) -> (card as? PersonUi)?.homeTiles(room, canvases).orEmpty() }
    .distinctBy { it.key }
    .sortedByDescending { it.me }

fun AppModel.homeTile(key: String?, now: Instant, canvases: Map<CanvasSlot, TileArt> = emptyMap()): HomeTileView {
    if (me == null) return HomeTileView.Joining
    val owner = key?.substringBefore(KEY_SEPARATOR)
    val cards = homeCards(now).filter { (_, card) -> card.account.bytes.hex() == owner }
    val shown = cards.firstNotNullOfOrNull { (room, card) -> (card as? PersonUi)?.homeTiles(room, canvases)?.firstOrNull { it.key == key } }
    return when {
        shown != null -> HomeTileView.Shown(shown)
        cards.any { (_, card) -> card.incognito } -> HomeTileView.Incognito
        cards.any { (_, card) -> card.mayHold(key?.substringAfter(KEY_SEPARATOR)) } -> HomeTileView.Waiting
        else -> HomeTileView.Gone
    }
}

private fun AppModel.homeCards(now: Instant): List<Pair<RoomId, RoomCardUi>> =
    rooms.flatMap { room -> roomUi(this, room.id, now)?.cards.orEmpty().map { room.id to it } }

private val RoomCardUi.incognito: Boolean
    get() = when (this) {
        is PersonUi -> card.sealed != null
        is SealedUi -> why is SealedWhy.Hidden
    }

private fun RoomCardUi.mayHold(tile: String?): Boolean = when (this) {
    is PersonUi -> (card.row + card.detail).any { it.widget.programTile == tile }
    is SealedUi -> true
}

private fun PersonUi.homeTiles(room: RoomId, canvases: Map<CanvasSlot, TileArt>): List<HomeTile> = (card.row + card.detail)
    .mapNotNull { view ->
        val tile = view.widget.programTile ?: return@mapNotNull null
        val art = { size: TileSize -> canvases.artFor(tile, size, room, account.takeUnless { me }) }
        val drawing = (if (view.widget.hasLook) view.lookDrawing() else view.ownDrawing(art)) ?: return@mapNotNull null
        HomeTile(room, account, card.name.value, me, tile, view.widget.tileSize, drawing)
    }

private fun WidgetView.ownDrawing(art: (TileSize) -> TileArt?): HomeTileDrawing? {
    val elements = (state as? WidgetState.Shown)?.elements?.values ?: return null
    val scene = widget.sceneDrawing(elements)?.takeIf { sceneOf(it) != null } ?: return null
    val drawings = elements.flatMap { it.element.scene?.drawings.orEmpty() }.filter { it.scene != null }
    val arts = buildMap {
        for (drawing in drawings) art(TileSize(drawing.cols, drawing.rows))?.let { put(checkNotNull(drawing.scene), it) }
        art(widget.tileSize)?.let { put(scene, it) }
    }
    return HomeTileDrawing.Drawn(scene, drawings.mapNotNull { it.scene }, takesTaps = true, art = arts)
}

private fun WidgetView.lookDrawing(): HomeTileDrawing? {
    val shown = look?.takeIf { sceneOf(it) != null }
    return when {
        shown != null -> HomeTileDrawing.Drawn(shown, lookSizes.filter { sceneOf(it) != null }, takesTaps = false)
        batteries.isNotEmpty() -> HomeTileDrawing.Builtin(this)
        else -> null
    }
}
