package app.fresence.client.delivery.publish

import app.fresence.client.collect.PUSHED_PREFIX
import app.fresence.client.collect.isMedia
import app.fresence.client.crypto.durationOf
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.pushed.expiresAt
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SectionContent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal val LIVE_BELOW = 1.hours
private val LONGEST_PUSHED_COPY = 24.hours

// until: set for a pushed value only, the instant the value itself expires.
internal class Entry(val element: Element, val audience: Set<RoomId>, val observed: Boolean, val until: Instant? = null)

internal fun pushedEntry(now: Instant, id: String, stored: Element, audience: Set<RoomId>): Entry {
    val until = stored.expiresAt ?: Instant.DISTANT_FUTURE
    val asSet = Element(id = id, value_ = stored.value_).standing(instantOf(checkNotNull(stored.observed_at)), until)
    return Entry(if (asSet.liveAt(now)) asSet else asSet.standing(now, until), audience, observed = false, until = until)
}

private fun Element.standing(from: Instant, until: Instant) =
    copy(observed_at = wireOf(from), valid_for = wireDuration(minOf(until - from, LONGEST_PUSHED_COPY)))

private fun pushedStamp(now: Instant, until: Instant, element: Element, previous: Element): Element {
    val held = checkNotNull(previous.expiry)
    return when {
        until < held -> element
        until == held || held - now > previous.validity / 2 -> previous
        checkNotNull(element.expiry) > held -> element
        else -> element.standing(now, until)
    }
}

internal val Element.validity: Duration get() = valid_for?.let(::durationOf) ?: Duration.ZERO

internal val Element.expiry: Instant? get() = observed_at?.let { instantOf(it) + validity }

internal fun Element.liveAt(now: Instant): Boolean = expiry?.let { it > now } ?: false

// What a logged section still shows or has to withdraw; with nothing of it left the section is not written again.
internal fun SectionContent.standing(now: Instant): List<Element> = elements.filter { it.liveAt(now) || it.id.startsWith(PUSHED_PREFIX) }

private fun Element.bodyOnly() = copy(observed_at = null, valid_for = null)

internal fun Content.unstamped(): Content {
    val blank = SceneDrawing()
    return copy(
        section = section?.let { it.copy(elements = it.elements.map { element -> element.bodyOnly() }) },
        scene = scene?.copy(rev = blank.rev, observed_at = null, state = blank.state),
        scene_patch = scene_patch?.copy(rev = blank.rev, observed_at = null, state = blank.state),
    )
}

// The section this device writes into each room: the live elements whose audience holds the room. A room is written when
// its element set changed against the section the log holds. An unchanged element keeps the observed_at it was written
// with, so a rewrite never claims a reading that was not made. A post is no reading: its stamp says when the person last
// chose its rooms and has to outrank a withdrawal of another own device, read or not. A forced room is written again as
// it is, and so is a room where another section is still queued: it would be sent later with what is no longer shown.
// A section whose elements all expired is left as it is, unless it holds a pushed value: that one is withdrawn.
internal fun plan(
    now: Instant,
    entries: List<Entry>,
    published: Map<RoomId, SectionContent>,
    forced: Set<RoomId> = emptySet(),
    queued: Map<RoomId, SectionContent> = emptyMap(),
): Map<RoomId, SectionContent> {
    val live = entries.filter { it.element.liveAt(now) }
    val rooms = live.flatMapTo(mutableSetOf()) { it.audience } + published.keys + queued.keys
    val logged = rooms.associateWith { room -> published[room]?.standing(now).orEmpty().associateBy { it.id } }
    val renewed = live.filterTo(mutableSetOf()) { entry -> entry.audience.any { entry.isDue(now, logged[it]?.get(entry.element.id)) } }
    return rooms.mapNotNull { room ->
        val previous = logged.getValue(room)
        val stamped = live.filter { room in it.audience }.sortedBy { it.element.id }
            .map { stampFor(now, it, previous[it.element.id], renew = it in renewed) }
        val unchanged = previous.keys == stamped.map { it.id }.toSet() && stamped.all { previous[it.id] == it }
        val wanted = SectionContent(elements = stamped)
        val overtaken = queued[room].let { it != null && it != wanted && it != published[room] }
        if (unchanged && !overtaken && (room !in forced || stamped.isEmpty())) null else room to wanted
    }.toMap()
}

private fun Element.isChosenAfter(written: Element): Boolean =
    isMedia(id) && instantOf(checkNotNull(observed_at)) > instantOf(checkNotNull(written.observed_at))

private fun Entry.isDue(now: Instant, previous: Element?): Boolean = observed && until == null && previous != null &&
    previous.bodyOnly() == element.bodyOnly() && now - instantOf(checkNotNull(previous.observed_at)) >= element.validity / 2

private fun stampFor(now: Instant, entry: Entry, previous: Element?, renew: Boolean): Element {
    val element = entry.element
    if (renew) return element.copy(observed_at = wireOf(now))
    if (previous == null || previous.bodyOnly() != element.bodyOnly() || element.isChosenAfter(previous)) return element
    return entry.until?.let { pushedStamp(now, it, element, previous) } ?: previous
}

internal fun List<Entry>.show(room: RoomId, section: SectionContent): Boolean {
    val shown = filter { room in it.audience }.mapTo(mutableSetOf()) { it.element.bodyOnly() }
    return section.elements.all { it.bodyOnly() in shown }
}

internal fun List<Entry>.reach(room: RoomId, section: SectionContent): Boolean =
    filter { room in it.audience }.mapTo(mutableSetOf()) { it.element.id }.containsAll(section.elements.map { it.id })

// Only a row equal to the logged section may go. Any other may have reached the server, and dropping it drops the one
// record of what the room was sent.
internal suspend fun ContentWriter.dropRepeats(
    queued: Map<RoomId, SectionContent>,
    logged: Map<RoomId, SectionContent>,
    stillShown: (RoomId, Content) -> Boolean,
    resend: (RoomId) -> Unit,
): Boolean {
    val spent = queued.filter { (room, section) -> section == logged[room] && !stillShown(room, Content(section = section)) }
    if (spent.isNotEmpty()) removeRows { row -> spent[RoomId(row.group)]?.let { it == Content.ADAPTER.decode(row.content).section } ?: false }
    spent.keys.forEach(resend)
    return spent.isNotEmpty()
}
