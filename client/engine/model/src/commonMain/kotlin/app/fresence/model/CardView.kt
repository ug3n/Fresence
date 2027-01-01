package app.fresence.model

import app.fresence.model.scene.LookLapse
import app.fresence.model.scene.hasLook
import app.fresence.model.scene.isOfText
import app.fresence.model.scene.lookRefs
import app.fresence.model.scene.lookScene
import app.fresence.model.scene.lookScenes
import app.fresence.model.scene.programRef
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Scene
import fresence.content.v1.Widget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val STALE_HIDE_AFTER: Duration = 24.hours

internal const val BATTERY = "battery"
private const val WEATHER = "weather"
internal const val TIME_ZONE = "time_zone"
const val DND = "dnd"
private val SAME_SONG_LENGTH = 2.seconds
private val LONGEST_WEATHER_REFETCH_GAP = 6.hours
private val CARRIED = listOf(DeviceKind.DEVICE_KIND_TABLET, DeviceKind.DEVICE_KIND_PHONE)
const val PHOTO_PREFIX = "photo:"
const val CLIP_PREFIX = "clip:"
const val ACCESSORY_PREFIX = "accessory:"
const val ACCESSORY_HEADPHONES = "headphones"
const val ACCESSORY_MOUSE = "mouse"
const val BATTERY_READING = ":battery"
const val BATTERY_ROWS_MAX = 4

val BatteryTile.rowCount: Int get() = devices.size + accessories.size

fun isAccessoryBattery(id: String): Boolean = id.startsWith(ACCESSORY_PREFIX) && id.endsWith(BATTERY_READING)

private fun Element.isPost(): Boolean = isPostId(id)

// The expired copy a delete or a move out of a room leaves. It is told by its own stamp, not by the reader's clock,
// which may still be behind that stamp.
fun Element.isWithdrawn(): Boolean {
    val expires = (photo?.expires_at ?: clip?.expires_at)?.toInstant() ?: return false
    val stamped = observed_at?.toInstant() ?: return false
    return expires <= stamped
}

data class PersonCardView(
    val name: AccountName,
    val sealed: SealedView?,
    val dnd: Boolean,
    val row: List<WidgetView>,
    val detail: List<WidgetView>,
    val avatar: Avatar? = null,
    val posts: List<ResolvedElement> = emptyList(),
)

data class SealedView(val note: String, val until: Instant?)

data class WidgetView(
    val widget: Widget,
    val state: WidgetState,
    val device: DeviceLabel?,
    val batteries: List<BatteryRow> = emptyList(),
    val look: Scene? = null,
    val lookSizes: List<Scene> = emptyList(),
)

// An offline row keeps its last reading however old. On the row of an accessory device is the one that reports it,
// with the name of the accessory and no kind.
data class BatteryRow(val device: DeviceLabel, val element: ResolvedElement?, val accessory: ElementId? = null) {
    val key: String get() = listOfNotNull(device.device.bytes.hex(), accessory?.value).joinToString("/")
    private val away: Instant? get() = element?.element?.accessory?.seen_at?.toInstant()
    val offline: Boolean get() = element?.stale == true || away != null
    val lastSeen: Instant? get() = away ?: element?.observedAt
}

// name is set only when the person has two or more devices of the kind; battery rows always carry it.
data class DeviceLabel(val device: DeviceId, val kind: DeviceKind, val name: DeviceName?)

data class ResolvedElement(val device: DeviceId, val element: Element, val observedAt: Instant, val stale: Boolean, val ownerAway: Boolean = false)

enum class HiddenWhy { Unlisted, Revoked }

sealed interface WidgetState {
    // offline: every referenced element is past its validity; lastSeen is the newest observed_at among them.
    data class Shown(val elements: Map<String, ResolvedElement>, val lastSeen: Instant?, val offline: Boolean) : WidgetState

    data object Absent : WidgetState

    data class Hidden(val why: HiddenWhy) : WidgetState

    data object Unknown : WidgetState
}

fun resolveCard(
    sent: Card,
    activeDevices: Set<DeviceId>,
    elementsByDevice: Map<DeviceId, Map<ElementId, Element>>,
    now: Instant,
    avatar: Avatar? = null,
    behind: Set<LookLapse> = emptySet(),
): PersonCardView {
    val card = boundCard(sent)
    val incognito = card.incognito?.takeIf { i -> i.until?.toInstant()?.let { it > now } ?: true }
    if (incognito != null) {
        return PersonCardView(AccountName(card.name), SealedView(incognito.note, incognito.until?.toInstant()), false, emptyList(), emptyList())
    }
    val resolver = Resolver(card, activeDevices, elementsByDevice.mapValues { boundSection(it.value) }, now, behind)
    val layout = card.layout
    return PersonCardView(
        name = AccountName(card.name),
        sealed = null,
        dnd = resolver.dnd(),
        row = layout?.row.orEmpty().map(resolver::widget),
        detail = layout?.detail.orEmpty().map(resolver::widget),
        avatar = avatar,
        posts = resolver.live(),
    )
}

/** `refs` with the device a tile shows at `now` in place of each empty one; null while no device of `devices` has the reading. */
fun boundRefs(refs: List<ElementRef>, devices: List<Device>, elements: Map<DeviceId, Map<ElementId, Element>>, now: Instant): List<ElementRef>? =
    Resolver(Card(devices = devices), devices.mapTo(HashSet()) { DeviceId(it.device_id) }, elements, now, emptySet()).bound(refs)

private class Resolver(
    card: Card,
    private val active: Set<DeviceId>,
    private val elements: Map<DeviceId, Map<ElementId, Element>>,
    private val now: Instant,
    private val behind: Set<LookLapse>,
) {
    private val listed: Map<DeviceId, Device> = card.devices.associateBy { DeviceId(it.device_id) }
    private val eligible: Map<DeviceId, Device> = listed.filterKeys { it in active }
    private val kinds: Map<DeviceKind, Int> = eligible.values.groupingBy { it.kind }.eachCount()

    fun dnd(): Boolean = eligible.keys.any { device ->
        val element = elements[device]?.get(ElementId(DND))
        val until = element?.dnd?.until?.toInstant()
        element != null && !stale(element) && (until == null || until > now)
    }

    fun widget(widget: Widget): WidgetView {
        val held = elements.filterKeys { it in eligible }
        val drawnOver = widget.takeIf { it.hasLook }?.lookRefs
        val rows = drawnOver?.let(::bound)?.takeUnless { rows -> widget.playsMusicOnly() && rows.any { heldAt(it)?.media.isVideo } }
        return plain(widget).copy(look = widget.lookScene(rows, held, now, behind), lookSizes = widget.lookScenes(rows, held, now, behind))
    }

    private fun heldAt(ref: ElementRef): Element? = elements[DeviceId(ref.device)]?.get(ElementId(ref.element))

    fun bound(refs: List<ElementRef>): List<ElementRef>? = refs.map { ref ->
        if (ref.device.size != 0 || ref.isOfText) ref else (pick(ref) as? Pick.Found)?.let { ref.copy(device = it.element.device.bytes) } ?: return null
    }

    private fun plain(widget: Widget): WidgetView {
        if (widget.battery != null) return battery(widget)
        val refs = refsOf(widget)
        val bound = refs?.firstOrNull { it.device.size != 0 }?.device
        val label = bound?.let { labelOf(DeviceId(it)) }
        val state = when {
            refs == null -> WidgetState.Unknown
            widget.photos != null -> posts()
            else -> stateOf(widget, refs.filter { it.element.isNotEmpty() })
        }
        return WidgetView(widget, state, label)
    }

    private fun battery(widget: Widget): WidgetView {
        val battery = widget.battery!!
        val ids = (battery.devices + battery.accessories.map { it.device }).map(::DeviceId)
        val rows = battery.devices.map(::DeviceId).mapNotNull { id ->
            val entry = eligible[id] ?: return@mapNotNull null
            val reading = resolved(id, elements[id]?.get(ElementId(BATTERY)), keepOld = true)?.takeIf { it.element.battery != null }
            BatteryRow(DeviceLabel(id, entry.kind, DeviceName(entry.name).takeIf { !it.isBlank() }), reading)
        } + battery.accessories.mapNotNull(::accessory)
        val found = rows.mapNotNull { row -> row.element?.let { row.key to it } }.toMap()
        val state = when {
            rows.isEmpty() -> WidgetState.Hidden(if (ids.any { it !in active }) HiddenWhy.Revoked else HiddenWhy.Unlisted)
            found.isEmpty() -> WidgetState.Absent
            else -> WidgetState.Shown(found, rows.mapNotNull { it.lastSeen }.maxOrNull(), rows.all { it.element == null || it.offline })
        }
        return WidgetView(widget, state, null, rows)
    }

    private fun accessory(ref: ElementRef): BatteryRow? {
        val phone = DeviceId(ref.device)
        val id = ElementId(ref.element)
        if (phone !in eligible) return null
        val reading = resolved(phone, elements[phone]?.get(id), keepOld = true)?.takeIf { it.element.accessory != null }
        val name = DeviceName(reading?.element?.accessory?.name.orEmpty()).takeIf { !it.isBlank() }
        return BatteryRow(DeviceLabel(phone, DeviceKind.DEVICE_KIND_UNSPECIFIED, name), reading, id)
    }

    // A series tile shows the live posts of every listed device, newest first; a post past its expiry is gone at once.
    private fun posts(): WidgetState {
        val live = live()
        return WidgetState.Shown(live.associateBy { it.element.id }, live.maxOfOrNull { it.observedAt }, offline = false)
    }

    fun live(): List<ResolvedElement> = newestCopyOfEachPost()
        .filterNot { it.element.isWithdrawn() || it.stale || it.expiredAt(now) }
        .sortedByDescending { it.postedAt() }

    private fun newestCopyOfEachPost(): List<ResolvedElement> = eligible.keys
        .flatMap { device -> elements[device].orEmpty().values.filter { it.isPost() && it.hasBody() }.mapNotNull { resolved(device, it) } }
        .groupBy { it.element.id }
        .map { (_, copies) -> copies.maxBy { it.observedAt } }

    private fun stateOf(widget: Widget, refs: List<ElementRef>): WidgetState {
        var hidden: HiddenWhy? = null
        var unknownBody = false
        val found = LinkedHashMap<String, ResolvedElement>()
        for (ref in refs) {
            when (val pick = pick(ref, keepOld = widget.scene != null || widget.program != null)) {
                is Pick.Hidden -> hidden = hidden ?: pick.why
                is Pick.Found -> when {
                    !pick.element.element.hasBody() -> unknownBody = true
                    widget.playsMusicOnly() && pick.element.element.media.isVideo -> Unit
                    else -> found[ref.element] = pick.element
                }
                Pick.Missing -> Unit
            }
        }
        widget.background?.element?.takeIf { it.element.isNotEmpty() }?.let { ref ->
            (pick(ref) as? Pick.Found)?.takeIf { it.element.element.hasBody() }?.let { found.getOrPut(ref.element) { it.element } }
        }
        if (widget.clock != null) {
            val place = found[TIME_ZONE]?.let { zone -> weatherAt(zone, onlyItsDevice = refs.any { it.device.size != 0 }) }
            if (place != null) found[WEATHER] = place
        }
        return when {
            hidden != null -> WidgetState.Hidden(hidden)
            unknownBody -> WidgetState.Unknown
            refs.isNotEmpty() && found.isEmpty() -> WidgetState.Absent
            else -> WidgetState.Shown(found, found.values.maxOfOrNull { it.observedAt }, found.isNotEmpty() && found.values.all { it.stale })
        }
    }

    private fun pick(ref: ElementRef, keepOld: Boolean = false): Pick {
        val id = ElementId(ref.element)
        if (ref.device.size != 0) {
            val device = DeviceId(ref.device)
            return when {
                device !in active -> Pick.Hidden(HiddenWhy.Revoked)
                device !in listed -> Pick.Hidden(HiddenWhy.Unlisted)
                else -> resolved(device, elements[device]?.get(id), keepOld)?.let { Pick.Found(it) } ?: Pick.Missing
            }
        }
        val chosen = chosen(eligible.keys.mapNotNull { device -> resolved(device, elements[device]?.get(id), keepOld) })
        return chosen?.let { Pick.Found(it) } ?: Pick.Missing
    }

    // Copies of one playback may not be ordered by observed_at: devices that publish in turn would swap the tile.
    private val preference: Comparator<ResolvedElement> =
        compareBy<ResolvedElement>({ it.isPlaying() }, { !it.stale }, { !it.element.media?.art_url.isNullOrEmpty() })
            .thenBy { CARRIED.indexOf(eligible[it.device]?.kind) }
            .thenBy { it.element.media?.position_at?.toInstant() }
            .thenByDescending { it.device.bytes }

    private fun currentForecast(readings: List<ResolvedElement>): ResolvedElement? {
        val live = readings.filter { !it.stale && it.element.weather != null }
        val newest = live.maxOfOrNull { it.fetchedAt() } ?: return null
        return live.filter { newest - it.fetchedAt() <= LONGEST_WEATHER_REFETCH_GAP }.maxWith(preference)
    }

    private fun weatherAt(zone: ResolvedElement, onlyItsDevice: Boolean): ResolvedElement? {
        val offset = zone.element.time_zone?.utc_offset_s
        val there = if (onlyItsDevice) {
            listOf(zone.device)
        } else {
            eligible.keys.filter { elements[it]?.get(ElementId(TIME_ZONE))?.time_zone?.utc_offset_s == offset }
        }
        return chosen(there.mapNotNull { resolved(it, elements[it]?.get(ElementId(WEATHER))) }.filter { it.element.weather != null })
    }

    private fun chosen(readings: List<ResolvedElement>): ResolvedElement? {
        currentForecast(readings)?.let { return it }
        val playbacks = playbacksOf(readings).map { same ->
            val shown = same.maxWith(preference)
            val asCurrent = same.filter { it.isPlaying() == shown.isPlaying() && it.stale == shown.stale }
            Playback(shown, happenedAt = asCurrent.maxOf { it.happenedAt() })
        }
        return playbacks.maxWithOrNull(
            compareBy<Playback>({ it.shown.isPlaying() }, { it.shown.element.media != null || !it.shown.stale }, { it.happenedAt })
                .thenBy(preference) { it.shown },
        )?.shown
    }

    private fun resolved(device: DeviceId, element: Element?, keepOld: Boolean = false): ResolvedElement? {
        val observed = element?.observed_at?.toInstant() ?: return null
        val expires = observed + validFor(element)
        if (!keepOld && now >= expires + STALE_HIDE_AFTER) return null
        return ResolvedElement(device, element, observed, stale = now >= expires)
    }

    private fun stale(element: Element): Boolean {
        val observed = element.observed_at?.toInstant() ?: return true
        return now >= observed + validFor(element)
    }

    private fun validFor(element: Element): Duration = element.valid_for?.let { it.getSeconds().seconds + it.getNano().nanoseconds } ?: Duration.ZERO

    private fun labelOf(device: DeviceId): DeviceLabel? {
        val entry = eligible[device] ?: return null
        val byName = (kinds[entry.kind] ?: 0) >= 2 && entry.name.isNotEmpty()
        return DeviceLabel(device, entry.kind, DeviceName(entry.name).takeIf { byName })
    }
}

private fun ResolvedElement.isPlaying(): Boolean = !stale && element.media?.let { it.playing && it.title.isNotEmpty() } == true

// A publish may date an unchanged forecast again, so observed_at can be far later than the fetch.
private fun ResolvedElement.fetchedAt(): Instant {
    val firstHour = element.weather?.hours?.firstOrNull()?.at?.toInstant() ?: return observedAt
    return minOf(firstHour, observedAt)
}

private class Playback(val shown: ResolvedElement, val happenedAt: Instant)

private fun playbacksOf(readings: List<ResolvedElement>): List<List<ResolvedElement>> {
    val playbacks = mutableListOf<MutableList<ResolvedElement>>()
    for (reading in readings.sortedWith(compareBy<ResolvedElement> { it.element.media?.length == null }.thenBy { it.device.bytes })) {
        val media = reading.element.media
        val same = media?.let { playbacks.firstOrNull { other -> other.first().element.media?.sameSongAs(media) == true } }
        if (same != null) same += reading else playbacks += mutableListOf(reading)
    }
    return playbacks
}

// Not the artist: players of one song spell it differently or leave it out.
private fun Media.sameSongAs(other: Media): Boolean {
    if (title.isEmpty() || title != other.title || kind != other.kind) return false
    val mine = length?.toDuration() ?: return true
    val theirs = other.length?.toDuration() ?: return true
    return (mine - theirs).absoluteValue <= SAME_SONG_LENGTH
}

// A reading repeated unchanged gets a new observed_at, so devices are ordered by when the playback or game itself last changed.
private fun ResolvedElement.happenedAt(): Instant {
    val media = element.media ?: return element.game?.started_at?.toInstant() ?: observedAt
    val changedAt = when {
        media.title.isEmpty() -> media.recent.firstOrNull()?.ended_at
        media.playing && stale -> null
        else -> media.position_at
    }
    return changedAt?.toInstant() ?: observedAt
}

private sealed interface Pick {
    data class Found(val element: ResolvedElement) : Pick

    data class Hidden(val why: HiddenWhy) : Pick

    data object Missing : Pick
}

// The elements a widget shows, or null when the widget kind is unknown to this client.
private fun refsOf(widget: Widget): List<ElementRef>? {
    val computer = widget.computer
    val battery = widget.battery
    return when {
        widget.measure != null -> listOfNotNull(widget.measure.ref)
        battery != null -> battery.devices.map { ElementRef(element = BATTERY, device = it) } + battery.accessories
        computer != null -> computer.elements.map { ElementRef(element = it, device = computer.device) }
        widget.media != null -> listOfNotNull(widget.media.ref)
        widget.game != null -> listOfNotNull(widget.game.ref)
        widget.weather != null -> listOfNotNull(widget.weather.ref)
        widget.chess != null -> listOfNotNull(widget.chess.ref)
        widget.clock != null -> listOfNotNull(widget.clock.ref)
        widget.air != null -> listOfNotNull(widget.air.ref)
        widget.flight != null -> listOfNotNull(widget.flight.ref)
        widget.scene != null || widget.program != null -> listOfNotNull(widget.programRef)
        widget.photos != null || widget.image != null || widget.text != null || widget.season != null -> emptyList()
        else -> null
    }
}

private val Media?.isVideo: Boolean get() = this?.kind == MediaKind.MEDIA_KIND_VIDEO

private fun Widget.playsMusicOnly(): Boolean = media != null && forms.firstNotNullOfOrNull {
    when (it) {
        Form.FORM_VINYL, Form.FORM_SLEEVE -> true
        Form.FORM_PLAYER, Form.FORM_COVER, Form.FORM_POSTER, Form.FORM_WAVE -> false
        else -> null
    }
} == true

private fun ResolvedElement.expiredAt(now: Instant): Boolean = (element.photo?.expires_at ?: element.clip?.expires_at)?.toInstant()?.let { now >= it } == true

private fun ResolvedElement.postedAt(): Instant = (element.photo?.posted_at ?: element.clip?.posted_at)?.toInstant() ?: observedAt

internal fun Element.hasBody(): Boolean = listOf(
    battery, load, storage, uptime, steps, sleep, app, media, game, weather, chess, time_zone, dnd, photo, clip, value_, air, flight, refreshed, scene,
    accessory,
).any { it != null }
