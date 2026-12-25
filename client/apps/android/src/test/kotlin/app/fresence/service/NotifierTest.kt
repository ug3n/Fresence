package app.fresence.service

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import app.fresence.client.RecordingLogger
import app.fresence.client.media.PostArrival
import app.fresence.client.stickers.StickerArrival
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.Me
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.MemberView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.roomOf
import app.fresence.watchTargetOf
import fresence.content.v1.Sticker
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.encodeUtf8
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import org.robolectric.annotation.Config as RobolectricConfig

private val home = RoomId("home".encodeUtf8())
private val lesha = AccountId("lesha".encodeUtf8())
private val anna = AccountId("anna".encodeUtf8())

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class NotifierTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val model = MutableStateFlow(modelOf(lesha))
    private val stickers = MutableSharedFlow<StickerArrival>()
    private val posts = MutableSharedFlow<PostArrival>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notified = Channel<Notification>(Channel.UNLIMITED)

    @BeforeTest
    fun start() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val sources = flowOf(NoticeSources(model, stickers, posts))
        Notifier(context, sources, scope, RecordingLogger()) { tag, id, notification ->
            manager.notify(tag, id, notification)
            notified.trySend(notification)
        }.start()
    }

    @AfterTest
    fun stop() {
        scope.cancel()
    }

    @Test
    fun aStickerOnMeIsNotifiedAndOpensItsRoom() = runBlocking {
        stickers.emit(StickerArrival(home, anna, Sticker(id = "s1".encodeUtf8())))

        val shown = withTimeout(10.seconds) { notified.receive() }

        assertEquals("stickers", shown.channelId)
        assertEquals("New sticker from Friend", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("On your card in Home", shown.extras.getString(Notification.EXTRA_TEXT))
        val opened = shadowOf(shown.contentIntent).savedIntent
        assertEquals(home, roomOf(opened.action) { opened.getStringExtra(it) })
        assertNull(shadowOf(context).nextStartedService)
    }

    @Test
    fun aNotifiedPostOfAFriendIsNotifiedAndOpensThePost() = runBlocking {
        val item = MediaItem(
            MediaRef(MediaId("p1".encodeUtf8()), MediaKind.KIND_CLIP, "key".encodeUtf8()),
            anna,
            Clock.System.now(),
            Clock.System.now() + 1.hours,
            Clock.System.now(),
        )
        posts.emit(PostArrival(home, item))

        val shown = withTimeout(10.seconds) { notified.receive() }

        assertEquals("posts", shown.channelId)
        assertEquals("New clip from Friend", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("In Home", shown.extras.getString(Notification.EXTRA_TEXT))
        val opened = shadowOf(shown.contentIntent).savedIntent
        val target = checkNotNull(watchTargetOf(opened.action) { opened.getStringExtra(it) })
        assertEquals(listOf(home, anna, item.ref.id), listOf(target.room, target.owner, target.media))
        assertNull(shadowOf(context).nextStartedService)
    }

    @Test
    fun aMutedRoomNotifiesNothingUntilItIsUnmuted() = runBlocking {
        val muted = Config(muted_rooms = listOf(home.bytes.hex()))
        model.value = model.value.copy(config = muted)
        val item = MediaItem(
            MediaRef(MediaId("p1".encodeUtf8()), MediaKind.KIND_CLIP, "key".encodeUtf8()),
            anna,
            Clock.System.now(),
            Clock.System.now() + 1.hours,
            Clock.System.now(),
        )

        stickers.emit(StickerArrival(home, anna, Sticker(id = "s1".encodeUtf8())))
        posts.emit(PostArrival(home, item))
        assertEquals(emptyList(), shadowOf(manager).allNotifications)

        model.value = model.value.copy(config = Config())
        stickers.emit(StickerArrival(home, anna, Sticker(id = "s2".encodeUtf8())))
        withTimeout(10.seconds) { notified.receive() }
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    private fun modelOf(viewer: AccountId): AppModel = AppModel.initial(Config()).copy(
        me = Me(viewer, DeviceId(viewer.bytes), emptyList(), AccountContent(), 1, null),
        rooms = listOf(
            RoomView(
                id = home,
                name = RoomName("Home"),
                members = listOf(lesha, anna).map { MemberView(it, false, 0) },
                invites = emptyList(),
                updateNeeded = false,
                joining = false,
            ),
        ),
    )
}
