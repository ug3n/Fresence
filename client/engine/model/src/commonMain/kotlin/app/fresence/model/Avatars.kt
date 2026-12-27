package app.fresence.model

import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

fun avatarBlobName(secret: ByteString, room: RoomId? = null): ByteString {
    require(secret.size == 32)
    val target = room?.bytes ?: "main".encodeUtf8()
    return Buffer().writeByte('a'.code).write(target.hmacSha256(secret).substring(0, 16)).readByteString()
}

fun isAvatarBlobName(name: ByteString): Boolean = name.size == 17 && name[0] == 'a'.code.toByte()

fun AccountContent.ownAvatar(room: RoomId? = null): ByteString =
    if (name_secret.size == 32) avatars[avatarBlobName(name_secret, room)] ?: ByteString.EMPTY else ByteString.EMPTY

fun AccountContent.avatarIn(room: RoomId? = null): ByteString = ownAvatar(room).takeIf { it.size > 0 } ?: ownAvatar()

fun AccountContent.withAvatar(room: RoomId?, image: ByteString): AccountContent = copy(avatars = avatars + (avatarBlobName(name_secret, room) to image))

fun foldAvatars(entries: List<FeedEntry>, members: Set<AccountId>): Map<AccountId, Avatar> =
    entries.filter { it.author in members && it.content.avatar != null }
        .groupBy { it.author }
        .mapNotNull { (author, ops) ->
            val newest = ops.withIndex().maxWith(compareBy({ if (it.value.pending) Long.MAX_VALUE else it.value.seq }, { it.index })).value
            avatarOf(newest.content.avatar!!.image)?.let { author to it }
        }.toMap()

fun AppModel.avatarsIn(room: RoomId): Map<AccountId, Avatar> =
    foldAvatars(feed[room].orEmpty(), rooms.firstOrNull { it.id == room }?.members?.filterNot { it.gone }?.map { it.account }?.toSet().orEmpty())

fun AppModel.avatarIn(room: RoomId, account: AccountId): Avatar? = avatarsIn(room)[account]
