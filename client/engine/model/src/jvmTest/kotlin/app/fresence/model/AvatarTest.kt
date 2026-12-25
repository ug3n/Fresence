package app.fresence.model

import fresence.content.v1.Card
import fresence.content.v1.Incognito
import fresence.content.v1.PhotoMime
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class AvatarTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/photos/$name")).readBytes()

    private fun image(name: String) = fixture(name).toByteString()

    @Test
    fun stillSquareWebpAndJpegAreAccepted() {
        for (name in listOf("avatar.webp", "avatar.jpg")) {
            val bytes = image(name)
            assertEquals(bytes, assertNotNull(avatarOf(bytes)).bytes)
            assertEquals(32, assertNotNull(photoFormat(bytes.toByteArray())).width)
        }
        assertEquals(PhotoMime.PHOTO_MIME_WEBP, photoFormat(fixture("avatar.webp"))?.mime)
        assertEquals(PhotoMime.PHOTO_MIME_JPEG, photoFormat(fixture("avatar.jpg"))?.mime)
    }

    @Test
    fun a2048PixelAvatarIsAbsentEvenWhenItsBytesFit() {
        val bytes = image("large.webp")
        assertTrue(bytes.size <= AVATAR_MAX_BYTES)
        assertEquals(2048, photoFormat(bytes.toByteArray())?.width)
        assertNull(avatarOf(bytes))
    }

    @Test
    fun aNonSquareAvatarIsAbsent() {
        assertNull(avatarOf(image("wide.webp")))
    }

    @Test
    fun thirteenKiBIsTooLarge() {
        val bytes = fixture("avatar.webp").copyOf(13 * 1024)
        assertNull(avatarOf(bytes.toByteString()))
    }

    @Test
    fun animatedWebpIsAbsent() {
        val bytes = fixture("animated.webp")
        assertTrue(assertNotNull(photoFormat(bytes)).animated)
        assertFalse(assertNotNull(photoFormat(fixture("avatar.webp"))).animated)
        assertNull(avatarOf(bytes.toByteString()))
    }

    @Test
    fun emptyAndGarbageAvatarsAreAbsent() {
        assertNull(avatarOf(okio.ByteString.EMPTY))
        assertNull(avatarOf("not an image".encodeUtf8()))
        assertNull(avatarOf(fixture("avatar.webp").copyOf(20).toByteString()))
    }

    @Test
    fun byteAndSideLimitsIncludeTheirBoundary() {
        val boundary = fixture("avatar.webp").copyOf(AVATAR_MAX_BYTES)
        boundary[26] = 0
        boundary[27] = 1
        boundary[28] = 0
        boundary[29] = 1
        assertNotNull(avatarOf(boundary.toByteString()))
        assertNull(avatarOf(boundary.copyOf(AVATAR_MAX_BYTES + 1).toByteString()))
        boundary[26] = 1
        assertNull(avatarOf(boundary.toByteString()))
    }

    @Test
    fun theFoldChecksLimitsAndIgnoresNonMembers() {
        val member = AccountId("member".encodeUtf8())
        val outsider = AccountId("outsider".encodeUtf8())
        val at = Instant.fromEpochSeconds(1_000)
        fun entry(author: AccountId, name: String) = FeedEntry(
            author,
            "slot".encodeUtf8(),
            1,
            1,
            at,
            at,
            fresence.content.v1.Content(avatar = fresence.content.v1.Avatar(image(name))),
            false,
        )
        for (name in listOf("large.webp", "wide.webp", "animated.webp")) {
            assertTrue(foldAvatars(listOf(entry(member, name)), setOf(member)).isEmpty())
        }
        assertTrue(foldAvatars(listOf(entry(outsider, "avatar.webp")), setOf(member)).isEmpty())
        val avatar = foldAvatars(listOf(entry(member, "avatar.webp")), setOf(member)).getValue(member)
        assertEquals(image("avatar.webp"), avatar.bytes)
        assertNull(resolveCard(Card(incognito = Incognito()), emptySet(), emptyMap(), at, avatar).avatar)
        assertEquals(avatar, resolveCard(Card(), emptySet(), emptyMap(), at, avatar).avatar)
    }
}
