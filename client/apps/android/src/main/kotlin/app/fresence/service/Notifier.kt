package app.fresence.service

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.core.app.NotificationCompat
import app.fresence.R
import app.fresence.card.sticker.stickerPicture
import app.fresence.client.media.PostArrival
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.stickers.StickerArrival
import app.fresence.client.unmuted
import app.fresence.model.AppModel
import app.fresence.openRoomIntent
import app.fresence.platform.notify.activityPendingIntent
import app.fresence.platform.notify.createNotificationChannel
import app.fresence.platform.settings.canPostNotifications
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.rooms.postNotice
import app.fresence.ui.rooms.stickerNotice
import app.fresence.uikit.resources.Res
import app.fresence.watchMediaIntent
import fresence.content.v1.Sticker
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlin.time.Clock

private const val STICKERS_CHANNEL_ID = "stickers"
private const val STICKER_NOTIFICATION_ID = 2
private const val POSTS_CHANNEL_ID = "posts"
private const val POST_NOTIFICATION_ID = 4
private const val STICKER_PICTURE_WIDTH = 960
private const val STICKER_PICTURE_HEIGHT = 480
private const val STICKER_ICON_PX = 256
private const val STICKER_FONT = "font/google_sans.ttf"

// What one running core gives the notifier.
class NoticeSources(val model: StateFlow<AppModel>, val stickers: Flow<StickerArrival>, val posts: Flow<PostArrival>)

// Posts the sticker and post notifications for whichever core runs, so they do not
// depend on the foreground service: the activity or a push may be what keeps the process alive.
@OptIn(ExperimentalCoroutinesApi::class)
class Notifier(
    private val context: Context,
    private val sources: Flow<NoticeSources>,
    scope: CoroutineScope,
    private val log: Logger,
    private val post: (tag: String, id: Int, Notification) -> Unit = context.getSystemService(NotificationManager::class.java)::notify,
) {
    private val fonts by lazy { createFontFamilyResolver(context) }
    private val stickerFont by lazy { FontFamily(Font(Res.getUri(STICKER_FONT).removePrefix("file:///android_asset/"), context.assets, FontWeight.Bold)) }
    private val tasks = scope + CoroutineExceptionHandler { _, e -> log.error("notifier_task_failed", cause = e) }

    fun start() {
        context.createNotificationChannel(STICKERS_CHANNEL_ID, R.string.stickers_channel)
        context.createNotificationChannel(POSTS_CHANNEL_ID, R.string.posts_channel)
        tasks.launch {
            sources.flatMapLatest { source -> source.stickers.unmuted(source.model) { it.room } }
                .collect { (model, arrival) -> notifySticker(model, arrival) }
        }
        tasks.launch {
            sources.flatMapLatest { source -> source.posts.unmuted(source.model) { it.room } }
                .collect { (model, arrival) -> notifyPost(model, arrival) }
        }
    }

    private suspend fun notifySticker(model: AppModel, arrival: StickerArrival) {
        if (!canPostNotifications(context)) return
        val notice = stickerNotice(model, arrival.room, arrival.author)
        val open = context.activityPendingIntent(arrival.room.bytes.hashCode(), openRoomIntent(context, arrival.room))
        val notification = NotificationCompat.Builder(context, STICKERS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_presence)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setAutoCancel(true)
            .setContentIntent(open)
            .showing(arrival.sticker)
            .build()
        post(arrival.sticker.id.hex(), STICKER_NOTIFICATION_ID, notification)
    }

    private suspend fun NotificationCompat.Builder.showing(sticker: Sticker) = catchNonCancel({
        log.warn("sticker_picture_failed", cause = it)
        this
    }) {
        val whole = picture(sticker, STICKER_PICTURE_WIDTH, STICKER_PICTURE_HEIGHT) ?: return@catchNonCancel this
        setLargeIcon(picture(sticker, STICKER_ICON_PX, STICKER_ICON_PX))
            .setStyle(NotificationCompat.BigPictureStyle().bigPicture(whole).bigLargeIcon(null as Bitmap?))
    }

    private fun picture(sticker: Sticker, width: Int, height: Int): Bitmap? = stickerPicture(sticker, width, height, fonts, stickerFont)?.asAndroidBitmap()

    private suspend fun notifyPost(model: AppModel, arrival: PostArrival) {
        if (!canPostNotifications(context)) return
        val notice = postNotice(model, arrival.room, arrival.item)
        val target = MediaTarget(arrival.room, arrival.item.owner, arrival.item.ref.id)
        val open = context.activityPendingIntent(target.media.bytes.hashCode(), watchMediaIntent(context, target))
        val notification = NotificationCompat.Builder(context, POSTS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_presence)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setTimeoutAfter((arrival.item.expiresAt - Clock.System.now()).inWholeMilliseconds)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        post(target.media.bytes.hex(), POST_NOTIFICATION_ID, notification)
    }
}
