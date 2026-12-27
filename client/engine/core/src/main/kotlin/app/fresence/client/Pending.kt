package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.client.delivery.isWithdrawn
import app.fresence.client.media.passesWhenFreed
import app.fresence.client.store.errorOf
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.StickerId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import fresence.content.v1.Content
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox

internal fun connectionOf(network: Network?, session: SessionState, streamUp: Boolean): Connection = when {
    streamUp -> Connection.Connected
    network?.available == false -> Connection.NoNetwork
    session == SessionState.Starting || session == SessionState.Refused -> Connection.Connecting
    session is SessionState.Offline -> Connection.ServerDown(session.since)
    else -> Connection.Connected
}

// The one list of writes the server does not have yet: uploads and media operations from the outbox,
// the writes of the content queue still waiting, the sticker ops in flight and the remembered joins.
internal fun pendingOf(
    box: Outbox,
    uploads: List<UploadView>,
    queued: List<PendingWrite>,
    joins: List<PendingWrite>,
    posts: List<PendingWrite>,
    sendingOp: MediaOp? = null,
    halted: ClientError? = null,
): List<PendingWrite> {
    val rows = mutableListOf<PendingWrite>()
    rows += uploads.map { upload ->
        val kind = if (upload.kind == MediaKind.KIND_CLIP) PendingKind.Clip else PendingKind.Photo
        val state = when (val status = upload.status) {
            UploadStatus.Queued -> PendingState.Waiting
            is UploadStatus.Uploading -> PendingState.Sending(if (status.total > 0) status.sent.toFloat() / status.total else 0f)
            is UploadStatus.Failed -> pendingStateOf(status.error)
        }
        PendingWrite(kind, PendingTarget.Upload(upload.id, upload.rooms), state)
    }
    rows += box.media_ops
        .groupBy { PendingTarget.Media(MediaId(it.media_id)) }
        .map { (target, ops) -> PendingWrite(PendingKind.Delete, target, if (ops.any { it != sendingOp }) PendingState.Waiting else PendingState.Sending(0f)) }
    val written = box.writes.map { it to Content.ADAPTER.decode(it.content) }.filterNot { (_, content) -> content.isRepeat() }
    val account = written.filter { (_, content) -> content.isAccountData() }
    if (account.isNotEmpty()) {
        val refused = account.firstNotNullOfOrNull { (write, _) -> write.refused }
        rows += PendingWrite(PendingKind.Account, PendingTarget.Account, refused?.let { PendingState.Failed(errorOf(it)) } ?: PendingState.Waiting)
    }
    val flying = queued.map { it.kind to it.target }.toSet()
    rows += written.mapNotNull { (write, content) -> stickerRowOf(write, content, halted) }.filter { it.kind to it.target !in flying }.distinct()
    return rows + posts + queued + joins
}

private fun pendingStateOf(error: ClientError): PendingState = when {
    error == ClientError.Offline -> PendingState.Waiting
    error is ClientError.Limit && error.passesWhenFreed() -> PendingState.Held(error)
    else -> PendingState.Failed(error)
}

// The pending row a queued write is shown as; null for a write no row stands for.
internal fun targetOf(write: ContentWrite): PendingTarget? {
    val content = Content.ADAPTER.decode(write.content)
    return when {
        content.isRepeat() -> null
        content.isAccountData() -> PendingTarget.Account
        else -> stickerTargetOf(content, RoomId(write.group))
    }
}

// A removal shares its target with the sticker it takes back, so a press on a row that has gone must match the kind too.
internal fun isShownAs(write: ContentWrite, row: PendingWrite): Boolean = targetOf(write) == row.target &&
    (row.target == PendingTarget.Account || stickerKindOf(Content.ADAPTER.decode(write.content)) == row.kind)

private fun stickerKindOf(content: Content): PendingKind =
    if (content.tombstone != null || content.hidden != null) PendingKind.StickerRemoval else PendingKind.Sticker

private fun Content.isAccountData(): Boolean = account != null || avatar != null

private fun Content.isRepeat(): Boolean = repeats_seq != 0L

private fun stickerTargetOf(content: Content, room: RoomId): PendingTarget.Sticker? {
    val sticker = (content.tombstone?.removed ?: content).note?.sticker?.id
    return when {
        sticker != null -> PendingTarget.Sticker(room, StickerId(sticker))
        content.hidden != null -> PendingTarget.Sticker(room, null)
        else -> null
    }
}

private fun stickerRowOf(write: ContentWrite, content: Content, halted: ClientError?): PendingWrite? {
    val target = stickerTargetOf(content, RoomId(write.group)) ?: return null
    val kind = stickerKindOf(content)
    val error = write.refused?.let(::errorOf) ?: halted
    return PendingWrite(kind, target, error?.let { PendingState.Failed(it) } ?: PendingState.Waiting)
}

// A post of this device is in a section of its own, and its outbox copy asks for other rooms or a newer notify: the
// rooms still show friends the old state. A section is per device, so one of this device's content writes still in the
// outbox (queued or sent and not echoed yet) is newer than the log's section of that room and replaces it. A post in no
// section at all is a new one: it has a row only while a room it is for refuses it for want of space.
internal fun unconfirmedPostsOf(box: Outbox, sections: () -> Map<RoomId, SectionContent>, members: Set<RoomId>): List<PendingWrite> {
    val posts = box.media.filter { it.key == it.element?.id }
    if (posts.isEmpty()) return emptyList()
    val published = sections()
    val sentSections = box.writes.mapNotNull { write -> Content.ADAPTER.decode(write.content).section?.let { RoomId(write.group) to it } }.toMap()
    val copies = (published + sentSections).flatMap { (room, section) -> section.elements.filter { !it.isWithdrawn() }.map { it to room } }
        .groupBy({ it.first.id }, { it })
    val logged = published.mapValues { (_, section) -> section.elements.filterNot { it.isWithdrawn() }.map { it.id }.toSet() }
    return posts.flatMap { wanted ->
        val element = checkNotNull(wanted.element)
        val target = PendingTarget.Media(MediaId(checkNotNull(element.photo?.media_id ?: element.clip?.media_id)))
        val notify = element.photo?.notify_at ?: element.clip?.notify_at
        val wantedRooms = wanted.rooms.map(::RoomId).toSet() intersect members
        val held = wanted.refusals.associate { RoomId(it.room) to checkNotNull(it.refusal) }
            .filterKeys { it in wantedRooms && element.id !in logged[it].orEmpty() }
        val sent = copies[element.id].orEmpty().filter { it.second !in held }
        val audience = sent.map { it.second }.toSet() intersect members
        buildList {
            held.values.firstOrNull()?.let { refusal ->
                val kind = if (element.clip != null) PendingKind.Clip else PendingKind.Photo
                add(PendingWrite(kind, target, PendingState.Held(ClientError.Limit(refusal.reason, null))))
            }
            if (sent.isEmpty()) return@buildList
            if (wantedRooms - held.keys != audience) add(PendingWrite(PendingKind.Audience, target, PendingState.Waiting))
            if (notify != null && sent.any { (it.first.photo?.notify_at ?: it.first.clip?.notify_at) != notify }) {
                add(PendingWrite(PendingKind.Notify, target, PendingState.Waiting))
            }
        }
    }
}
