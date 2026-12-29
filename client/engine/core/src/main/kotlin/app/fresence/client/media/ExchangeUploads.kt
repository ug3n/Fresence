package app.fresence.client.media

import app.fresence.client.crypto.durationOf
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.objectKey
import app.fresence.client.store.refusalOf
import app.fresence.model.ClientError
import app.fresence.model.MediaRef
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.wire
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.errors.v1.ErrorReason
import fresence.local.v1.ContentWrite
import fresence.local.v1.Outbox
import fresence.local.v1.PendingExchange
import fresence.local.v1.PendingUpload
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Instant

internal const val EXCHANGE_PHOTO_SIDE = 1280
internal const val UPLOAD_ID_BYTES = 8

// Until its upload ends, a photo is named by the id of the upload; the server's ids are 16 bytes.
internal val MediaRef.waitsForUpload: Boolean get() = id.bytes.size == UPLOAD_ID_BYTES

internal const val REASON_EXCHANGE_UNSUPPORTED = "exchange_unsupported"
internal const val REASON_EXCHANGE_QUEUED = "exchange_queued"

internal val PendingExchange.gone: Boolean get() = refused?.reason == REASON_EXCHANGE_GONE

internal fun PendingExchange.dropped(): PendingExchange = copy(
    refused = refusalOf(ClientError.Failed(REASON_EXCHANGE_GONE)),
    upload = upload?.copy(location = "", media_id = ByteString.EMPTY, finishing_at = null),
)

internal fun PendingExchange.refusedAsOver(error: ClientError): Boolean =
    content?.answer != null && error is ClientError.Failed && error.reason in NOTE_OVER_REASONS

private val NOTE_OVER_REASONS =
    setOf(ErrorReason.ERROR_REASON_MEDIA_ANSWER_INVALID.wire, ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)

internal fun Outbox.exchange(id: String): PendingExchange? = exchanges.firstOrNull { it.upload?.id == id }

internal fun Outbox.upload(id: String): PendingUpload? = uploads.firstOrNull { it.id == id } ?: exchange(id)?.upload

internal fun Outbox.withUpload(id: String, edit: (PendingUpload) -> PendingUpload): Outbox = copy(
    uploads = uploads.map { if (it.id == id) edit(it) else it },
    exchanges = exchanges.map { waiting -> if (waiting.upload?.id == id) waiting.copy(upload = waiting.upload?.let(edit)) else waiting },
)

internal fun Outbox.withExchange(id: String, edit: (PendingExchange) -> PendingExchange): Outbox =
    copy(exchanges = exchanges.map { if (it.upload?.id == id) edit(it) else it })

internal fun Outbox.withoutUpload(id: String): Outbox =
    copy(uploads = uploads.filterNot { it.id == id }, exchanges = exchanges.filterNot { it.upload?.id == id })

internal fun Outbox.standingExchanges(): List<PendingUpload> = exchanges.filter { it.refused == null }.mapNotNull { it.upload }

internal fun Outbox.waitingContents(room: ByteString): List<Content> =
    exchanges.filter { it.refused == null && it.upload?.rooms?.singleOrNull() == room }.mapNotNull { it.waitingContent() }

private fun PendingExchange.waitingContent(): Content? {
    val waiting = upload ?: return null
    val photo = waiting.element?.photo?.copy(media_id = waiting.id.decodeHex()) ?: return null
    return content?.holding(photo)?.let { it.copy(note = it.note?.madeAt(waiting.created_at)) }
}

private fun Note.madeAt(at: com.squareup.wire.Instant?): Note = copy(sticker = sticker?.copy(made_at = at))

private fun Content.holding(photo: Photo): Content? {
    val note = note
    val answer = answer
    return when {
        note != null -> copy(note = note.copy(exchange = Exchange(photo)))
        answer != null -> copy(answer = answer.copy(photo = PhotoAnswer(photo)))
        else -> null
    }
}

internal fun Outbox.queueing(fresh: PendingExchange): Outbox {
    val key = fresh.content?.let(::objectKey)
    if (exchanges.any { it.upload?.rooms == fresh.upload?.rooms && it.content?.let(::objectKey) == key }) throw ClientError.Failed(REASON_EXCHANGE_QUEUED)
    return copy(exchanges = exchanges + fresh)
}

// The upload leaves its list in the same write that queues its object, so a kill between the two neither loses the
// object nor writes it a second time over a removal.
internal fun Outbox.exchangeStored(id: String, finished: Instant): Outbox {
    val write = exchange(id)?.takeIf { !it.gone }?.writtenAt(finished) ?: return this
    return withoutUpload(id).let { it.copy(writes = it.writes + write) }
}

internal fun PendingExchange.serverKeys(): Map<String, String> {
    val note = content?.note
    val answer = content?.answer
    return when {
        note != null -> mapOf("opens-for" to note.target.hex())
        answer != null -> mapOf("answers" to answers.hex(), "answers-owner" to answer.author.hex())
        else -> throw ClientError.Failed(REASON_EXCHANGE_UNSUPPORTED)
    }
}

internal fun PendingExchange.lifeFrom(now: Instant): Duration? = ends_at?.let { instantOf(it) - now } ?: upload?.ttl?.let(::durationOf)

private fun PendingExchange.writtenAt(finished: Instant): ContentWrite? {
    val stored = upload ?: return null
    val room = stored.rooms.singleOrNull() ?: return null
    val life = lifeFrom(finished) ?: return null
    val at = wireOf(finished)
    val ends = wireOf(finished + life)
    val photo = stored.element?.photo?.copy(media_id = stored.media_id, posted_at = at, expires_at = ends) ?: return null
    val held = content?.holding(photo) ?: return null
    val written = held.copy(note = held.note?.madeAt(at)?.copy(ends_at = ends))
    return ContentWrite(room, Content.ADAPTER.encode(written).toByteString())
}
