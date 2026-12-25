package app.fresence.client.collect

import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.model.detectsDnd
import app.fresence.model.scene.TileSize
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.local.v1.Config
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import app.fresence.model.Elements as Registry

const val PHOTO_PREFIX = "photo:"
const val CLIP_PREFIX = "clip:"
const val COMMAND_PREFIX = "cmd_"
const val PUSHED_PREFIX = app.fresence.model.PUSHED_PREFIX
const val DND = "dnd"

private const val INTERVAL_FACTOR = 3
private val intervalScaled = setOf("cpu", "memory", "app", DND, "media", "game")

fun isMedia(id: String): Boolean = id.startsWith(PHOTO_PREFIX) || id.startsWith(CLIP_PREFIX)

// From readings to the elements of this device: what each id lives for, which ids anyone reads, and which rooms
// they go to.
object Elements {
    fun validFor(id: String, config: Config): Duration? {
        if (id.startsWith(COMMAND_PREFIX)) {
            val command = config.commands.firstOrNull { COMMAND_PREFIX + it.id == id } ?: return null
            return command.interval_s.seconds * INTERVAL_FACTOR
        }
        val spec = Registry.spec(id) ?: return null
        if (id !in intervalScaled || config.collect_interval_s == 0) return spec.validFor
        return maxOf(spec.validFor, config.collect_interval_s.seconds * INTERVAL_FACTOR)
    }

    fun references(card: Card): List<ElementRef> {
        val layout = card.layout ?: return emptyList()
        return (layout.row + layout.detail).flatMap { widget ->
            buildList {
                widget.measure?.ref?.let(::add)
                widget.media?.ref?.let(::add)
                widget.game?.ref?.let(::add)
                widget.weather?.ref?.let(::add)
                widget.chess?.ref?.let(::add)
                widget.clock?.ref?.let(::add)
                widget.air?.ref?.let(::add)
                widget.flight?.ref?.let(::add)
                widget.scene?.ref?.let(::add)
                widget.background?.element?.let(::add)
                widget.battery?.devices?.forEach { add(ElementRef(element = "battery", device = it)) }
                widget.computer?.let { computer -> computer.elements.forEach { add(ElementRef(element = it, device = computer.device)) } }
            }
        }
    }

    fun sceneSizes(card: Card, device: DeviceId): Map<String, Set<TileSize>> {
        val layout = card.layout ?: return emptyMap()
        return (layout.row + layout.detail).mapNotNull { widget ->
            val ref = widget.scene?.ref?.takeIf { it.device.size == 0 || it.device == device.bytes } ?: return@mapNotNull null
            ref.element to TileSize(widget.place?.cols ?: 1, widget.place?.rows ?: 1)
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    fun referenced(content: AccountContent, id: String): Boolean =
        (listOfNotNull(content.main_card) + content.room_cards.values).any { card -> references(card).any { it.element == id } }

    // The rooms each non-media element of this device reaches: those whose projected card has a widget naming it
    // with this device or with none. DND is no widget: the card shows it for the person, so every room gets it.
    fun audience(content: AccountContent, rooms: Collection<RoomId>, device: DeviceId, config: Config): Map<String, Set<RoomId>> {
        val reached = mutableMapOf<String, MutableSet<RoomId>>()
        for (room in rooms) {
            for (ref in references(cardFor(content, room))) {
                if (isMedia(ref.element) || (ref.device.size != 0 && ref.device != device.bytes)) continue
                reached.getOrPut(ref.element) { mutableSetOf() }.add(room)
            }
            if (config.detectsDnd) reached.getOrPut(DND) { mutableSetOf() }.add(room)
        }
        return reached
    }

    fun assemble(readings: Readings, wanted: Set<String>, config: Config): Map<String, Element> = readings.bodies.entries
        .filter { (id, _) -> id.value in wanted && validFor(id.value, config) != null }
        .associate { (id, element) -> id.value to element.copy(id = id.value) }
}
