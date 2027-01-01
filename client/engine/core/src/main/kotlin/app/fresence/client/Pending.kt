package app.fresence.client

import app.fresence.client.crypto.instantOf
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.expiresAt
import app.fresence.client.delivery.publish.expiry
import app.fresence.client.delivery.publish.withdrawnKey
import app.fresence.client.delivery.withoutWithdrawnRooms
import app.fresence.client.media.passesWhenFreed
import app.fresence.client.rooms.RoomReason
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
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.model.isWithdrawn
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.SectionContent
import fresence.local.v1.ContentWrite
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox
import fresence.local.v1.PendingExchange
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
    return rows + box.exchanges.mapNotNull(::exchangeRowOf) + posts + queued + joins
}

private fun exchangeRowOf(exchange: PendingExchange): PendingWrite? {
    val upload = exchange.upload ?: return null
    val failure = exchange.refused?.let(::errorOf) ?: ClientError.NotFound(RoomReason.NOT_FOUND).takeIf { upload.rooms.isEmpty() }
    val target = PendingTarget.Upload(UploadId(upload.id), upload.rooms.mapTo(mutableSetOf()) { RoomId(it) })
    return PendingWrite(PendingKind.Sticker, target, failure?.let { PendingState.Failed(it) } ?: PendingState.Waiting)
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

private fun Content.isAccountData(): Boolean = account != null || avatar != null || tile_records != null || tile_input != null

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

// The outbox says which rooms a post is for. A room has it when the log's section of an own device does, or the last one the
// server took from this device (`accepted`), newer than its section in the log. Every other room has not got it, whatever
// the reason, so the post has a row; only a post on its first try, `firstTries`, or past its time goes without.
internal fun unconfirmedPostsOf(
    box: Outbox,
    sections: () -> Map<RoomId, SectionContent>,
    members: Set<RoomId>,
    now: Instant,
    accepted: Map<RoomId, SectionContent>,
    firstTries: Set<String> = emptySet(),
    halted: ClientError? = null,
    elsewhere: () -> List<Map<ByteString, SectionContent>> = { emptyList() },
): List<PendingWrite> {
    val posts = box.media.filter { it.key == it.element?.id && !it.hasExpired(now) }
    if (posts.isEmpty()) return emptyList()
    val others = elsewhere()
    val published = PublishedPosts(sections(), accepted, others)
    val waiting = halted?.let { PendingState.Failed(it) } ?: PendingState.Waiting
    return posts.map { it.withoutWithdrawnRooms(others) }.flatMap { wanted ->
        val post = PostDelivery(wanted, box.roomsTakenOff(wanted), published, members)
        if (post.refusal == null && wanted.key in firstTries) return@flatMap emptyList()
        val unsent = post.refusal ?: waiting.takeIf { post.neverLeft }
        listOfNotNull(
            unsent?.let { PendingWrite(post.kind, post.target, it) },
            PendingWrite(PendingKind.Audience, post.target, PendingState.Waiting).takeIf { post.audienceChanges },
            PendingWrite(PendingKind.Notify, post.target, PendingState.Waiting).takeIf { post.notifyChanges },
        )
    }
}

private fun WantedMedia.hasExpired(now: Instant): Boolean = element?.let { it.expiresAt ?: it.expiry }?.let { it <= now } ?: false

// The copies of the posts per room: of this device, an accepted section over the logged one, and of the person's other devices.
private class PublishedPosts(sections: Map<RoomId, SectionContent>, accepted: Map<RoomId, SectionContent>, elsewhere: List<Map<ByteString, SectionContent>>) {
    private val logged = sections.mapValues { (_, section) -> section.byId() }
    private val sent = logged + accepted.mapValues { (_, section) -> section.byId() }
    private val others = elsewhere.flatMap { device -> device.map { (room, section) -> RoomId(room) to section.byId() } }

    // Another device may have put the post into more rooms than this one knows of, so a live copy of it counts in `among` only.
    fun copiesOf(id: String, among: Set<RoomId>): Map<RoomId, Element> {
        val own = sent.mapNotNull { (room, posts) -> posts[id]?.let { room to it } }
        val theirs = others.mapNotNull { (room, posts) -> posts[id]?.takeIf { room in among || it.isWithdrawn() }?.let { room to it } }
        return (own + theirs).groupBy({ it.first }, { it.second }).mapValues { (_, copies) -> copies.maxBy { it.stamp } }.filterValues { !it.isWithdrawn() }
    }

    private fun SectionContent.byId(): Map<String, Element> = elements.associateBy { it.id }
}

private val Element.stamp: Instant get() = observed_at?.let(::instantOf) ?: Instant.DISTANT_PAST

private class PostDelivery(wanted: WantedMedia, takenOff: Set<RoomId>, published: PublishedPosts, members: Set<RoomId>) {
    private val element = checkNotNull(wanted.element)
    private val rooms = wanted.rooms.map(::RoomId).toSet() intersect members
    private val copies = published.copiesOf(element.id, among = rooms + takenOff)
    private val refusals = wanted.refusals.associate { RoomId(it.room) to checkNotNull(it.refusal) }.filterKeys { it in rooms && it !in copies }
    private val audience = copies.keys intersect members
    private val expected = rooms - refusals.keys
    private val neverMoved = !wanted.roomsChosenAgain() && rooms.containsAll(audience)

    val kind = if (element.clip != null) PendingKind.Clip else PendingKind.Photo
    val target = PendingTarget.Media(MediaId(checkNotNull(element.photo?.media_id ?: element.clip?.media_id)))
    val refusal: PendingState? = refusals.values.map { pendingStateOf(errorOf(it)) }.let { states ->
        states.firstOrNull { it is PendingState.Failed } ?: states.firstOrNull()
    }
    val neverLeft: Boolean = (copies.isEmpty() || neverMoved) && (expected - audience).isNotEmpty()
    val audienceChanges: Boolean = copies.isNotEmpty() && !neverMoved && expected != audience
    val notifyChanges: Boolean = element.notifyAt != null && copies.values.any { it.stamp <= element.stamp && it.notifyAt != element.notifyAt }

    private val Element.notifyAt get() = photo?.notify_at ?: clip?.notify_at
}

// A notify sets rooms_at too, to the stamp the post had.
private fun WantedMedia.roomsChosenAgain(): Boolean {
    val chosen = rooms_at?.let(::instantOf) ?: return false
    val posted = (element?.photo?.posted_at ?: element?.clip?.posted_at)?.let(::instantOf) ?: return true
    return chosen > posted
}

private fun Outbox.roomsTakenOff(post: WantedMedia): Set<RoomId> =
    media.firstOrNull { it.key == withdrawnKey(post.key) }?.rooms.orEmpty().mapTo(mutableSetOf()) { RoomId(it) }
