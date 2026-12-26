package app.fresence.ui.connection

import app.fresence.model.ClientError
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.UploadId
import app.fresence.uikit.resources.error_room_gone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import app.fresence.uikit.resources.Res as KitRes

class RoomGoneRowTest {
    private val gone = ClientError.NotFound(REASON_ROOM_NOT_FOUND)
    private val row = PendingRow(PendingWrite(PendingKind.Photo, PendingTarget.Upload(UploadId("1"), emptySet()), PendingState.Failed(gone)))

    @Test
    fun aPhotoWhoseRoomIsGoneOffersNoRetryAndCanBeRemoved() {
        assertFalse(row.canRetry)
        assertTrue(row.canCancel)
    }

    @Test
    fun aPhotoWhoseRoomIsGoneSaysSoAndNotThatTheServerRejectedIt() {
        assertEquals(KitRes.string.error_room_gone, gone.reasonText())
    }
}
