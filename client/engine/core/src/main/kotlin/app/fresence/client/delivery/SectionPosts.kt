package app.fresence.client.delivery

import app.fresence.client.collect.isMedia
import app.fresence.client.crypto.instantOf
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.Outbox
import fresence.local.v1.Refusal
import fresence.local.v1.RoomRefusal
import fresence.local.v1.WantedMedia
import okio.ByteString
import kotlin.time.Instant

private val Element.expiresAt: Instant? get() = (photo?.expires_at ?: clip?.expires_at)?.let(::instantOf)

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

// A queued section that carries the post may have arrived with its answer lost.
internal fun Outbox.roomsHaving(post: String, logged: Set<ByteString>): Set<ByteString> =
    logged + writes.filter { row -> Content.ADAPTER.decode(row.content).section?.postIds().orEmpty().contains(post) }.map { it.group }

// The rooms that refused the post and cannot have it: an expired copy would be what delivers it there.
internal fun Outbox.roomsWithout(post: String, logged: Set<ByteString>): Set<ByteString> {
    val refusing = media.firstOrNull { it.key == post }?.refusals.orEmpty().mapTo(mutableSetOf()) { it.room }
    return refusing - roomsHaving(post, logged)
}
