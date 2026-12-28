package app.fresence.client

import app.fresence.client.delivery.Network
import app.fresence.client.delivery.isWithdrawn
import app.fresence.client.delivery.publish.expiry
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
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox
import fresence.local.v1.WantedMedia
import okio.ByteString
import kotlin.time.Instant

internal fun connectionOf(network: Network?, session: SessionState, streamUp: Boolean): Connection = when {
    streamUp -> Connection.Connected
    network?.available == false -> Connection.NoNetwork
    session == SessionState.Starting || session == SessionState.Refused -> Connection.Connecting
    session is SessionState.Offline -> Connection.ServerDown(session.since)
    else -> Connection.Connected
}

internal class WriteHolds(private val halted: ClientError? = null, private val fullGroups: Map<ByteString, ClientError> = emptyMap()) {
    fun stateOf(writes: List<ContentWrite>): PendingState {
        val failure = writes.firstNotNullOfOrNull { it.refused }?.let(::errorOf) ?: halted
        if (failure != null) return PendingState.Failed(failure)
        return writes.firstNotNullOfOrNull { fullGroups[it.group] }?.let(::pendingStateOf) ?: PendingState.Waiting
    }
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
    holds: WriteHolds = WriteHolds(),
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
        val state = holds.stateOf(account.map { (write, _) -> write })
        rows += PendingWrite(PendingKind.Account, PendingTarget.Account, state)
    }
    val flying = queued.map { it.kind to it.target }.toSet()
    rows += written.mapNotNull { (write, content) -> stickerRowOf(write, content, holds) }.filter { it.kind to it.target !in flying }.distinct()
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

private fun stickerRowOf(write: ContentWrite, content: Content, holds: WriteHolds): PendingWrite? {
    val target = stickerTargetOf(content, RoomId(write.group)) ?: return null
    return PendingWrite(stickerKindOf(content), target, holds.stateOf(listOf(write)))
}

// The outbox says which rooms a post is for. A room has it when the log's section of this device does, or a queued one the
// server accepted (`postedSections`), which is newer and replaces the log's. Every other room has not got it, whatever
// the reason, so the post has a row; only a post on its first try, `firstTries`, or past its time goes without.
internal fun unconfirmedPostsOf(
    box: Outbox,
    sections: () -> Map<RoomId, SectionContent>,
    members: Set<RoomId>,
    now: Instant,
    postedSections: Set<RoomId>,
    firstTries: Set<String> = emptySet(),
    halted: ClientError? = null,
): List<PendingWrite> {
    val posts = box.media.filter { it.key == it.element?.id && !it.hasExpired(now) }
    if (posts.isEmpty()) return emptyList()
    val published = PublishedPosts(sections(), box, postedSections)
    val waiting = halted?.let { PendingState.Failed(it) } ?: PendingState.Waiting
    return posts.flatMap { wanted ->
        val post = PostDelivery(wanted, published, members)
        if (post.refusal == null && wanted.key in firstTries) return@flatMap emptyList()
        val unsent = post.refusal ?: waiting.takeIf { post.neverLeft }
        listOfNotNull(
            unsent?.let { PendingWrite(post.kind, post.target, it) },
            PendingWrite(PendingKind.Audience, post.target, PendingState.Waiting).takeIf { post.audienceChanges },
            PendingWrite(PendingKind.Notify, post.target, PendingState.Waiting).takeIf { post.notifyChanges },
        )
    }
}

private fun WantedMedia.hasExpired(now: Instant): Boolean = element?.expiry?.let { it <= now } ?: false

private class PublishedPosts(sections: Map<RoomId, SectionContent>, box: Outbox, postedSections: Set<RoomId>) {
    private val posted = box.writes.filter { RoomId(it.group) in postedSections }
        .mapNotNull { write -> Content.ADAPTER.decode(write.content).section?.let { RoomId(write.group) to it.livePosts() } }.toMap()
    private val logged = sections.mapValues { (_, section) -> section.livePosts() }
    private val sent = logged + posted

    fun logs(room: RoomId, id: String): Boolean = id in logged[room].orEmpty()

    fun copiesOf(id: String): Map<RoomId, Element> = sent.mapNotNull { (room, posts) -> posts[id]?.let { room to it } }.toMap()

    private fun SectionContent.livePosts(): Map<String, Element> = elements.filterNot { it.isWithdrawn() }.associateBy { it.id }
}

private class PostDelivery(wanted: WantedMedia, published: PublishedPosts, members: Set<RoomId>) {
    private val element = checkNotNull(wanted.element)
    private val rooms = wanted.rooms.map(::RoomId).toSet() intersect members
    private val refusals = wanted.refusals.associate { RoomId(it.room) to checkNotNull(it.refusal) }
        .filterKeys { it in rooms && !published.logs(it, element.id) }
    private val copies = published.copiesOf(element.id) - refusals.keys
    private val audience = copies.keys intersect members
    private val expected = rooms - refusals.keys
    private val neverMoved = wanted.rooms_at == null && rooms.containsAll(audience)

    val kind = if (element.clip != null) PendingKind.Clip else PendingKind.Photo
    val target = PendingTarget.Media(MediaId(checkNotNull(element.photo?.media_id ?: element.clip?.media_id)))
    val refusal: PendingState? = refusals.values.map { pendingStateOf(errorOf(it)) }.let { states ->
        states.firstOrNull { it is PendingState.Failed } ?: states.firstOrNull()
    }
    val neverLeft: Boolean = (copies.isEmpty() || neverMoved) && (expected - audience).isNotEmpty()
    val audienceChanges: Boolean = copies.isNotEmpty() && !neverMoved && expected != audience
    val notifyChanges: Boolean = element.notifyAt != null && copies.values.any { it.notifyAt != element.notifyAt }

    private val Element.notifyAt get() = photo?.notify_at ?: clip?.notify_at
}
