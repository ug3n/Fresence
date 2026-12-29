package app.fresence.client.delivery

import app.fresence.client.aesKey
import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.crypto.SigningKey
import app.fresence.client.crypto.accountIdOf
import app.fresence.client.crypto.signLink
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.IdentityState
import app.fresence.client.store.Stores
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.SectionContent
import fresence.identity.v1.Device
import fresence.identity.v1.Genesis
import fresence.identity.v1.Link
import fresence.local.v1.WantedMedia
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val den = "den".encodeUtf8()
private val home = "home".encodeUtf8()
private val me = AccountId("me".encodeUtf8())
private val device = DeviceId("device".encodeUtf8())
private val post = Element(id = "photo:aa")

class PostLogsTest {
    @Test
    fun aPostIsSettledOnlyOnceEveryRoomThatHasOrGetsItIsRead() = runTest {
        val env = testEnv()
        val key = aesKey()
        val stores = Stores.open(env, tempDir(), key = { key })
        val store = ContentStore(stores.mls, env.log)
        store.put(den, me, device, SECTION_KEY, 1, env.clock.now(), Content(section = SectionContent(elements = listOf(post))))
        stores.outbox.edit { it.copy(media = listOf(WantedMedia(key = post.id, element = post, rooms = listOf(home)))) }
        val asked = mutableListOf<Set<ByteString>>()
        var readable = setOf(home)
        val logs = PostLogs(stores.outbox, store, { IdentityState.Ready(me, device, emptyMap()) }, { setOf(RoomId(den), RoomId(home)) }) { groups ->
            asked += groups.toSet()
            groups.filterTo(mutableSetOf()) { it in readable }
        }

        assertEquals(setOf(post.id), logs.read(emptyList(), setOf(post.id)))
        readable = setOf(den, home)
        assertEquals(emptySet(), logs.read(emptyList(), setOf(post.id)))
        assertEquals(listOf(setOf(den, home), setOf(den, home)), asked)

        stores.outbox.edit { it.copy(media = emptyList()) }
        readable = emptySet()
        assertEquals(emptySet(), logs.read(emptyList(), setOf(post.id)), "nothing is left to send")
    }

    @Test
    fun aPostIsNotSettledWhileTheRoomItWasMovedOutOfCannotBeRead() = runTest {
        val env = testEnv()
        val key = aesKey()
        val stores = Stores.open(env, tempDir(), key = { key })
        val store = ContentStore(stores.mls, env.log)
        stores.outbox.edit { it.copy(media = listOf(WantedMedia(key = post.id, element = post, rooms = listOf(home)))) }
        var readable = setOf(home)
        val logs = PostLogs(stores.outbox, store, { IdentityState.Ready(me, device, emptyMap()) }, { setOf(RoomId(den), RoomId(home)) }) { groups ->
            groups.filterTo(mutableSetOf()) { it in readable }
        }

        assertEquals(setOf(post.id), logs.read(listOf(den), setOf(post.id)), "moved")
        stores.outbox.edit { it.copy(media = emptyList()) }
        assertEquals(setOf(post.id), logs.read(listOf(den), setOf(post.id)), "deleted")
        readable = setOf(den, home)
        assertEquals(emptySet(), logs.read(listOf(den), setOf(post.id)))
    }

    @Test
    fun aRemovalSeenOnAnotherDeviceDropsThePostOnlyAfterALaterReadOfAllItsRooms() = runTest {
        val env = testEnv()
        val key = aesKey()
        val stores = Stores.open(env, tempDir(), key = { key })
        val store = ContentStore(stores.mls, env.log)
        val signing = SigningKey.generate(SecureRandomSource())
        val genesis = signLink(Link(genesis = Genesis(device = Device(sign_key = signing.publicKey))), signing)
        val account = accountIdOf(genesis)
        val ready = IdentityState.Ready(account, device, mapOf(account to ChainState.validate(listOf(genesis))))
        val now = env.clock.now()
        val posted = Element(id = post.id, observed_at = wireOf(now), photo = Photo(expires_at = wireOf(now + 1.hours)))
        val withdrawn = posted.copy(observed_at = wireOf(now + 1.minutes), photo = Photo(expires_at = wireOf(now + 1.minutes)))
        stores.outbox.edit { it.copy(media = listOf(WantedMedia(key = post.id, element = posted, rooms = listOf(den, home)))) }
        var readable = setOf(den, home)
        val logs = PostLogs(stores.outbox, store, { ready }, { setOf(RoomId(den), RoomId(home)) }) { groups ->
            store.put(den, account, DeviceId(signing.publicKey), SECTION_KEY, 1, now, Content(section = SectionContent(elements = listOf(withdrawn))))
            groups.filterTo(mutableSetOf()) { it in readable }
        }
        fun rooms() = stores.outbox.state.value.media.flatMap { it.rooms }

        assertEquals(setOf(post.id), logs.read(emptyList(), setOf(post.id)), "the read that showed the removal does not say where the post went")
        assertEquals(listOf(home), rooms())
        readable = setOf(den)
        assertEquals(setOf(post.id), logs.read(emptyList(), setOf(post.id)))
        assertEquals(listOf(home), rooms())
        readable = setOf(den, home)
        assertEquals(emptySet(), logs.read(emptyList(), setOf(post.id)))
        assertEquals(emptyList(), rooms())
    }
}
