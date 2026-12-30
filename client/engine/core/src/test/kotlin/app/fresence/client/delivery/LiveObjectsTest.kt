package app.fresence.client.delivery

import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.Content
import fresence.content.v1.DeviceReading
import fresence.content.v1.Element
import fresence.content.v1.Tombstone
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val group: ByteString = ByteArray(32) { 1 }.toByteString()
private val me = AccountId(ByteArray(32) { 2 }.toByteString())
private val thisDevice = DeviceId(ByteArray(32) { 3 }.toByteString())
private val siblingDevice = DeviceId(ByteArray(32) { 4 }.toByteString())

private fun written(key: String, device: DeviceId, seq: Long = 1, content: Content = Content()) =
    Written(group, me, device, key, seq, Instant.fromEpochMilliseconds(0), content)

class LiveObjectsTest {
    @Test
    fun aSectionOfASiblingDeviceIsNotWrittenAgainByThisOne() {
        val own = written("section", thisDevice)
        val sibling = written("section", siblingDevice)
        val item = written("note/1", siblingDevice)

        val resent = writtenBeforeTheAdd(listOf(own, sibling, item), me, thisDevice, addSeq = 5)

        assertEquals(listOf(own, item), resent)
    }

    @Test
    fun anObjectWrittenAfterTheAddIsNotWrittenAgain() {
        val after = written("note/1", thisDevice, seq = 6)

        assertEquals(emptyList(), writtenBeforeTheAdd(listOf(after), me, thisDevice, addSeq = 5))
    }

    @Test
    fun aDeletedNoteIsWrittenAgainAsItsDeletionForADeviceAddedLater() {
        val deleted = written("note/1", siblingDevice, content = Content(tombstone = Tombstone()))

        assertEquals(listOf(deleted), writtenBeforeTheAdd(listOf(deleted), me, thisDevice, addSeq = 5))
    }

    @Test
    fun aSceneThisDeviceTookBackIsNotWrittenAgain() {
        val withdrawn = written("scene/1/2x2", thisDevice, content = Content(tombstone = Tombstone()))

        assertEquals(emptyList(), writtenBeforeTheAdd(listOf(withdrawn), me, thisDevice, addSeq = 5))
    }

    @Test
    fun aReadingThisDeviceTookBackIsWrittenAgainForADeviceAddedLater() {
        val removal = Content(tombstone = Tombstone(removed = Content(reading = DeviceReading(element = Element(id = "media")))))
        val key = checkNotNull(objectKey(removal))
        val own = written(key, thisDevice, content = removal)
        val sibling = written(key, siblingDevice, content = removal)

        assertEquals(listOf(own), writtenBeforeTheAdd(listOf(own, sibling), me, thisDevice, addSeq = 5))
    }
}
