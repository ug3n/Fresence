package app.fresence.client.delivery.publish

import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.wire
import fresence.content.v1.Element
import fresence.errors.v1.ErrorReason
import fresence.local.v1.Outbox
import fresence.local.v1.WantedMedia
import kotlin.time.Instant

internal fun Outbox.withMedia(key: String, element: Element, rooms: Set<RoomId>, upload: String?, update: ((WantedMedia) -> WantedMedia)?): Outbox {
    val input = WantedMedia(key, element, rooms.map { it.bytes })
    val current = media.firstOrNull { it.key == key }
    if (update != null && current == null && media.any { it.element?.id == element.id }) {
        throw ClientError.NotFound(ErrorReason.ERROR_REASON_MEDIA_NOT_FOUND.wire)
    }
    val next = (update?.invoke(current ?: input) ?: input).let { it.copy(refusals = it.refusals.filter { refusal -> refusal.room in it.rooms }) }
    return copy(media = media.filterNot { it.key == key } + next, uploads = uploads.filterNot { it.id == upload })
}

internal fun Outbox.replacingMedia(keys: Set<String>, next: WantedMedia): Outbox = copy(media = media.filterNot { it.key in keys } + next)

internal fun Outbox.withPostsWithdrawn(posts: Set<String>, expired: (Element) -> Element): Outbox {
    val moved = media.map { wanted ->
        val element = wanted.element
        if (wanted.key !in posts || element == null) wanted else wanted.copy(key = withdrawnKey(element.id), element = expired(element))
    }
    val merged = moved.groupBy { it.key }.values.map { copies ->
        copies.maxBy { checkNotNull(it.element?.observed_at) }.copy(rooms = copies.flatMap { it.rooms }.distinct())
    }
    return copy(media = merged)
}

internal fun Outbox.withoutExpiredMedia(now: Instant): Outbox {
    val droppable = droppableMedia().filterNot { it.element?.liveAt(now) == true }.toSet()
    return copy(media = media.filterNot { it in droppable })
}

internal fun Outbox.nextMediaExpiry(): Instant? = droppableMedia().minOfOrNull { it.element?.expiry ?: Instant.DISTANT_PAST }

private fun Outbox.droppableMedia(): List<WantedMedia> {
    val pending = media_ops.map { it.media_id }.toSet()
    return media.filterNot { (it.element?.photo?.media_id ?: it.element?.clip?.media_id) in pending }
}
