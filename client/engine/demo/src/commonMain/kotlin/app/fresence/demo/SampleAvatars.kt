package app.fresence.demo

import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import okio.ByteString
import kotlin.time.Instant

fun avatarEntry(author: AccountId, image: ByteString, seq: Long, at: Instant) = FeedEntry(
    author = author,
    slot = author.bytes.substring(0, 16),
    seq = seq,
    firstSeq = seq,
    receivedAt = at,
    firstReceivedAt = at,
    content = Content(avatar = Avatar(image = image)),
    pending = false,
)

fun AppModel.withFriendAvatar(room: RoomId, friend: AccountId, image: ByteString, at: Instant): AppModel {
    val entries = feed[room].orEmpty()
    return copy(feed = feed + (room to entries + avatarEntry(friend, image, (entries.maxOfOrNull { it.seq } ?: 0) + 1, at)))
}
