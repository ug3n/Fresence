package app.fresence.ui.platform

import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.sceneDrawing
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.WidgetState
import app.fresence.model.scene.TileSize
import app.fresence.ui.factory.ownTile
import app.fresence.ui.factory.tileSize
import app.fresence.ui.model.PersonUi
import app.fresence.ui.model.RoomCardUi
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.rooms.roomUi
import fresence.content.v1.Scene
import kotlin.time.Instant

private const val KEY_SEPARATOR = '/'

/** A custom tile on a card. [scene] is what the card shows at [size], [scenes] are all the sizes drawn of it. */
data class HomeTile(
    val room: RoomId,
    val owner: AccountId,
    val ownerName: String,
    val me: Boolean,
    val tile: String,
    val size: TileSize,
    val scene: Scene,
    val scenes: List<Scene>,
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
fun AppModel.homeTiles(now: Instant): List<HomeTile> = homeCards(now)
    .flatMap { (room, card) -> (card as? PersonUi)?.homeTiles(room).orEmpty() }
    .distinctBy { it.key }
    .sortedByDescending { it.me }

fun AppModel.homeTile(key: String?, now: Instant): HomeTileView {
    if (me == null) return HomeTileView.Joining
    val owner = key?.substringBefore(KEY_SEPARATOR)
    val cards = homeCards(now).filter { (_, card) -> card.account.bytes.hex() == owner }
    val shown = cards.firstNotNullOfOrNull { (room, card) -> (card as? PersonUi)?.homeTiles(room)?.firstOrNull { it.key == key } }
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
    is PersonUi -> (card.row + card.detail).any { it.widget.ownTile == tile }
    is SealedUi -> true
}

private fun PersonUi.homeTiles(room: RoomId): List<HomeTile> = (card.row + card.detail).mapNotNull { view ->
    val tile = view.widget.ownTile ?: return@mapNotNull null
    val elements = (view.state as? WidgetState.Shown)?.elements?.values ?: return@mapNotNull null
    val scene = view.widget.sceneDrawing(elements)?.takeIf { sceneOf(it) != null } ?: return@mapNotNull null
    val scenes = elements.flatMap { it.element.scene?.drawings.orEmpty() }.mapNotNull { it.scene }
    HomeTile(room, account, card.name.value, me, tile, view.widget.tileSize, scene, scenes)
}
