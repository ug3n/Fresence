package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.touchesKey
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.TileTouch
import fresence.content.v1.TileTouches
import kotlinx.coroutines.cancelChildren
import org.junit.ClassRule
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

private val TTL = 1.days
private const val PET = "pet"

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

// SOI and a 640x480 SOF0 header, then noise: what photoFormat reads.
private fun photo(seed: Int): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-left-member", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(seed).nextBytes(10_000))
    return LocalFile(file.path)
}

private fun AppModel.photosOf(room: RoomId, owner: AccountId): List<MediaId> = media.items[room].orEmpty().filter { it.owner == owner }.map { it.ref.id }

private suspend fun TestDevice.postPhoto(room: RoomId, seed: Int): MediaId {
    val me = account()
    val before = model.value.photosOf(room, me).toSet()
    post(photo(seed), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify = false)
    val posted = awaitModel(what = "$name has posted") { m -> m.media.uploads.isEmpty() && m.photosOf(room, me).any { it !in before } }
    return posted.photosOf(room, me).first { it !in before }
}

private suspend fun TestDevice.photosOnceItHas(room: RoomId, owner: AccountId, id: MediaId): List<MediaId> =
    awaitModel(what = "$name sees the photo ${id.bytes.hex()}") { id in it.photosOf(room, owner) }.photosOf(room, owner)

private suspend fun TestDevice.awaitGoneWithPhotos(room: RoomId, owner: AccountId) {
    awaitModel(what = "$name sees the member gone with their photos") { m ->
        m.rooms.firstOrNull { it.id == room }?.members?.none { it.account == owner } == true && m.photosOf(room, owner).isEmpty()
    }
}

private suspend fun TestDevice.awaitOutOf(room: RoomId) {
    awaitModel(what = "$name is out of the room") { m -> m.rooms.none { it.id == room } }
}

private suspend fun TestDevice.touchTileOf(owner: AccountId, room: RoomId): String {
    core.feed.put(room, Content(tile_touches = TileTouches(owner = owner.bytes, tile = PET, touches = listOf(TileTouch(n = 1, act = "feed")))))
    return touchesKey(owner, PET)
}

private fun TestDevice.touchesOf(room: RoomId, author: AccountId): List<String> =
    ContentStore(core.stores.mls, RecordingLogger()).tiles(room.bytes).filter { it.author == author }.map { it.key }

class LeftMemberPhotoScenarioTest {
    @Test
    fun aPhotoOfAMemberWhoLeftDoesNotComeBackWithTheirRejoinWhileTheComputerItWasPostedFromIsOff() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val laptop = harness.device("Bob's laptop").also { it.joinAccountOf(bob) }
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        laptop.awaitModel(what = "the laptop is in the room") { m -> m.rooms.any { it.id == room && !it.joining } }
        val bobId = bob.account()
        val old = laptop.postPhoto(room, seed = 1)
        ann.photosOnceItHas(room, bobId, old)
        val touched = laptop.touchTileOf(ann.account(), room)
        assertEquals(listOf(touched), ann.awaitPasses(pass = {}, probe = { ann.touchesOf(room, bobId) }, done = { touched in it }))
        laptop.stop()

        bob.leave(room)
        bob.awaitOutOf(room)
        ann.awaitGoneWithPhotos(room, bobId)
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val fresh = bob.postPhoto(room, seed = 2)

        assertEquals(listOf(fresh), ann.photosOnceItHas(room, bobId, fresh), "Ann, old=${old.bytes.hex()}")
        assertEquals(listOf(fresh), bob.photosOnceItHas(room, bobId, fresh), "Bob, old=${old.bytes.hex()}")
        assertEquals(emptyList(), ann.touchesOf(room, bobId))

        val laptopBack = harness.device("Bob's laptop", home = laptop.home)
        laptopBack.photosOnceItHas(room, bobId, fresh)
        val later = laptopBack.postPhoto(room, seed = 3)
        assertEquals(setOf(fresh, later), ann.photosOnceItHas(room, bobId, later).toSet(), "Ann after the laptop is on, old=${old.bytes.hex()}")
        coroutineContext.cancelChildren()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
