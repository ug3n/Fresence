package app.fresence.client.delivery

import app.fresence.client.collect.isMedia
import app.fresence.client.crypto.instantOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.lists
import app.fresence.client.store.OutboxStore
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.Outbox
import fresence.local.v1.Refusal
import fresence.local.v1.RoomRefusal
import fresence.local.v1.WantedMedia
import okio.ByteString
import kotlin.time.Instant

internal val Element.expiresAt: Instant? get() = (photo?.expires_at ?: clip?.expires_at)?.let(::instantOf)

// The expired copy a room a post was moved out of keeps until it ages out.
internal fun Element.isWithdrawn(): Boolean = expiresAt?.let { it <= instantOf(checkNotNull(observed_at)) } ?: false

private fun SectionContent.posts(): List<Element> = elements.filter { isMedia(it.id) && !it.isWithdrawn() }

private fun SectionContent.postIds(): Set<String> = posts().mapTo(mutableSetOf()) { it.id }

internal fun Outbox.stillWants(room: ByteString, section: SectionContent, now: Instant): Boolean = section.posts().all { post ->
    media.any { it.key == post.id && room in it.rooms } && post.expiresAt?.let { it > now } != false
}

internal fun WantedMedia.refusedIn(room: ByteString): Boolean = refusals.any { it.room == room }

internal fun Outbox.hasPostNotRefused(room: ByteString, section: SectionContent): Boolean =
    section.postIds().let { ids -> media.any { it.key in ids && !it.refusedIn(room) } }

internal fun Outbox.withAnswer(room: ByteString, section: SectionContent, refusal: Refusal?): Outbox {
    val ids = section.postIds()
    return copy(
        media = media.map { wanted ->
            if (wanted.key !in ids || room !in wanted.rooms) return@map wanted
            wanted.copy(refusals = wanted.refusals.filterNot { it.room == room } + listOfNotNull(refusal?.let { RoomRefusal(room, it) }))
        },
    )
}

internal fun Outbox.withPostsRefused(room: ByteString, section: SectionContent, logged: SectionContent?, refusal: Refusal): Outbox {
    val delivered = logged?.postIds().orEmpty()
    return withAnswer(room, section.copy(elements = section.elements.filterNot { it.id in delivered }), refusal)
}

// A queued section is compared with the outbox right before it leaves, and another own device may have taken its post
// back in any room of the post.
internal fun Outbox.withRoomsOfQueuedPosts(groups: Collection<ByteString>): Collection<ByteString> {
    val queued = writes.filter { it.group in groups }
        .flatMapTo(mutableSetOf()) { row -> Content.ADAPTER.decode(row.content).section?.postIds().orEmpty() }
    return (groups + media.filter { it.key in queued }.flatMap { it.rooms }).distinct()
}

internal suspend fun OutboxStore.applyWithdrawals(store: ContentStore, me: IdentityState.Ready?, rooms: Set<RoomId>) {
    val box = state.value
    if (me == null || box.media.none { it.key == it.element?.id }) return
    val others = store.sectionsOfOtherDevices(me, rooms)
    if (box.withoutWithdrawn(others) != box) edit { it.withoutWithdrawn(others) }
}

private fun ContentStore.sectionsOfOtherDevices(me: IdentityState.Ready, rooms: Set<RoomId>): List<Map<ByteString, SectionContent>> =
    rooms.flatMap { all(it.bytes) }
        .filter { it.key == SECTION_KEY && it.author == me.account && it.device != me.device && me.chains.lists(me.account, it.device) }
        .groupBy { it.device }
        .values.map { held -> held.mapNotNull { written -> written.content.section?.let { written.group to it } }.toMap() }

internal fun Outbox.withoutWithdrawn(others: List<Map<ByteString, SectionContent>>): Outbox {
    val deleted = others.flatMap { it.values }.flatMap { it.elements }.filter { it.deleted }.mapTo(mutableSetOf()) { it.id }
    return copy(
        media = media.mapNotNull { wanted ->
            val mine = wanted.element?.takeIf { it.id == wanted.key } ?: return@mapNotNull wanted
            if (mine.id in deleted) return@mapNotNull null
            val roomsAt = instantOf(checkNotNull(wanted.rooms_at ?: mine.observed_at))
            val left = others.fold(wanted.rooms) { rooms, device -> rooms.keptBy(device, mine.id, since = roomsAt) }
            when {
                left == wanted.rooms -> wanted
                left.isEmpty() -> null
                else -> wanted.copy(rooms = left, refusals = wanted.refusals.filter { it.room in left })
            }
        },
    )
}

// Only a withdrawal takes a room off: a notify restamps just the rooms its device saw, so a missing copy says nothing.
// A device that keeps the post in none of these rooms deleted it or moved it elsewhere.
private fun List<ByteString>.keptBy(device: Map<ByteString, SectionContent>, post: String, since: Instant): List<ByteString> {
    val newer = device.mapNotNull { (room, section) ->
        section.elements.firstOrNull { it.id == post && it.stampedAfter(since) }?.let { room to it }
    }.toMap()
    if (newer.values.none { it.isWithdrawn() }) return this
    if (none { newer[it]?.isWithdrawn() == false }) return emptyList()
    return filter { newer[it]?.isWithdrawn() != true }
}

private fun Element.stampedAfter(time: Instant): Boolean = observed_at?.let { instantOf(it) > time } ?: false

// A queued section that carries the post may have arrived with its answer lost.
internal fun Outbox.roomsHaving(post: String, logged: Set<ByteString>): Set<ByteString> =
    logged + writes.filter { row -> Content.ADAPTER.decode(row.content).section?.postIds().orEmpty().contains(post) }.map { it.group }

// The rooms that refused the post and cannot have it: an expired copy would be what delivers it there.
internal fun Outbox.roomsWithout(post: String, logged: Set<ByteString>): Set<ByteString> {
    val refusing = media.firstOrNull { it.key == post }?.refusals.orEmpty().mapTo(mutableSetOf()) { it.room }
    return refusing - roomsHaving(post, logged)
}
