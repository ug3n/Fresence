package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.local.v1.Config
import okio.ByteString

fun elementRefs(card: Card): List<ElementRef> {
    val layout = card.layout ?: return emptyList()
    val charged = card.batteryDevices()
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
            widget.battery?.accessories?.filterTo(this) { it.device in charged }
            widget.computer?.let { computer -> computer.elements.forEach { add(ElementRef(element = it, device = computer.device)) } }
        }
    }
}

// The devices whose charge this card shows; an accessory is on the card only next to the charge of its device.
internal fun Card.batteryDevices(): Set<ByteString> = layout?.let { it.row + it.detail }.orEmpty().flatMapTo(mutableSetOf()) { it.battery?.devices.orEmpty() }

// The rooms each non-media element of this device reaches: those whose projected card has a widget naming it
// with this device or with none. DND is no widget: the card shows it for the person, so every room gets it.
fun audience(content: AccountContent, rooms: Collection<RoomId>, device: DeviceId, config: Config): Map<String, Set<RoomId>> {
    val reached = mutableMapOf<String, MutableSet<RoomId>>()
    for (room in rooms) {
        for (ref in elementRefs(cardFor(content, room))) {
            if (isPostId(ref.element) || (ref.device.size != 0 && ref.device != device.bytes)) continue
            reached.getOrPut(ref.element) { mutableSetOf() }.add(room)
        }
        if (config.detectsDnd) reached.getOrPut(DND) { mutableSetOf() }.add(room)
    }
    return reached
}

fun isPostId(id: String): Boolean = id.startsWith(PHOTO_PREFIX) || id.startsWith(CLIP_PREFIX)
