package app.fresence

import app.fresence.model.AccountId
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.media.PostRequest
import app.fresence.ui.model.MediaTarget
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchMediaIntentTest {
    private val target = MediaTarget(
        RoomId(ByteArray(16) { it.toByte() }.toByteString()),
        AccountId(ByteArray(32) { (255 - it).toByte() }.toByteString()),
        MediaId(ByteArray(16) { (it * 7 + 250).toByte() }.toByteString()),
    )

    @Test
    fun captureShortcutsSelectTheCaptureFlowAndDoNotOpenAViewer() {
        assertEquals(PostRequest.RecordClip, captureRequestOf("app.fresence.action.RECORD_CLIP"))
        assertEquals(PostRequest.TakePhoto, captureRequestOf("app.fresence.action.TAKE_PHOTO"))
        assertNull(captureRequestOf("app.fresence.action.WATCH_CLIP"))
        assertNull(captureRequestOf(null))
    }

    @Test
    fun aClipTapNamesTheRoomTheOwnerAndTheClip() {
        val extras = target.watchExtras()
        assertEquals(target, watchTargetOf("app.fresence.action.WATCH_CLIP", extras::get))
    }

    @Test
    fun anotherActionOpensNoViewer() {
        assertNull(watchTargetOf("app.fresence.action.RECORD_CLIP", target.watchExtras()::get))
        assertNull(watchTargetOf(null, target.watchExtras()::get))
    }

    @Test
    fun aStickerNotificationTapNamesItsRoom() {
        assertEquals(target.room, roomOf("app.fresence.action.OPEN_ROOM", roomExtras(target.room)::get))
        assertNull(roomOf("app.fresence.action.WATCH_CLIP", roomExtras(target.room)::get))
    }

    @Test
    fun aTapMissingAnIdOpensNoViewer() {
        val extras = target.watchExtras()
        for (missing in extras.keys) assertNull(watchTargetOf("app.fresence.action.WATCH_CLIP") { name -> extras[name].takeIf { name != missing } })
    }
}
