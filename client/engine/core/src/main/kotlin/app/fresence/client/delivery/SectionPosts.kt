package app.fresence.client.delivery

import app.fresence.client.collect.isMedia
import app.fresence.client.crypto.instantOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.lists
import app.fresence.client.store.OutboxStore
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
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

internal fun SectionContent.postIds(): Set<String> = posts().mapTo(mutableSetOf()) { it.id }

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

internal fun Outbox.withPostsRefused(
    sections: Map<RoomId, SectionContent>,
    logged: Map<RoomId, SectionContent>,
    others: List<Map<ByteString, SectionContent>>,
    refusal: Refusal,
): Outbox = sections.entries.fold(this) { box, (room, section) ->
    val there = others.mapNotNull { it[room.bytes] }
    val delivered = logged[room]?.posts().orEmpty().filterNot { it.isTakenOut(there) }.mapTo(mutableSetOf()) { it.id }
    box.withAnswer(room.bytes, section.copy(elements = section.elements.filterNot { it.id in delivered }), refusal)
}

private fun Element.isTakenOut(others: List<SectionContent>): Boolean =
    others.flatMap { it.elements }.any { it.id == id && it.isWithdrawn() && it.stampedAfter(instantOf(checkNotNull(observed_at))) }

internal fun List<Map<ByteString, SectionContent>>.copiesOf(post: String): List<Element> =
    flatMap { it.values }.flatMap { it.elements }.filter { it.id == post }

// Returns the posts another own device took out of a room without a sign of where it keeps them.
internal suspend fun OutboxStore.applyWithdrawals(
    store: ContentStore,
    me: IdentityState.Ready?,
    rooms: Set<RoomId>,
    conclude: (WantedMedia) -> Boolean = { false },
): Set<String> {
    val box = state.value
    if (me == null || box.media.none { it.isPost() }) return emptySet()
    val others = store.sectionsOfOtherDevices(me, rooms)
    if (box.withoutWithdrawn(others, conclude) != box) edit { it.withoutWithdrawn(others, conclude) }
    return state.value.doubtful(others)
}

internal fun ContentStore.sectionsOfOtherDevices(me: IdentityState.Ready, rooms: Set<RoomId>): List<Map<ByteString, SectionContent>> =
    sectionsOf(me.account, rooms)
        .filter { it.device != me.device && me.chains.lists(me.account, it.device) }
        .groupBy { it.device }
        .values.map { held -> held.mapNotNull { written -> written.content.section?.let { written.group to it } }.toMap() }

private fun ContentStore.sectionsOf(account: AccountId, rooms: Set<RoomId>): List<Written> =
    rooms.flatMap { all(it.bytes) }.filter { it.key == SECTION_KEY && it.author == account }

internal fun ContentStore.sectionsOfDevice(account: AccountId, device: DeviceId, rooms: Set<RoomId>): Map<RoomId, SectionContent> =
    sectionsOf(account, rooms).filter { it.device == device }.mapNotNull { held -> held.content.section?.let { RoomId(held.group) to it } }.toMap()

internal fun ContentStore.roomsOfPosts(account: AccountId, rooms: Set<RoomId>): Map<String, Set<ByteString>> = sectionsOf(account, rooms)
    .flatMap { held -> held.content.section?.elements.orEmpty().filter { isMedia(it.id) }.map { it.id to held.group } }
    .groupBy({ it.first }, { it.second })
    .mapValues { it.value.toSet() }

private fun WantedMedia.isPost(): Boolean = key == element?.id

// A withdrawal takes its own room off at once. A device that keeps the post in none of the rooms left deleted it or moved
// it elsewhere, which is known only once every room of the post is read: `conclude` says for which posts it is.
internal fun Outbox.withoutWithdrawn(others: List<Map<ByteString, SectionContent>>, conclude: (WantedMedia) -> Boolean = { false }): Outbox {
    val deleted = others.flatMap { it.values }.flatMap { it.elements }.filter { it.deleted }.mapTo(mutableSetOf()) { it.id }
    return copy(
        media = media.mapNotNull { wanted ->
            if (!wanted.isPost()) return@mapNotNull wanted
            if (wanted.key in deleted) return@mapNotNull null
            val left = wanted.withoutWithdrawnRooms(others)
            when {
                left.isDoubtful(others) && conclude(wanted) -> null
                left.rooms == wanted.rooms -> wanted
                left.rooms.isEmpty() -> null
                else -> left
            }
        },
    )
}

internal fun Outbox.doubtful(others: List<Map<ByteString, SectionContent>>): Set<String> =
    media.filter { it.isPost() && it.withoutWithdrawnRooms(others).isDoubtful(others) }.mapTo(mutableSetOf()) { it.key }

internal fun WantedMedia.withoutWithdrawnRooms(others: List<Map<ByteString, SectionContent>>): WantedMedia {
    val withdrawn = others.flatMapTo(mutableSetOf()) { device -> newerCopies(device).filterValues { it.isWithdrawn() }.keys }
    return copy(rooms = rooms - withdrawn, refusals = refusals.filter { it.room !in withdrawn })
}

private fun WantedMedia.isDoubtful(others: List<Map<ByteString, SectionContent>>): Boolean = rooms.isNotEmpty() && others.any { device ->
    val newer = newerCopies(device)
    newer.values.any { it.isWithdrawn() } && rooms.none { newer[it]?.isWithdrawn() == false }
}

private fun WantedMedia.newerCopies(device: Map<ByteString, SectionContent>): Map<ByteString, Element> {
    val roomsAt = instantOf(checkNotNull(rooms_at ?: element?.observed_at))
    return device.mapNotNull { (room, section) ->
        section.elements.firstOrNull { it.id == key && it.stampedAfter(roomsAt) }?.let { room to it }
    }.toMap()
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

// The posts of a planned section that change a copy some own device already wrote or queued.
internal fun Outbox.changedPosts(planned: Map<RoomId, SectionContent>, logged: Map<RoomId, SectionContent>, inLogs: () -> Set<String>): Set<String> {
    val changed = planned.flatMapTo(mutableSetOf()) { (room, section) -> (section.posts() - logged[room]?.elements.orEmpty().toSet()).map { it.id } }
    if (changed.isEmpty()) return emptySet()
    val queued = writes.flatMapTo(mutableSetOf()) { row -> Content.ADAPTER.decode(row.content).section?.postIds().orEmpty() }
    val known = queued + inLogs()
    return changed.filterTo(mutableSetOf()) { it in known }
}

internal fun Map<RoomId, SectionContent>.holdingBack(
    posts: Set<String>,
    logged: Map<RoomId, SectionContent>,
    owed: Set<RoomId> = emptySet(),
): Map<RoomId, SectionContent> {
    if (posts.isEmpty()) return this
    return mapNotNull { (room, section) ->
        val before = logged[room]?.elements.orEmpty().associateBy { it.id }
        val kept = section.elements.mapNotNull { if (it.id in posts && !it.isWithdrawn()) before[it.id] else it }
        val onlyHeldBack = kept != section.elements && kept.toSet() == before.values.toSet()
        val leavesOutNew = section.elements.any { it.id in posts && !it.isWithdrawn() && it.id !in before }
        if (onlyHeldBack && (room !in owed || leavesOutNew)) null else room to section.copy(elements = kept)
    }.toMap()
}

// Whoever reads a withdrawal then finds the copy that says where the post went.
internal fun Map<RoomId, SectionContent>.withdrawalsLast(logged: Map<RoomId, SectionContent>): List<Pair<RoomId, SectionContent>> =
    toList().sortedBy { (room, section) -> (section.elements - logged[room]?.elements.orEmpty().toSet()).any { it.isWithdrawn() } }

// Without the rooms where another section is queued over the given one: only a new write replaces that row.
internal fun Map<RoomId, SectionContent>.notQueuedOver(outbox: Outbox): Map<RoomId, SectionContent> {
    val queued = outbox.queuedSections()
    return filter { (room, section) -> queued[room].let { it == null || it == section } }
}

internal fun Outbox.queuedSections(): Map<RoomId, SectionContent> = writes.filter { it.refused == null }
    .mapNotNull { row -> Content.ADAPTER.decode(row.content).section?.let { RoomId(row.group) to it } }.toMap()

internal fun Outbox.sectionRows(room: RoomId): List<ContentWrite> =
    writes.filter { it.refused == null && it.group == room.bytes && Content.ADAPTER.decode(it.content).section != null }
