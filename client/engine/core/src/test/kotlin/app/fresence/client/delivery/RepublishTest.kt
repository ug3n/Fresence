package app.fresence.client.delivery

import app.fresence.model.RoomId
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals

private val ROOM = RoomId("room".encodeUtf8())
private val OTHER = RoomId("other".encodeUtf8())

class RepublishTest {
    @Test
    fun aRequestDuringAnInFlightWriteSurvivesTheSettle() {
        val republish = Republish()
        republish.request(ROOM)
        val snapshot = republish.snapshot()

        republish.request(ROOM)
        republish.settle(snapshot)

        assertEquals(setOf(ROOM), republish.pending())
    }

    @Test
    fun aRequestServedByTheSnapshotIsCleared() {
        val republish = Republish()
        republish.request(ROOM)
        republish.request(OTHER)
        val snapshot = republish.snapshot()

        republish.settle(snapshot)

        assertEquals(emptySet(), republish.pending())
    }

    @Test
    fun aFailedPassKeepsItsRoomsBecauseItNeverSettles() {
        val republish = Republish()
        republish.request(ROOM)
        republish.snapshot()

        assertEquals(setOf(ROOM), republish.pending())
    }

    @Test
    fun aRequestForAnotherRoomSurvivesTheSettle() {
        val republish = Republish()
        republish.request(ROOM)
        val snapshot = republish.snapshot()

        republish.request(OTHER)
        republish.settle(snapshot)

        assertEquals(setOf(OTHER), republish.pending())
    }
}
