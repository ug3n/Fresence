package app.fresence.desktop

import app.fresence.client.media.PostArrival
import app.fresence.client.stickers.StickerArrival
import app.fresence.desktop.linux.imageHint
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaRef
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.rooms.StickerNotice
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.local.v1.Config
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val home = RoomId("home".encodeUtf8())
private val lesha = AccountId("lesha".encodeUtf8())
private val anna = AccountId("anna".encodeUtf8())

class StickerNotificationsTest {
    private val shown = mutableListOf<StickerNotice>()
    private val show: suspend (StickerNotice) -> Unit = { shown += it }
    private val muted = Config(muted_rooms = listOf(home.bytes.hex()))

    @Test
    fun aStickerInAMutedRoomRaisesNoDesktopNotification() = runBlocking {
        val model = MutableStateFlow(AppModel.initial(muted))

        notifyStickers(flowOf(StickerArrival(home, anna, Sticker(id = "s1".encodeUtf8()))), model, show)

        assertEquals(emptyList(), shown)
    }

    @Test
    fun aStickerNotificationCarriesTheStickerAsItsImage() = runBlocking {
        val sticker = Sticker(
            id = ByteArray(STICKER_ID_BYTES) { 1 }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
            paper = Paper.PAPER_YELLOW,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("good luck", 100, 300, 150, 0))),
        )

        notifyStickers(flowOf(StickerArrival(home, anna, sticker)), MutableStateFlow(AppModel.initial(Config())), show)

        val hint = imageHint(checkNotNull(shown.single().picture))
        val image = hint.value
        assertEquals("(iiibiiay)", hint.sig)
        assertEquals(image.rowStride * image.height, image.data.size)
        val alphas = image.data.filterIndexed { i, _ -> i % image.channels == image.channels - 1 }
        assertEquals(setOf<Byte>(0, -1), setOf(alphas.first(), alphas[alphas.size / 2 + image.width / 2]))
        val dark = image.data.toList().chunked(image.channels).count { (red, _, _, alpha) -> alpha == (-1).toByte() && red.toUByte() < 80u }
        assertTrue(dark > 200, "only $dark dark pixels of the text")
    }

    @Test
    fun aPostInAnUnmutedRoomRaisesOneDesktopNotificationNamingTheFriend() = runBlocking {
        val model = MutableStateFlow(AppModel.initial(Config()))

        notifyPosts(flowOf(PostArrival(home, post("p1", Kind.KIND_PHOTO))), model, show)

        assertEquals(listOf(StickerNotice(home, "New photo from Friend", "", "p1".encodeUtf8().hex())), shown)
    }

    @Test
    fun aClipPostSaysClip() = runBlocking {
        val model = MutableStateFlow(AppModel.initial(Config()))

        notifyPosts(flowOf(PostArrival(home, post("p2", Kind.KIND_CLIP))), model, show)

        assertEquals(listOf("New clip from Friend"), shown.map { it.title })
    }

    @Test
    fun aPostInAMutedRoomRaisesNoDesktopNotification() = runBlocking {
        val model = MutableStateFlow(AppModel.initial(muted))

        notifyPosts(flowOf(PostArrival(home, post("p1", Kind.KIND_PHOTO))), model, show)

        assertEquals(emptyList(), shown)
    }

    @Test
    fun aStickerAndAPostBothReachTheOneSinkOfTheTray() = runBlocking {
        val sources = NoticeSources(
            MutableStateFlow(AppModel.initial(Config())),
            flowOf(StickerArrival(home, anna, Sticker(id = "s1".encodeUtf8()))),
            flowOf(PostArrival(home, post("p1", Kind.KIND_PHOTO))),
        )
        val delivered = Channel<StickerNotice>(Channel.UNLIMITED)
        val scope = CoroutineScope(coroutineContext + Job())
        val notifier = Notifier(flowOf(sources), scope)

        notifier.showThrough { delivered.trySend(it) }
        notifier.start()
        val keys = withTimeout(20.seconds) { List(2) { delivered.receive().collapseKey } }
        scope.cancel()

        assertEquals(setOf(null, "p1".encodeUtf8().hex()), keys.toSet())
    }

    @Test
    fun aNotificationShowsThePackagedPictureInsteadOfAnEmptyCircle() {
        val app = Files.createTempDirectory("app image")
        val picture = app.resolve("lib").createDirectories().resolve("Fresence.png").createFile()

        val look = noticeLook(app.resolve("bin/Fresence").toString())

        assertEquals(picture.toUri().toString(), look.icon)
        app.toFile().deleteRecursively()
    }

    @Test
    fun aNotificationWithoutAPackagedPictureAsksForTheThemeIcon() {
        val app = Files.createTempDirectory("app image")

        assertEquals("fresence", noticeLook(app.resolve("bin/Fresence").toString()).icon)
        assertEquals("fresence", noticeLook(null).icon)
        app.toFile().deleteRecursively()
    }

    @Test
    fun aNotificationNamesItsDesktopEntryAsAString() {
        val hint = noticeLook(null).hints.getValue("desktop-entry")

        assertEquals("fresence" to "s", hint.value to hint.sig)
    }

    private fun post(id: String, kind: Kind): MediaItem {
        val noon = Instant.fromEpochSeconds(12 * 3600)
        return MediaItem(MediaRef(MediaId(id.encodeUtf8()), kind, ByteString.EMPTY), lesha, noon, noon + 1.days, noon)
    }

    @Test
    fun aStickerInAnUnmutedRoomRaisesADesktopNotification() = runBlocking {
        val model = MutableStateFlow(AppModel.initial(Config()))

        notifyStickers(flowOf(StickerArrival(home, anna, Sticker(id = "s1".encodeUtf8()))), model, show)

        assertEquals(listOf(home), shown.map { it.room })
    }
}
