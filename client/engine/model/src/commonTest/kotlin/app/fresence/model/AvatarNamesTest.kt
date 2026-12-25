package app.fresence.model

import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvatarNamesTest {
    @Test
    fun namesUseTheSecretAndTheUnframedMainOrRoomTarget() {
        val secret = ByteArray(32) { it.toByte() }.toByteString()
        val room = RoomId(ByteArray(32) { it.toByte() }.toByteString())
        assertEquals("61312b0dcdc41653e22365defc01609f70".decodeHex(), avatarBlobName(secret))
        assertEquals("61e8499be4f1980d68f13222a418df5cbd".decodeHex(), avatarBlobName(secret, room))
        assertTrue(isAvatarBlobName(avatarBlobName(secret)))
        assertFalse(isAvatarBlobName("a".encodeUtf8()))
        assertFalse(isAvatarBlobName("content".encodeUtf8()))
    }

    @Test
    fun adoptingEitherContentHalfPreservesTheSeparateAvatarBlobs() {
        val content = AccountContent(name_secret = ByteArray(32).toByteString()).withAvatar(null, "avatar".encodeUtf8())
        assertEquals(content.avatars, content.withContent(content.contentBlob).avatars)
        assertEquals(content.avatars, content.withPrivate(content.privateBlob).avatars)
        assertEquals(content.contentBlob, content.copy(avatars = emptyMap()).contentBlob)
    }
}
