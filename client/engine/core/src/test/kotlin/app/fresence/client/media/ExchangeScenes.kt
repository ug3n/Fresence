package app.fresence.client.media

import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.model.AccountId
import app.fresence.model.FeedEntry
import app.fresence.model.LocalFile
import app.fresence.model.RoomId
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

internal val STICKER_ID = "0123456789abcdef".encodeUtf8()
internal val OTHER_STICKER_ID = "fedcba9876543210".encodeUtf8()

internal suspend fun TestDevice.shared(friend: TestDevice): RoomId {
    val room = createRoom("Home")
    friend.joinAndWait(invite(room, 1, 1.days))
    awaitModel { m -> m.rooms.firstOrNull { it.id == room }?.members.orEmpty().size == 2 }
    return room
}

internal fun TestDevice.noteFor(friend: TestDevice, room: RoomId, id: ByteString = STICKER_ID): Note {
    val target: AccountId = checkNotNull(friend.model.value.me).account
    val member = core.rooms.state.value.rooms.getValue(room).policy?.members?.firstOrNull { it.account == target.bytes }
    val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("show me", 100, 400, 150))
    return Note(
        target = target.bytes,
        sticker = Sticker(id = id, paper = Paper.PAPER_YELLOW, items = listOf(item)),
        target_since_epoch = assertNotNull(member).sinceEpoch,
    )
}

internal suspend fun TestDevice.awaitEntry(room: RoomId, wanted: (FeedEntry) -> Boolean): FeedEntry {
    fun List<FeedEntry>.found() = firstOrNull { !it.pending && wanted(it) }
    return checkNotNull(awaitModel(30.seconds) { it.feed[room].orEmpty().found() != null }.feed[room].orEmpty().found())
}

internal fun exchangePhoto(): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-exchange", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + ByteArray(20_000))
    return LocalFile(file.path)
}
