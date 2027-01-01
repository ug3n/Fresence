package app.fresence.client.collect

import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.elementRefs
import app.fresence.model.isAccessoryBattery
import app.fresence.model.isPostId
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileDress
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.covers
import app.fresence.model.scene.dress
import app.fresence.model.scene.hasLook
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.programRef
import app.fresence.model.scene.programTile
import app.fresence.model.scene.programTiles
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.local.v1.Config
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import app.fresence.model.Elements as Registry

const val PHOTO_PREFIX = "photo:"
const val CLIP_PREFIX = "clip:"
const val COMMAND_PREFIX = "cmd_"
const val PUSHED_PREFIX = app.fresence.model.PUSHED_PREFIX
const val DND = app.fresence.model.DND

internal const val INTERVAL_FACTOR = 3
private val intervalScaled = setOf("cpu", "memory", "app", DND, "media", "game")

fun isMedia(id: String): Boolean = isPostId(id)

/** Where a card has a program of this device; `rows` and `dress` are what a look there is drawn from, not of an own tile. */
data class Placement(val size: TileSize, val rows: List<ElementRef>? = null, val dress: TileDress = TileDress()) {
    /** Whether a drawing made from `look` may show here: a room never gets one made from other rows, or with another label or color. */
    fun takes(look: LookRows?): Boolean = rows.covers(look?.refs) && dress == (look?.dress ?: TileDress())

    /** Whether a drawing of these rows with the label or color from before gives way to one the device makes for `next`. */
    fun awaits(next: Placement?, look: LookRows?): Boolean =
        look != null && rows.covers(look.refs) && next != null && next.rows == rows && next.dress == dress && look.dress != dress
}

// From readings to the elements of this device:what each id lives for and which ids anyone reads.
object Elements {
    fun validFor(id: String, config: Config): Duration? {
        if (id.startsWith(COMMAND_PREFIX)) {
            val command = config.commands.firstOrNull { COMMAND_PREFIX + it.id == id } ?: return null
            return command.interval_s.seconds * INTERVAL_FACTOR
        }
        val spec = Registry.spec(if (isAccessoryBattery(id)) "battery" else id) ?: return null
        if (id !in intervalScaled || config.collect_interval_s == 0) return spec.validFor
        return maxOf(spec.validFor, config.collect_interval_s.seconds * INTERVAL_FACTOR)
    }

    fun placements(card: Card, device: DeviceId): Map<String, Set<Placement>> {
        val layout = card.layout ?: return emptyMap()
        return (layout.row + layout.detail).mapNotNull { widget ->
            val ref = widget.programRef?.takeIf { it.device == device.bytes || it.device.size == 0 && !widget.hasLook } ?: return@mapNotNull null
            val rows = if (widget.hasLook) widget.lookRefs ?: return@mapNotNull null else null
            val dress = if (rows != null) widget.dress else TileDress()
            ref.element to Placement(TileSize(widget.place?.cols ?: 1, widget.place?.rows ?: 1), rows, dress)
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    /** The programs of the account on this card, by tile. */
    fun tilePlacements(content: AccountContent, card: Card, device: DeviceId): Map<String, Set<Placement>> =
        placements(card, device).filterKeys { it.startsWith(TILE_PREFIX) }.mapKeys { it.key.removePrefix(TILE_PREFIX) }.filterKeys { it in content.tiles }

    /** Those of [tilePlacements] that reach a room as a scene; a program widget is shown from its drawing. */
    fun scenePlacements(content: AccountContent, card: Card, device: DeviceId): Map<String, Set<Placement>> =
        tilePlacements(content, card, device) - card.programTiles()

    /** On every card, by tile. A look is drawn for the first placement: the main card goes before those of the rooms. */
    fun tilePlacements(content: AccountContent, device: DeviceId): Map<String, List<Placement>> = cards(content)
        .flatMap { tilePlacements(content, it, device).entries }
        .groupBy({ it.key }, { it.value })
        .mapValues { it.value.flatten() }

    /** The device each card names for a tile and the size there, whichever device that is. A look is left out: only its device draws it. */
    fun tilesOfAllDevices(content: AccountContent): Map<String, List<Pair<DeviceId, TileSize>>> = cards(content)
        .flatMap { it.layout?.row.orEmpty() + it.layout?.detail.orEmpty() }
        .mapNotNull { widget ->
            val tile = widget.programTile?.takeIf { it in content.tiles && !widget.hasLook } ?: return@mapNotNull null
            tile to (DeviceId(checkNotNull(widget.programRef).device) to TileSize(widget.place?.cols ?: 1, widget.place?.rows ?: 1))
        }
        .groupBy({ it.first }, { it.second })

    private fun cards(content: AccountContent): List<Card> = listOfNotNull(content.main_card) +
        content.room_cards.entries.sortedBy { it.key }.map { it.value }

    fun referenced(content: AccountContent, id: String): Boolean =
        (listOfNotNull(content.main_card) + content.room_cards.values).any { card -> elementRefs(card).any { it.element == id } }

    fun assemble(readings: Readings, wanted: Set<String>, config: Config): Map<String, Element> = readings.bodies.entries
        .filter { (id, _) -> id.value in wanted && validFor(id.value, config) != null }
        .associate { (id, element) -> id.value to element.copy(id = id.value) }
}
